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
    private val history = ProfileHistory()
    private val _canUndo = MutableStateFlow(false)
    val canUndo = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo = _canRedo.asStateFlow()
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

    private fun mutate(recordUndo: Boolean = false, change: (LocalDeck) -> LocalDeck) {
        val before = _deck.value ?: return
        val after = change(before)
        if (before != after) {
            if (recordUndo && before.profiles != after.profiles) {
                history.record(before.profiles)
                _canUndo.value = history.canUndo
                _canRedo.value = history.canRedo
            }
            _deck.value = after
            writes.trySend(after)
        }
    }

    fun undo() {
        val current = _deck.value ?: return
        val prev = history.undo(current.profiles) ?: return
        _canUndo.value = history.canUndo
        _canRedo.value = history.canRedo
        val next = current.copy(profiles = prev).prunedToggles()
        _deck.value = next
        writes.trySend(next)
        showNotice("Undid change")
    }

    fun redo() {
        val current = _deck.value ?: return
        val nextProfiles = history.redo(current.profiles) ?: return
        _canUndo.value = history.canUndo
        _canRedo.value = history.canRedo
        val next = current.copy(profiles = nextProfiles).prunedToggles()
        _deck.value = next
        writes.trySend(next)
        showNotice("Redid change")
    }

    fun settings(change: (Preferences) -> Preferences) {
        val next = change(_deck.value?.preferences ?: return)
        connection.setStatsInterval(next.updateRate.ms)
        mutate { it.copy(preferences = next) }
    }

    /** Replaces the current profile's pages with a preset. */
    fun applyPreset(preset: DeckPreset, id: String) = mutate(recordUndo = true) { local ->
        local.copy(
            profiles = local.profiles.map { profile ->
                if (profile.id == id) profile.copy(pages = copyDeckPages(preset.pages)) else profile
            },
            manualProfile = id,
            // Keep other profiles' switch states; prune only the tiles this preset replaced.
        ).prunedToggles()
    }

    fun saveCustomDeck(profileId: String) {
        val profile = _deck.value?.profiles?.firstOrNull { it.id == profileId } ?: return
        val preset = DeckPreset(profile.id, profile.name, "Custom deck", profile.pages)
        mutate { local ->
            local.copy(customDecks = listOf(preset) + local.customDecks.filterNot { it.id == preset.id })
        }
        showNotice("Saved ${profile.name} as a custom deck")
    }

    fun select(id: String) = mutate { it.copy(manualProfile = id) }

    fun profile(profile: Profile) = mutate(recordUndo = true) { local ->
        val next = if (local.profiles.any { it.id == profile.id }) {
            local.profiles.map { if (it.id == profile.id) profile else it }
        } else if (local.profiles.size < 32) local.profiles + profile else local.profiles
        local.copy(profiles = next)
    }

    fun duplicateProfile(id: String): Profile? {
        val local = _deck.value ?: return null
        if (local.profiles.size >= 32) return null
        val source = local.profiles.firstOrNull { it.id == id } ?: return null
        val taken = local.profiles.map { it.name.trim().lowercase() }.toSet()
        var copyName = "${source.name} copy".take(32)
        var n = 2
        while (copyName.trim().lowercase() in taken) {
            copyName = "${source.name.take(24)} $n"
            n++
        }
        val created = source.copy(
            id = newId(),
            name = copyName,
            app = "",
            pages = source.pages.map(Page::fresh),
        )
        mutate(recordUndo = true) { state ->
            state.copy(profiles = state.profiles + created, manualProfile = created.id)
        }
        return created
    }

    fun deleteProfile(id: String) = mutate(recordUndo = true) { local ->
        if (local.profiles.size <= 1) local else local.copy(profiles = local.profiles.filterNot { it.id == id },
            manualProfile = local.manualProfile?.takeUnless { it == id }).prunedToggles()
    }

    fun pages(profileId: String, folders: List<String>, change: (List<Page>) -> List<Page>) = mutate(recordUndo = true) { local ->
        local.copy(profiles = local.profiles.map { profile ->
            if (profile.id == profileId) profile.copy(pages = removeBrokenLinks(updatePages(profile.pages, folders, change))) else profile
        }).prunedToggles()
    }

    fun duplicatePage(profileId: String, folders: List<String>, pageId: String): Page? {
        var created: Page? = null
        pages(profileId, folders) { list ->
            val (next, duplicated) = duplicatePageInList(list, pageId)
            created = duplicated
            next
        }
        return created
    }

    fun movePage(profileId: String, folders: List<String>, pageId: String, delta: Int) {
        pages(profileId, folders) { list -> movePageInList(list, pageId, delta) }
    }

    fun copyOrMoveTile(
        profileId: String,
        folders: List<String>,
        fromPageId: String,
        toPageId: String,
        tile: Tile,
        removeOriginal: Boolean,
    ) {
        pages(profileId, folders) { list ->
            copyOrMoveTileInPages(list, fromPageId, toPageId, tile, removeOriginal)
        }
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
        moveTileAcrossPages(list, fromPageId, toPageId, tileId, targetTileId)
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

    fun importFrom(uri: Uri, merge: Boolean = false) {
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
                if (merge) {
                    var addedCount = 0
                    mutate(recordUndo = true) {
                        val (merged, added) = mergeImportedProfiles(it.profiles, file.profiles)
                        addedCount = added
                        it.copy(profiles = merged)
                    }
                    showNotice(
                        if (addedCount > 0) "Added $addedCount profile${if (addedCount == 1) "" else "s"}"
                        else "Profile limit reached (32)",
                    )
                } else {
                    mutate(recordUndo = true) {
                        it.copy(profiles = file.profiles, manualProfile = file.profiles.first().id, toggles = emptyMap())
                    }
                    showNotice("Imported")
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { showNotice("Invalid deck file") }
        }
    }
}

internal class ProfileHistory(private val capacity: Int = 30) {
    private val undoStack = ArrayDeque<List<Profile>>()
    private val redoStack = ArrayDeque<List<Profile>>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun record(previous: List<Profile>) {
        if (undoStack.size >= capacity) undoStack.removeFirst()
        undoStack.addLast(previous)
        redoStack.clear()
    }

    fun undo(current: List<Profile>): List<Profile>? {
        val prev = undoStack.removeLastOrNull() ?: return null
        if (redoStack.size >= capacity) redoStack.removeFirst()
        redoStack.addLast(current)
        return prev
    }

    fun redo(current: List<Profile>): List<Profile>? {
        val next = redoStack.removeLastOrNull() ?: return null
        if (undoStack.size >= capacity) undoStack.removeFirst()
        undoStack.addLast(current)
        return next
    }
}

internal fun moveTileAcrossPages(
    pages: List<Page>,
    fromPageId: String,
    toPageId: String,
    tileId: String,
    targetTileId: String? = null,
): List<Page> {
    if (fromPageId == toPageId) return pages
    val moving = pages.firstOrNull { it.id == fromPageId }?.tiles?.firstOrNull { it.id == tileId } ?: return pages
    val destCount = pages.firstOrNull { it.id == toPageId }?.tiles?.size ?: return pages
    if (destCount >= 96) return pages
    return pages.map { p ->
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
