@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package app.dekta

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator

const val WIRE_VERSION = 1

val WireJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

@Serializable
data class Pairing(
    val v: Int,
    val type: String,
    @SerialName("host_id") val hostId: String,
    val addresses: List<String>,
    val port: Int,
    val fingerprint: String,
    @SerialName("device_id") val deviceId: String,
    val token: String,
    val transport: String? = null,
) {
    val usbOnly: Boolean get() = transport == "usb"

    fun valid() = v == WIRE_VERSION && type == "pairing" && port in 1024..65535 &&
        hostId.matches(idFormat) && deviceId.matches(idFormat) &&
        fingerprint.matches(secretFormat) && token.matches(secretFormat) &&
        addresses.size <= 12 && addresses.all(::isLan) &&
        (transport == null || (usbOnly && addresses.isEmpty()))

    companion object {
        private val idFormat = Regex("[0-9a-f]{32}")
        private val secretFormat = Regex("[0-9a-f]{64}")

        fun isLan(host: String): Boolean {
            val parts = host.split('.').map { it.toIntOrNull() ?: return false }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return false
            val (a, b) = parts
            return a == 10 || a == 127 || (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) || (a == 169 && b == 254)
        }
    }
}

@Serializable
enum class MediaOperation {
    @SerialName("play_pause") PlayPause,
    @SerialName("next") Next,
    @SerialName("previous") Previous,
    @SerialName("stop") Stop,
}

@Serializable
enum class VolumeOperation {
    @SerialName("set") Set,
    @SerialName("up") Up,
    @SerialName("down") Down,
    @SerialName("mute") Mute,
}

@Serializable
enum class WindowOperation {
    @SerialName("minimize") Minimize,
    @SerialName("maximize") Maximize,
    @SerialName("restore") Restore,
    @SerialName("close") Close,
}

@Serializable
enum class PowerOperation {
    @SerialName("lock") Lock,
    @SerialName("sleep") Sleep,
}

@Serializable
@JsonClassDiscriminator("kind")
sealed interface Action {
    @Serializable @SerialName("hotkey") data class Hotkey(val keys: List<Int>) : Action
    @Serializable @SerialName("text") data class Text(val text: String) : Action
    @Serializable @SerialName("launch") data class Launch(val target: String) : Action
    @Serializable @SerialName("media") data class Media(val operation: MediaOperation) : Action
    @Serializable @SerialName("volume") data class Volume(val operation: VolumeOperation, val value: Float? = null) : Action
    @Serializable @SerialName("app_volume") data class AppVolume(val app: String, val operation: VolumeOperation, val value: Float? = null) : Action
    @Serializable @SerialName("mic_mute") data object MicMute : Action
    @Serializable @SerialName("output") data class Output(val device: String) : Action
    @Serializable @SerialName("command") data class Command(val program: String, val args: List<String>) : Action
    @Serializable @SerialName("window") data class Window(val operation: WindowOperation) : Action
    @Serializable @SerialName("power") data class Power(val operation: PowerOperation) : Action
    @Serializable @SerialName("sequence") data class Sequence(val steps: List<Action>) : Action
    @Serializable @SerialName("delay") data class Delay(val ms: Int) : Action
}

fun Action.isFader() = (this is Action.Volume && operation == VolumeOperation.Set) ||
    (this is Action.AppVolume && operation == VolumeOperation.Set)

fun Action.valid(nested: Boolean = false): Boolean {
    fun String.validString(max: Int) = isNotBlank() && codePointCount(0, length) <= max && '\u0000' !in this
    fun Float?.validLevel() = this == null || this in 0f..1f
    return when (this) {
        is Action.Hotkey -> keys.size in 1..8 && keys.all { it in 1..254 }
        is Action.Text -> text.length <= 2048 && '\u0000' !in text
        is Action.Launch -> target.validString(2048)
        is Action.Volume -> value.validLevel()
        is Action.AppVolume -> app.validString(260) && '/' !in app && '\\' !in app && value.validLevel()
        is Action.Output -> device.validString(512)
        is Action.Command -> program.validString(2048) && args.size <= 32 && args.all {
            it.codePointCount(0, it.length) <= 2048 && '\u0000' !in it
        }
        is Action.Sequence -> !nested && steps.size in 1..32 && steps.all { it.valid(true) } &&
            steps.filterIsInstance<Action.Delay>().sumOf { it.ms } <= 30_000
        is Action.Delay -> nested && ms in 0..10_000
        else -> true
    }
}

@Serializable
sealed interface Request {
    val v: Int

    @Serializable @SerialName("hello")
    data class Hello(
        @SerialName("device_id") val deviceId: String,
        val token: String,
        val name: String,
        override val v: Int = WIRE_VERSION,
    ) : Request

    @Serializable @SerialName("press")
    data class Press(val id: String, val action: Action, override val v: Int = WIRE_VERSION) : Request

    @Serializable @SerialName("release")
    data class Release(val id: String, override val v: Int = WIRE_VERSION) : Request

    @Serializable @SerialName("slider")
    data class Slider(val id: String, val action: Action, val value: Float, override val v: Int = WIRE_VERSION) : Request

    @Serializable @SerialName("request_state")
    data class RequestState(override val v: Int = WIRE_VERSION) : Request
}

@Serializable
data class OutputDevice(val id: String, val name: String)

@Serializable
data class AppAudio(val app: String, val volume: Float, val muted: Boolean)

@Serializable
sealed interface Event {
    val v: Int

    @Serializable @SerialName("pairing_pending")
    data class PairingPending(override val v: Int) : Event

    @Serializable @SerialName("welcome")
    data class Welcome(@SerialName("host_id") val hostId: String, override val v: Int) : Event

    @Serializable @SerialName("state")
    data class State(
        override val v: Int = WIRE_VERSION,
        val volume: Float? = null,
        val muted: Boolean? = null,
        @SerialName("mic_muted") val micMuted: Boolean? = null,
        val paused: Boolean = false,
        @SerialName("output_id") val outputId: String? = null,
        val outputs: List<OutputDevice> = emptyList(),
        val apps: List<AppAudio> = emptyList(),
    ) : Event

    @Serializable
    data class DiskInfo(
        val mount: String = "",
        val name: String = "",
        @SerialName("free_bytes") val freeBytes: Long = 0,
        @SerialName("total_bytes") val totalBytes: Long = 0,
        val kind: String = "",
        @SerialName("file_system") val fileSystem: String = "",
    )

    @Serializable @SerialName("stats")
    data class Stats(
        override val v: Int = WIRE_VERSION,
        val cpu: Float? = null,
        val ram: Float? = null,
        val gpu: Float? = null,
        @SerialName("rx_bps") val rxBps: Long = 0,
        @SerialName("tx_bps") val txBps: Long = 0,
        @SerialName("ram_used_bytes") val ramUsedBytes: Long = 0,
        @SerialName("ram_total_bytes") val ramTotalBytes: Long = 0,
        @SerialName("cpu_mhz") val cpuMhz: Int = 0,
        @SerialName("disk_free_bytes") val diskFreeBytes: Long = 0,
        @SerialName("disk_total_bytes") val diskTotalBytes: Long = 0,
        @SerialName("uptime_secs") val uptimeSecs: Long = 0,
        @SerialName("session_rx_bytes") val sessionRxBytes: Long = 0,
        @SerialName("session_tx_bytes") val sessionTxBytes: Long = 0,
        @SerialName("cpu_cores") val cpuCores: Int = 0,
        @SerialName("cpu_brand") val cpuBrand: String = "",
        @SerialName("swap_used_bytes") val swapUsedBytes: Long = 0,
        @SerialName("swap_total_bytes") val swapTotalBytes: Long = 0,
        @SerialName("gpu_engine") val gpuEngine: String = "",
        val disks: List<DiskInfo> = emptyList(),
    ) : Event

    @Serializable @SerialName("now_playing")
    data class NowPlaying(
        override val v: Int = WIRE_VERSION,
        val title: String = "",
        val artist: String = "",
        val playing: Boolean = false,
        val art: String? = null,
    ) : Event

    @Serializable @SerialName("foreground_app")
    data class ForegroundApp(val name: String, override val v: Int) : Event

    @Serializable @SerialName("action_applied")
    data class ActionApplied(val id: String, override val v: Int) : Event

    @Serializable @SerialName("error")
    data class Error(val code: String, val message: String, val id: String? = null, override val v: Int) : Event
}
