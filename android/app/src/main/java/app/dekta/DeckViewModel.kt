package app.dekta

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Context.store by preferencesDataStore("dekta")
private val deckKey = stringPreferencesKey("local_deck")
private const val MAX_IMPORT = 6 * 1024 * 1024
private const val DISCONNECT_GRACE_MS = 12_000L

class DeckViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application
    private val _deck = MutableStateFlow<LocalDeck?>(null)
    val deck = _deck.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()
    val connection = Connection(application)
    private val pendingToggles = mutableMapOf<String, Triple<String, Boolean, Long>>()
    private val writes = Channel<LocalDeck>(Channel.CONFLATED)
    private var client: Job? = null
    private var disconnectJob: Job? = null
    private var activeHostId: String? = null
    private var candidate: Pairing? = null
    private var visible = false

    init {
        viewModelScope.launch {
            connection.actionFeedback.collect { event ->
                when (event) {
                    is Event.ActionApplied -> pendingToggles.remove(event.id)?.let { (tile, value) -> toggle(tile, value) }
                    is Event.Error -> event.id?.let(pendingToggles::remove)
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            connection.link.collect { if (it.status != LinkStatus.Online) pendingToggles.clear() }
        }
        viewModelScope.launch {
            val saved = runCatching {
                withContext(Dispatchers.Default) {
                    context.store.data.first()[deckKey]?.let { WireJson.decodeFromString<LocalDeck>(it) }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _notice.value = "Deck could not load"
            }
            val loaded = saved.getOrNull()
            val initial = (loaded ?: LocalDeck()).prunedToggles()
            _deck.value = initial
            connection.setStatsInterval(initial.preferences.updateRate.ms)
            if (saved.isSuccess && initial != loaded) writes.trySend(initial)
            restart()
            for (value in writes) {
                try {
                    val encoded = withContext(Dispatchers.Default) { WireJson.encodeToString(value) }
                    context.store.edit { it[deckKey] = encoded }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    _notice.value = "Deck could not save"
                }
            }
        }
    }

    fun resumed(active: Boolean) {
        if (active) {
            disconnectJob?.cancel()
            disconnectJob = null
            if (visible) {
                if (connection.link.value.status == LinkStatus.Online) connection.requestState()
                else if (client?.isActive == true) connection.reconnectSoon()
                return
            }
            visible = true
            if (client?.isActive == true) {
                if (connection.link.value.status == LinkStatus.Online) connection.requestState()
                else connection.reconnectSoon()
            } else {
                restart()
            }
            return
        }
        if (!visible) return
        visible = false
        if (disconnectJob?.isActive != true) {
            disconnectJob = viewModelScope.launch {
                kotlinx.coroutines.delay(DISCONNECT_GRACE_MS)
                if (!visible) restart()
            }
        }
    }

    fun retry() = restart()

    fun clearNotice() { _notice.value = null }
    fun showNotice(message: String) { _notice.value = message }

    fun readPairing(raw: String): Boolean {
        val pair = if (raw.length <= 2048) runCatching { WireJson.decodeFromString<Pairing>(raw) }.getOrNull() else null
        if (pair == null || !pair.valid()) {
            showNotice("Invalid QR")
            return false
        }
        candidate = pair
        clearNotice()
        restart()
        return true
    }

    fun selectHost(hostId: String) {
        val target = _deck.value?.hosts?.firstOrNull { it.pairing.hostId == hostId }?.pairing ?: return
        if (candidate == null && _deck.value?.pairing?.hostId == hostId) return
        candidate = null
        clearNotice()
        mutate { it.copy(pairing = target) }
        restart()
    }

    fun renameHost(hostId: String, name: String) {
        val trimmed = name.trim().take(32)
        mutate { local ->
            local.copy(hosts = local.hosts.map { if (it.pairing.hostId == hostId) it.copy(name = trimmed) else it })
        }
    }

    fun forgetHost(hostId: String) {
        val wasActive = _deck.value?.pairing?.hostId == hostId
        if (wasActive) candidate = null
        mutate { local ->
            val remaining = local.hosts.filterNot { it.pairing.hostId == hostId }
            val nextPairing = if (local.pairing?.hostId == hostId) remaining.firstOrNull()?.pairing else local.pairing
            local.copy(pairing = nextPairing, hosts = remaining)
        }
        if (wasActive) restart()
    }

    fun forget() {
        val activeId = _deck.value?.pairing?.hostId
        if (activeId != null) {
            forgetHost(activeId)
        } else {
            candidate = null
            mutate { it.copy(pairing = null) }
            restart()
        }
    }

    private fun restart() {
        disconnectJob?.cancel()
        disconnectJob = null
        val previous = client
        previous?.cancel()
        val target = candidate ?: _deck.value?.pairing
        val sameHost = target != null && target.hostId == activeHostId
        connection.reset(clearHistory = !sameHost)
        if (!visible || target == null) {
            if (target == null) activeHostId = null
            client = null
            return
        }
        activeHostId = target.hostId
        if (!target.usbOnly && Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
        ) {
            client = null
            connection.requireLanPermission()
            return
        }
        val pairing = candidate != null
        client = viewModelScope.launch {
            previous?.join()
            val problem = connection.run(target, pairing) { updated ->
                if (candidate == target || _deck.value?.pairing?.deviceId == target.deviceId) {
                    candidate = null
                    mutate { local ->
                        val existingIndex = local.hosts.indexOfFirst { it.pairing.hostId == updated.hostId }
                        val updatedHosts = if (existingIndex >= 0) {
                            local.hosts.mapIndexed { i, h -> if (i == existingIndex) h.copy(pairing = updated) else h }
                        } else {
                            val label = updated.addresses.firstOrNull() ?: "PC ${local.hosts.size + 1}"
                            local.hosts + SavedHost(pairing = updated, name = label)
                        }
                        local.copy(pairing = updated, hosts = updatedHosts)
                    }
                }
            }
            if (problem != null && candidate == target) candidate = null
        }
    }

    private fun mutate(change: (LocalDeck) -> LocalDeck) {
        val before = _deck.value ?: return
        val after = change(before)
        if (before != after) {
            _deck.value = after
            writes.trySend(after)
        }
    }

    fun settings(change: (Preferences) -> Preferences) {
        val next = change(_deck.value?.preferences ?: return)
        connection.setStatsInterval(next.updateRate.ms)
        mutate { it.copy(preferences = next) }
    }

    /** Replaces the current profile's pages with a preset. */
    fun applyPreset(preset: DeckPreset) = mutate { local ->
        val id = local.manualProfile ?: local.profiles.first().id
        local.copy(
            profiles = local.profiles.map { profile ->
                if (profile.id == id) profile.copy(pages = preset.pages.map(Page::fresh)) else profile
            },
            manualProfile = id,
            // Keep other profiles' switch states; prune only the tiles this preset replaced.
        ).prunedToggles()
    }

    fun select(id: String) = mutate { it.copy(manualProfile = id) }

    fun profile(profile: Profile) = mutate { local ->
        val next = if (local.profiles.any { it.id == profile.id }) {
            local.profiles.map { if (it.id == profile.id) profile else it }
        } else if (local.profiles.size < 32) local.profiles + profile else local.profiles
        local.copy(profiles = next)
    }

    fun deleteProfile(id: String) = mutate { local ->
        if (local.profiles.size <= 1) local else local.copy(profiles = local.profiles.filterNot { it.id == id },
            manualProfile = local.manualProfile?.takeUnless { it == id }).prunedToggles()
    }

    fun pages(profileId: String, folders: List<String>, change: (List<Page>) -> List<Page>) = mutate { local ->
        local.copy(profiles = local.profiles.map { profile ->
            if (profile.id == profileId) profile.copy(pages = removeBrokenLinks(updatePages(profile.pages, folders, change))) else profile
        }).prunedToggles()
    }

    fun tiles(profileId: String, folders: List<String>, pageId: String, change: (List<Tile>) -> List<Tile>) =
        pages(profileId, folders) { pages -> pages.map { if (it.id == pageId) it.copy(tiles = change(it.tiles)) else it } }

    fun moveTileBetweenPages(
        profileId: String,
        folders: List<String>,
        fromPageId: String,
        toPageId: String,
        tileId: String,
        targetTileId: String? = null,
    ) = pages(profileId, folders) { list ->
        if (fromPageId == toPageId) return@pages list
        val moving = list.firstOrNull { it.id == fromPageId }?.tiles?.firstOrNull { it.id == tileId } ?: return@pages list
        val destCount = list.firstOrNull { it.id == toPageId }?.tiles?.size ?: return@pages list
        if (destCount >= 96) return@pages list
        list.map { p ->
            when (p.id) {
                fromPageId -> p.copy(tiles = p.tiles.filterNot { it.id == tileId })
                toPageId -> {
                    val dest = p.tiles.toMutableList()
                    val idx = targetTileId?.let { tid -> dest.indexOfFirst { it.id == tid } }?.takeIf { it >= 0 }
                    if (idx != null) dest.add(idx, moving) else dest.add(moving)
                    p.copy(tiles = dest)
                }
                else -> p
            }
        }
    }

    private fun toggle(id: String, value: Boolean) = mutate { it.copy(toggles = it.toggles + (id to value)) }

    fun press(tile: Tile, action: Action, customValue: Boolean? = null) {
        val now = android.os.SystemClock.elapsedRealtime()
        pendingToggles.entries.removeIf { now - it.value.third > 35_000 }
        if (customValue != null && pendingToggles.values.any { it.first == tile.id }) return
        val id = newId()
        if (connection.press(id, action) && customValue != null) {
            pendingToggles[id] = Triple(tile.id, customValue, now)
        }
    }

    fun exportTo(uri: Uri) {
        val file = DeckFile(profiles = _deck.value?.profiles ?: return)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(WireJson.encodeToString(file).encodeToByteArray())
                    } ?: error("No output")
                }
                showNotice("Exported")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { showNotice("Export failed") }
        }
    }

    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: error("No input")
                    val bytes = input.use { stream ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count == -1) break
                            require(output.size() + count <= MAX_IMPORT)
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    val json = bytes.decodeToString()
                    require(shallowJson(json))
                    WireJson.decodeFromString<DeckFile>(json).validated()
                }
                mutate { it.copy(profiles = file.profiles, manualProfile = file.profiles.first().id, toggles = emptyMap()) }
                showNotice("Imported")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { showNotice("Invalid deck file") }
        }
    }
}

private fun shallowJson(text: String): Boolean {
    var depth = 0
    var quoted = false
    var escaped = false
    for (c in text) {
        if (quoted) {
            if (escaped) escaped = false
            else if (c == '\\') escaped = true
            else if (c == '"') quoted = false
        } else when (c) {
            '"' -> quoted = true
            '{', '[' -> if (++depth > 48) return false
            '}', ']' -> if (--depth < 0) return false
        }
    }
    return depth == 0 && !quoted
}
