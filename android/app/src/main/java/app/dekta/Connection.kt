package app.dekta

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request as HttpRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.net.Inet4Address
import java.net.Proxy
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.random.Random

enum class LinkStatus { Offline, Connecting, Waiting, Online }

data class Link(
    val status: LinkStatus = LinkStatus.Offline,
    val problem: String? = null,
    val needsLanPermission: Boolean = false,
)

private data class Endpoint(val host: String, val port: Int) {
    val loopback: Boolean get() = host == "127.0.0.1"
}

private data class Dial(
    val endpoint: Endpoint,
    val socket: WebSocket,
    val ready: CompletableDeferred<Unit>,
    val incoming: Channel<Event>,
) {
    fun close() {
        incoming.cancel()
        socket.cancel()
    }
}

private class Rejected(val reason: String) : IOException(reason)
private class HostDisconnected(val reason: String) : IOException(reason)
private class WrongCertificate : CertificateException("PC identity changed")

private class PinnedCertificate(hex: String) : X509TrustManager {
    private val fingerprint = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun validate(cert: X509Certificate) {
        val actual = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        if (!MessageDigest.isEqual(actual, fingerprint)) throw WrongCertificate()
        cert.checkValidity()
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        validate(chain.firstOrNull() ?: throw CertificateException("Missing certificate"))
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        throw CertificateException("Client certificates unsupported")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

class Connection(private val context: Context) {
    private val _link = MutableStateFlow(Link())
    val link = _link.asStateFlow()
    private val _audio = MutableStateFlow(Event.State())
    val audio = _audio.asStateFlow()
    private val _stats = MutableStateFlow(Event.Stats())
    val stats = _stats.asStateFlow()
    /** Minimum gap between published stats samples; keeps the deck calm on slow refresh settings. */
    @Volatile private var statsMinIntervalMs: Long = 1_000L
    private var lastStatsAt = 0L

    /** One shared, capped trend per meter widget: no duplicate sampling and no reset when a tile scrolls away. */
    private val _histories = MutableStateFlow<Map<Widget, List<Float>>>(emptyMap())
    val histories = _histories.asStateFlow()
    private val _gpuVramHistory = MutableStateFlow<List<Float>>(emptyList())
    val gpuVramHistory = _gpuVramHistory.asStateFlow()

    fun setStatsInterval(ms: Long) {
        statsMinIntervalMs = ms
        lastStatsAt = 0L
        android.util.Log.i("DektaStats", "stats interval applied: ${ms}ms")
    }
    private val _media = MutableStateFlow(Event.NowPlaying())
    val media = _media.asStateFlow()
    private val _foreground = MutableStateFlow("")
    val foreground = _foreground.asStateFlow()
    private val _actionError = MutableStateFlow<Event.Error?>(null)
    val actionError = _actionError.asStateFlow()
    private val _actionFeedback = MutableSharedFlow<Event>(extraBufferCapacity = 64)
    val actionFeedback = _actionFeedback.asSharedFlow()
    private var socket: WebSocket? = null
    private var lastSlider = 0L
    private val retrySoon = Channel<Unit>(Channel.CONFLATED)

    private fun appendHistory(existing: List<Float>, value: Float): List<Float> =
        (if (existing.size >= 72) existing.drop(existing.size - 71) else existing) + value.coerceIn(0f, 1f)

    private fun recordHistory(event: Event.Stats) {
        _histories.update { current ->
            val next = current.toMutableMap()
            fun add(widget: Widget, value: Float?) {
                if (value == null) return
                next[widget] = appendHistory(next[widget].orEmpty(), value)
            }
            add(Widget.CPU, event.cpu)
            add(Widget.RAM, event.ram)
            add(Widget.GPU, event.gpu)
            if (event.diskTotalBytes > 0) {
                val used = (event.diskTotalBytes - event.diskFreeBytes).coerceAtLeast(0L)
                add(Widget.Disk, (used.toDouble() / event.diskTotalBytes).toFloat())
            }
            val totalBps = (event.rxBps + event.txBps).coerceAtLeast(0L)
            val netNormalized = (kotlin.math.ln(1.0 + totalBps / 1024.0) / kotlin.math.ln(1.0 + 125_000.0)).toFloat()
            add(Widget.Network, netNormalized)
            next
        }
        gpuVramFraction(event)?.let { vram ->
            _gpuVramHistory.update { existing -> appendHistory(existing, vram) }
        }
    }

    fun reset(clearHistory: Boolean = true) {
        if (clearHistory) {
            _histories.value = emptyMap()
            _gpuVramHistory.value = emptyList()
        }
        _link.value = Link()
        _audio.value = Event.State()
        _stats.value = Event.Stats()
        _media.value = Event.NowPlaying()
        _foreground.value = ""
        _actionError.value = null
    }

    fun clearError() { _actionError.value = null }

    fun requireLanPermission() {
        _link.value = Link(problem = "LAN permission required", needsLanPermission = true)
    }

    fun press(id: String, action: Action): Boolean {
        if (!send(Request.Press(id, action))) return false
        return send(Request.Release(id))
    }

    fun sendPress(id: String, action: Action): Boolean = send(Request.Press(id, action))

    fun sendRelease(id: String): Boolean = send(Request.Release(id))

    fun slider(id: String, action: Action, value: Float, final: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!final && now - lastSlider < 36) return
        lastSlider = now
        send(Request.Slider(id, action, value.coerceIn(0f, 1f)))
    }

    fun requestState() { send(Request.RequestState()) }
    fun reconnectSoon() { retrySoon.trySend(Unit) }

    private fun send(request: Request): Boolean {
        val current = socket ?: return false
        if (_link.value.status != LinkStatus.Online || current.queueSize() > 65_536) return false
        return current.send(WireJson.encodeToString<Request>(request))
    }

    suspend fun run(pairing: Pairing, attemptingPair: Boolean, onPaired: (Pairing) -> Unit): String? = coroutineScope {
        val trust = PinnedCertificate(pairing.fingerprint)
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val client = OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trust)
            .hostnameVerifier { _, session ->
                runCatching {
                    trust.validate(session.peerCertificates.first() as X509Certificate)
                    true
                }.getOrDefault(false)
            }
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(1800, TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(7, TimeUnit.SECONDS)
            .build()

        val discovered = MutableStateFlow<List<Endpoint>>(emptyList())
        val networkChanged = Channel<Unit>(Channel.CONFLATED)
        val discovery = if (pairing.usbOnly) null else launch {
            while (isActive) {
                discover(context, pairing.hostId).collect {
                    if (discovered.value != it) {
                        discovered.value = it
                        retrySoon.trySend(Unit)
                    }
                }
                delay(4000)
            }
        }
        val network = if (pairing.usbOnly) null else launch {
            networkChanges(context).collect {
                networkChanged.trySend(Unit)
                retrySoon.trySend(Unit)
            }
        }
        val started = SystemClock.elapsedRealtime()
        var knownPair = pairing
        var lastGood: Endpoint? = null
        var approved = !attemptingPair
        var wait = 300L
        var disconnectReason: String? = null
        try {
            while (isActive) {
                _link.value = Link(LinkStatus.Connecting, problem = disconnectReason)
                val discoveredEndpoints = discovered.value
                val candidates = (listOfNotNull(lastGood) + discoveredEndpoints +
                    Endpoint("127.0.0.1", knownPair.port) +
                    knownPair.addresses.map { Endpoint(it, knownPair.port) }).distinct()
                var certificateMismatch = false
                try {
                    val dial = connectFirst(client, candidates)
                    try {
                        while (networkChanged.tryReceive().isSuccess) Unit
                        session(dial, knownPair, networkChanged) {
                            val endpoint = dial.endpoint
                            lastGood = dial.endpoint
                            wait = 300L
                            disconnectReason = null
                            val updated = knownPair.copy(
                                port = endpoint.port,
                                addresses = if (endpoint.loopback) knownPair.addresses else
                                    (listOf(endpoint.host) + knownPair.addresses).distinct().take(12),
                            )
                            if (!approved || updated != knownPair) {
                                knownPair = updated
                                onPaired(updated)
                            }
                            approved = true
                        }
                    } finally {
                        dial.close()
                    }
                } catch (disconnected: HostDisconnected) {
                    disconnectReason = disconnected.reason
                } catch (rejected: Rejected) {
                    _link.value = Link(problem = rejected.reason)
                    return@coroutineScope rejected.reason
                } catch (_: TimeoutCancellationException) {
                    lastGood = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    certificateMismatch = generateSequence<Throwable>(error) { it.cause }.any { it is CertificateException }
                }
                if (!approved && SystemClock.elapsedRealtime() - started >= 120_000) {
                    val message = if (certificateMismatch) "PC identity changed" else "Pairing timed out"
                    _link.value = Link(problem = message)
                    return@coroutineScope message
                }
                _link.value = Link(problem = if (certificateMismatch) "PC identity changed" else disconnectReason)
                val changed = withTimeoutOrNull(wait + Random.nextLong(100L)) { retrySoon.receive(); true } ?: false
                wait = if (changed) 300L else (wait * 2).coerceAtMost(8_000)
            }
            null
        } finally {
            discovery?.cancel()
            network?.cancel()
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
        }
    }

    private suspend fun connectFirst(client: OkHttpClient, endpoints: List<Endpoint>): Dial = coroutineScope {
        val calls = mutableListOf<Dial>()
        val results = Channel<Result<Dial>>(endpoints.size)
        var winner: Dial? = null
        var failure: Throwable? = null
        val attempts = endpoints.mapIndexed { index, endpoint ->
            launch {
                delay(index * 110L)
                val result = try {
                    val dial = open(client, endpoint)
                    calls += dial
                    withTimeout(2100) { dial.ready.await() }
                    Result.success(dial)
                } catch (timeout: TimeoutCancellationException) {
                    Result.failure(timeout)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
                results.send(result)
            }
        }
        try {
            repeat(endpoints.size) {
                val result = results.receive()
                val dial = result.getOrNull()
                if (dial != null) {
                    winner = dial
                    return@coroutineScope dial
                }
                val error = result.exceptionOrNull()
                if (failure == null || generateSequence(error) { it.cause }.any { it is CertificateException }) failure = error
            }
            throw failure ?: IOException("PC unavailable")
        } finally {
            attempts.forEach { it.cancel() }
            calls.filterNot { it === winner }.forEach(Dial::close)
        }
    }

    private fun open(client: OkHttpClient, endpoint: Endpoint): Dial {
        val ready = CompletableDeferred<Unit>()
        val incoming = Channel<Event>(64)
        val request = HttpRequest.Builder().url("wss://" + endpoint.host + ":" + endpoint.port + "/deck").build()
        val webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                ready.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val event = if (text.length <= 260_000) runCatching { WireJson.decodeFromString<Event>(text) }.getOrNull() else null
                if (event == null || event.v != WIRE_VERSION || incoming.trySend(event).isFailure) {
                    incoming.close(IOException("Invalid host message"))
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                val error = IOException("Disconnected")
                ready.completeExceptionally(error)
                incoming.close(error)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                ready.completeExceptionally(t)
                incoming.close(t)
            }
        })
        return Dial(endpoint, webSocket, ready, incoming)
    }

    private suspend fun session(dial: Dial, pairing: Pairing, networkChanged: Channel<Unit>, authenticated: () -> Unit) {
        val incoming = dial.incoming
        val webSocket = dial.socket
        try {
            val name = (Build.MODEL ?: "Android").filterNot(Char::isISOControl).trim().take(48).ifBlank { "Android" }
            if (!webSocket.send(WireJson.encodeToString<Request>(Request.Hello(pairing.deviceId, pairing.token, name)))) {
                throw IOException("Disconnected")
            }
            var first = withTimeout(5_000) { incoming.receive() }
            if (first is Event.PairingPending) {
                _link.value = Link(LinkStatus.Waiting)
                first = withTimeout(122_000) { incoming.receive() }
            }
            if (first is Event.Error) {
                if (first.code == "host_disconnected") throw HostDisconnected(first.message)
                throw Rejected(first.message)
            }
            if (first !is Event.Welcome || first.hostId != pairing.hostId) throw Rejected("PC identity changed")
            socket = webSocket
            _link.value = Link(LinkStatus.Online)
            _actionError.value = null
            authenticated()
            while (true) {
                val event = select<Event?> {
                    incoming.onReceive { it }
                    if (!dial.endpoint.loopback) networkChanged.onReceive { null }
                } ?: return
                when (event) {
                    is Event.State -> _audio.value = event
                    is Event.Stats -> {
                        val prev = _stats.value
                        val merged = event.copy(
                            cpuBrand = event.cpuBrand.ifEmpty { prev.cpuBrand },
                            disks = event.disks.ifEmpty { prev.disks },
                        )
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastStatsAt >= statsMinIntervalMs) {
                            lastStatsAt = now
                            _stats.value = merged
                            recordHistory(merged)
                        } else if (event.cpuBrand.isNotEmpty() || event.disks.isNotEmpty()) {
                            _stats.value = prev.copy(
                                cpuBrand = merged.cpuBrand,
                                disks = merged.disks,
                            )
                        }
                    }
                    is Event.NowPlaying -> _media.value = event
                    is Event.ForegroundApp -> _foreground.value = event.name
                    is Event.ActionApplied -> _actionFeedback.tryEmit(event)
                    is Event.Error -> {
                        if (event.code == "host_disconnected") throw HostDisconnected(event.message)
                        if (event.code in terminalErrors) throw Rejected(event.message)
                        _actionFeedback.tryEmit(event)
                        _actionError.value = event
                    }
                    else -> Unit
                }
            }
        } finally {
            if (socket === webSocket) {
                socket = null
                _audio.value = Event.State()
                _stats.value = Event.Stats()
                _media.value = Event.NowPlaying()
                _foreground.value = ""
            }
        }
    }

    companion object {
        private val terminalErrors = setOf("unauthorized", "pairing_denied", "pairing_expired", "revoked")

        /** Creates a sample-populated Connection for programmatic widget previews when offline. */
        fun preview(context: Context): Connection = Connection(context).apply {
            _link.value = Link(status = LinkStatus.Online)
            _audio.value = Event.State(
                volume = 0.68f,
                muted = false,
                micVolume = 0.80f,
                micMuted = false,
            )
            _stats.value = Event.Stats(
                cpu = 0.34f,
                ram = 0.62f,
                gpu = 0.24f,
                cpuTempC = 61f,
                gpuTempC = 54f,
                rxBps = 2_450_000L,
                txBps = 410_000L,
                ramUsedBytes = 20_000_000_000L,
                ramTotalBytes = 32_000_000_000L,
                cpuMhz = 4200,
                diskFreeBytes = 180_000_000_000L,
                diskTotalBytes = 500_000_000_000L,
                uptimeSecs = 15_420L,
                sessionRxBytes = 85_000_000L,
                sessionTxBytes = 14_000_000L,
                cpuCores = 16,
                cpuBrand = "AMD Ryzen 7",
                gpuEngine = "3D",
                gpuAdapters = listOf(
                    Event.GpuAdapterStats(
                        name = "NVIDIA GeForce RTX 4070",
                        dedicatedTotalBytes = 12_884_901_888L,
                        dedicatedUsedBytes = 4_831_838_208L,
                        usage = 0.24f,
                    ),
                ),
                disks = listOf(
                    Event.DiskInfo(
                        mount = "C:",
                        name = "Windows",
                        freeBytes = 180_000_000_000L,
                        totalBytes = 500_000_000_000L,
                        kind = "NVMe",
                        fileSystem = "NTFS",
                    ),
                ),
            )
            _media.value = Event.NowPlaying(
                title = "Midnight City",
                artist = "M83",
                playing = true,
            )
            val cpuSample = listOf(0.24f, 0.28f, 0.31f, 0.29f, 0.38f, 0.42f, 0.36f, 0.33f, 0.35f, 0.34f)
            val ramSample = listOf(0.58f, 0.59f, 0.60f, 0.60f, 0.61f, 0.61f, 0.62f, 0.62f, 0.62f, 0.62f)
            val gpuSample = listOf(0.16f, 0.20f, 0.22f, 0.19f, 0.26f, 0.28f, 0.25f, 0.23f, 0.24f, 0.24f)
            val diskSample = listOf(0.64f, 0.64f, 0.64f, 0.64f, 0.64f, 0.64f, 0.64f, 0.64f, 0.64f, 0.64f)
            val netSample = listOf(0.18f, 0.24f, 0.42f, 0.35f, 0.56f, 0.48f, 0.39f, 0.44f, 0.52f, 0.46f)
            val gpuVramSample = listOf(0.32f, 0.33f, 0.34f, 0.34f, 0.36f, 0.37f, 0.37f, 0.38f, 0.38f, 0.375f)
            _histories.value = mapOf(
                Widget.CPU to cpuSample,
                Widget.RAM to ramSample,
                Widget.GPU to gpuSample,
                Widget.Disk to diskSample,
                Widget.Network to netSample,
            )
            _gpuVramHistory.value = gpuVramSample
        }
    }
}

private fun networkChanges(context: Context) = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val known = AtomicBoolean(false)
    val listener = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (known.getAndSet(true)) trySend(Unit)
        }
        override fun onLost(network: Network) { trySend(Unit) }
    }
    runCatching { manager.registerDefaultNetworkCallback(listener) }.onFailure { close() }
    awaitClose { runCatching { manager.unregisterNetworkCallback(listener) } }
}

@Suppress("DEPRECATION")
private fun discover(context: Context, id: String) = callbackFlow {
    val nsd = context.getSystemService(NsdManager::class.java)
    val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    val multicast = if (Build.VERSION.SDK_INT < 33) runCatching {
        wifi.createMulticastLock("dekta-discovery").apply { setReferenceCounted(false); acquire() }
    }.getOrNull() else null
    val resolving = AtomicBoolean(false)
    val infoCallback = if (Build.VERSION.SDK_INT >= 34) object : NsdManager.ServiceInfoCallback {
        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) { resolving.set(false) }
        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
            val addresses = serviceInfo.hostAddresses.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
            if (serviceInfo.matchesHost(id) && serviceInfo.port in 1024..65535) {
                trySend(addresses.filter(Pairing::isLan).map { Endpoint(it, serviceInfo.port) })
            }
        }
        override fun onServiceLost() { trySend(emptyList()) }
        override fun onServiceInfoCallbackUnregistered() { resolving.set(false) }
    } else null

    val discovery = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { close() }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            if (serviceInfo.serviceName == id) trySend(emptyList())
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (serviceInfo.serviceName != id || !resolving.compareAndSet(false, true)) return
            runCatching {
                if (Build.VERSION.SDK_INT >= 34 && infoCallback != null) {
                    nsd.registerServiceInfoCallback(serviceInfo, context.mainExecutor, infoCallback)
                } else {
                    nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { resolving.set(false) }
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            resolving.set(false)
                            val host = serviceInfo.host?.hostAddress ?: return
                            if (serviceInfo.matchesHost(id) &&
                                Pairing.isLan(host) && serviceInfo.port in 1024..65535) {
                                trySend(listOf(Endpoint(host, serviceInfo.port)))
                            }
                        }
                    })
                }
            }.onFailure { resolving.set(false) }
        }
    }
    runCatching { nsd.discoverServices("_dekta._tcp.", NsdManager.PROTOCOL_DNS_SD, discovery) }.onFailure { close() }
    awaitClose {
        runCatching { nsd.stopServiceDiscovery(discovery) }
        if (Build.VERSION.SDK_INT >= 34 && infoCallback != null) {
            runCatching { nsd.unregisterServiceInfoCallback(infoCallback) }
        }
        runCatching { multicast?.release() }
    }
}

private fun NsdServiceInfo.matchesHost(id: String): Boolean =
    attributes["id"]?.decodeToString() == id && attributes["v"]?.decodeToString() == WIRE_VERSION.toString()
