package app.dekta

import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

@Serializable
enum class TileKind(val label: String) {
    Button("Button"), Toggle("Toggle"), Fader("Fader"), Knob("Knob"),
    Meter("Meter"), Clock("Clock"), NowPlaying("Now playing"), Folder("Folder"), Page("Page link"),
}

@Serializable
enum class Tint(val label: String) {
    Aqua("Aqua"), Lime("Lime"), Magenta("Magenta"), Amber("Amber"), Violet("Violet"), Red("Red"),
}

@Serializable
enum class Widget(val label: String) {
    CPU("CPU"), RAM("RAM"), GPU("GPU"), Network("Network"), Disk("Disk"), Uptime("Uptime"),
}

@Serializable
enum class Glyph(val label: String) {
    Bolt("Bolt"), Keyboard("Keyboard"), Text("Text"), Launch("Launch"), Play("Play"),
    Previous("Previous"), Next("Next"), Audio("Audio"), Mute("Mute"), Mic("Mic"),
    Monitor("Monitor"), Chip("Chip"), Network("Network"), Clock("Clock"), Folder("Folder"),
    Back("Back"), Page("Page"), Power("Power"), Lock("Lock"), Terminal("Terminal"),
    Window("Window"), Music("Music"), Plus("Add"), Emoji("Emoji"), Image("Image"),
}

@Serializable
data class TileIcon(
    val glyph: Glyph = Glyph.Bolt,
    val emoji: String = "",
    val image: String? = null,
)

@Serializable
data class Tile(
    val id: String = newId(),
    val label: String = "",
    val kind: TileKind = TileKind.Button,
    val tint: Tint = Tint.Aqua,
    val icon: TileIcon = TileIcon(),
    val cols: Int = 1,
    val rows: Int = 1,
    val action: Action? = null,
    val offAction: Action? = null,
    val widget: Widget = Widget.CPU,
    val disk: String = "",
    val children: List<Page> = emptyList(),
    val destination: String? = null,
    val vertical: Boolean = true,
) {
    fun duplicate(): Tile = copy(id = newId(), children = children.map { page ->
        page.copy(id = newId(), tiles = page.tiles.map(Tile::duplicate))
    })

    fun valid(): Boolean = label.length <= 40 && cols in 1..4 && rows in 1..3 &&
        disk.length <= 64 &&
        icon.emoji.length <= 24 && (icon.image?.length ?: 0) <= 120_000 &&
        (icon.glyph != Glyph.Emoji || icon.emoji.isNotBlank()) &&
        (icon.glyph != Glyph.Image || icon.image != null) &&
        (kind == TileKind.Folder || children.isEmpty()) &&
        when (kind) {
            TileKind.Button -> action?.valid() == true
            TileKind.Toggle -> action?.valid() == true && (offAction == null || offAction.valid())
            TileKind.Fader, TileKind.Knob -> action?.isFader() == true && action.valid()
            TileKind.Folder -> children.isNotEmpty()
            TileKind.Page -> destination != null
            else -> true
        }
}

@Serializable
data class Page(
    val id: String = newId(),
    val name: String = "Page",
    val tiles: List<Tile> = emptyList(),
)

@Serializable
data class Profile(
    val id: String = newId(),
    val name: String = "Deck",
    val app: String = "",
    val pages: List<Page> = listOf(Page()),
)

@Serializable
data class DeckFile(val v: Int = 1, val profiles: List<Profile>) {
    fun validated(): DeckFile {
        require(v == 1 && profiles.size in 1..32)
        val ids = mutableSetOf<String>()
        fun id(value: String) = require(value.length in 1..64 && ids.add(value))
        fun pages(values: List<Page>, depth: Int) {
            require(values.size in 1..32 && depth <= 8)
            values.forEach { page ->
                id(page.id)
                require(page.name.isNotBlank() && page.name.length <= 32 && page.tiles.size <= 96)
                page.tiles.forEach { tile ->
                    id(tile.id)
                    require(tile.valid())
                    if (tile.kind == TileKind.Folder) pages(tile.children, depth + 1)
                }
            }
        }
        profiles.forEach {
            id(it.id)
            require(it.name.isNotBlank() && it.name.length <= 32 && it.app.length <= 260)
            pages(it.pages, 0)
            val destinations = pageIds(it.pages)
            require(allTiles(it.pages).all { tile -> tile.kind != TileKind.Page || tile.destination in destinations })
        }
        return this
    }
}

@Serializable
enum class ThemeMode(val label: String) {
    System("System"), Dark("Dark"), Light("Light"),
}

@Serializable
enum class GridDensity(val label: String, val targetDp: Int) {
    Compact("Compact", 104), Standard("Standard", 126), Large("Large", 156),
}

@Serializable
enum class IdleDelay(val label: String, val ms: Long) {
    Short("30s", 30_000L), Medium("90s", 90_000L), Long("5m", 300_000L),
}

@Serializable
enum class HapticStrength(val label: String) {
    Light("Light"), Crisp("Crisp"),
}

@Serializable
enum class UpdateRate(val label: String, val ms: Long) {
    Fast("1s", 1_000L), Normal("2s", 2_000L), Slow("5s", 5_000L), Relaxed("10s", 10_000L),
}

@Serializable
data class Preferences(
    val haptics: Boolean = true,
    val hapticStrength: HapticStrength = HapticStrength.Crisp,
    val sound: Boolean = false,
    val autoSwitchProfile: Boolean = true,
    val confirmPower: Boolean = false,
    val lockLayout: Boolean = false,
    val longPressToEdit: Boolean = true,
    val nowPlayingTapOpensDetail: Boolean = false,
    val keepAwake: Boolean = true,
    val dimIdle: Boolean = false,
    val idleDelay: IdleDelay = IdleDelay.Medium,
    val theme: ThemeMode = ThemeMode.System,
    val dynamicColor: Boolean = true,
    val oledBlack: Boolean = true,
    val gridDensity: GridDensity = GridDensity.Standard,
    val updateRate: UpdateRate = UpdateRate.Fast,
    val showLabels: Boolean = true,
    val tileCornerRadiusDp: Int = 24,
    val tileGapDp: Int = 10,
    val animations: Boolean = true,
    val immersive: Boolean = true,
    val allowPortrait: Boolean = false,
)

@Serializable
data class SavedHost(
    val pairing: Pairing,
    val name: String = "",
) {
    fun displayName(): String = name.ifBlank {
        pairing.addresses.firstOrNull() ?: "USB PC (${pairing.hostId.take(6)})"
    }
}

@Serializable
data class LocalDeck(
    val profiles: List<Profile> = starterDeck(),
    val manualProfile: String? = null,
    val preferences: Preferences = Preferences(),
    val pairing: Pairing? = null,
    val hosts: List<SavedHost> = emptyList(),
    val toggles: Map<String, Boolean> = emptyMap(),
    val customDecks: List<DeckPreset> = emptyList(),
)

data class PagePath(val id: String, val name: String, val ancestors: List<String>)

fun pagePaths(pages: List<Page>, ancestors: List<String> = emptyList(), prefix: String = ""): List<PagePath> =
    pages.flatMap { page ->
        listOf(PagePath(page.id, prefix + page.name, ancestors)) +
            page.tiles.filter { it.kind == TileKind.Folder }.flatMap { folder ->
                val label = folder.label.ifBlank { "Folder" }
                pagePaths(folder.children, ancestors + folder.id, "$prefix$label / ")
            }
    }

/** All page IDs, without building the display path of every page. */
fun pageIds(pages: List<Page>): Set<String> = buildSet {
    fun walk(level: List<Page>) {
        for (page in level) {
            add(page.id)
            for (tile in page.tiles) if (tile.kind == TileKind.Folder) walk(tile.children)
        }
    }
    walk(pages)
}

/** Finds one page and stops there, instead of naming every page in the deck. */
fun pagePath(
    pages: List<Page>,
    id: String,
    ancestors: List<String> = emptyList(),
    prefix: String = "",
): PagePath? {
    for (page in pages) {
        if (page.id == id) return PagePath(page.id, prefix + page.name, ancestors)
        for (tile in page.tiles) {
            if (tile.kind != TileKind.Folder) continue
            val label = tile.label.ifBlank { "Folder" }
            pagePath(tile.children, id, ancestors + tile.id, "$prefix$label / ")?.let { return it }
        }
    }
    return null
}

private fun allTiles(pages: List<Page>): Sequence<Tile> = pages.asSequence().flatMap { page ->
    page.tiles.asSequence().flatMap { sequenceOf(it) + allTiles(it.children) }
}

fun tileIds(pages: List<Page>): Set<String> = allTiles(pages).map { it.id }.toSet()

/** Drops remembered toggle state for tiles (or whole profiles) that no longer exist. */
fun LocalDeck.prunedToggles(): LocalDeck {
    var result = this
    if (toggles.isNotEmpty()) {
        val live = profiles.flatMap { tileIds(it.pages) }.toSet()
        val kept = toggles.filterKeys { it in live }
        if (kept.size != toggles.size) result = result.copy(toggles = kept)
    }
    if (pairing != null && hosts.none { it.pairing.hostId == pairing.hostId }) {
        val label = pairing.addresses.firstOrNull() ?: "PC ${hosts.size + 1}"
        result = result.copy(hosts = hosts + SavedHost(pairing = pairing, name = label))
    }
    return result
}

fun findFolder(pages: List<Page>, id: String): Tile? =
    pages.asSequence().flatMap { it.tiles.asSequence() }.firstOrNull { it.kind == TileKind.Folder && it.id == id }

fun pagesAt(profile: Profile, folders: List<String>): List<Page> =
    folders.fold(profile.pages) { pages, id -> findFolder(pages, id)?.children ?: return profile.pages }

fun updatePages(pages: List<Page>, folders: List<String>, change: (List<Page>) -> List<Page>): List<Page> {
    val folder = folders.firstOrNull() ?: return change(pages)
    return pages.map { page ->
        page.copy(tiles = page.tiles.map { tile ->
            if (tile.id == folder) tile.copy(children = updatePages(tile.children, folders.drop(1), change)) else tile
        })
    }
}

fun removeBrokenLinks(pages: List<Page>): List<Page> {
    val allowed = pageIds(pages)
    fun clean(level: List<Page>): List<Page> = level.map { page ->
        page.copy(tiles = page.tiles.filter { it.kind != TileKind.Page || it.destination in allowed }
            .map { it.copy(children = clean(it.children)) })
    }
    return clean(pages)
}

fun tileLabelError(label: String): String? =
    if (label.isBlank()) "Title can't be blank" else null

/** Trimmed, case-insensitive page-name check; `currentId` is the page being renamed. */
fun pageNameError(name: String, pages: List<Page>, currentId: String? = null): String? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> "Name can't be blank"
        pages.any { it.id != currentId && it.name.trim().equals(trimmed, ignoreCase = true) } ->
            "Name already used"
        else -> null
    }
}

@Serializable
data class DeckPreset(val id: String, val name: String, val detail: String, val pages: List<Page>)

data class TilePreset(
    val id: String,
    val name: String,
    val detail: String,
    val category: String,
    val tile: Tile,
    val needsConfig: Boolean = false,
)

object TilePresets {
    fun all(depth: Int = 0, defaultDestination: String? = null): List<TilePreset> = buildList {
        fun meter(id: String, widget: Widget, tint: Tint, glyph: Glyph, detail: String, cols: Int = 1, rows: Int = 1) =
            TilePreset(
                id = id,
                name = widget.label,
                detail = detail,
                category = "System monitors",
                tile = Tile(label = widget.label, icon = TileIcon(glyph), kind = TileKind.Meter, widget = widget, tint = tint, cols = cols, rows = rows),
            )

        add(meter("cpu", Widget.CPU, Tint.Aqua, Glyph.Chip, "CPU usage, clock speed & threads", cols = 2))
        add(meter("cpu-graph", Widget.CPU, Tint.Aqua, Glyph.Chip, "CPU utilization with live chart", cols = 2, rows = 2))
        add(meter("ram", Widget.RAM, Tint.Violet, Glyph.Chip, "Memory used, free & total capacity", cols = 2))
        add(meter("ram-graph", Widget.RAM, Tint.Violet, Glyph.Chip, "RAM usage with live chart", cols = 2, rows = 2))
        add(meter("gpu", Widget.GPU, Tint.Magenta, Glyph.Chip, "GPU utilization & active engine"))
        add(meter("gpu-graph", Widget.GPU, Tint.Magenta, Glyph.Chip, "GPU utilization & VRAM with live chart", cols = 2, rows = 2))
        add(meter("disk", Widget.Disk, Tint.Lime, Glyph.Monitor, "Drive name, used & total storage", cols = 2))
        add(meter("network", Widget.Network, Tint.Lime, Glyph.Network, "Live download, upload & session total", cols = 2))
        add(meter("network-graph", Widget.Network, Tint.Lime, Glyph.Network, "Network activity with live chart", cols = 2, rows = 2))
        add(meter("uptime", Widget.Uptime, Tint.Violet, Glyph.Clock, "PC uptime & boot time"))
        add(
            TilePreset(
                id = "clock",
                name = "Clock",
                detail = "Local time, date & timezone",
                category = "System monitors",
                tile = Tile(label = "Clock", icon = TileIcon(Glyph.Clock), tint = Tint.Amber, kind = TileKind.Clock),
            ),
        )

        add(
            TilePreset(
                id = "now-playing",
                name = "Now playing",
                detail = "Active track, artist, art & playback",
                category = "Audio & media",
                tile = Tile(label = "Now playing", icon = TileIcon(Glyph.Music), tint = Tint.Amber, kind = TileKind.NowPlaying, cols = 2),
            ),
        )
        add(
            TilePreset(
                id = "volume-fader",
                name = "Volume fader",
                detail = "Vertical master volume slider",
                category = "Audio & media",
                tile = Tile(label = "Volume", icon = TileIcon(Glyph.Audio), tint = Tint.Aqua, cols = 1, rows = 2, kind = TileKind.Fader, action = Action.Volume(VolumeOperation.Set), vertical = true),
            ),
        )
        add(
            TilePreset(
                id = "volume-knob",
                name = "Volume knob",
                detail = "Rotary master volume dial",
                category = "Audio & media",
                tile = Tile(label = "Volume", icon = TileIcon(Glyph.Audio), tint = Tint.Aqua, kind = TileKind.Knob, action = Action.Volume(VolumeOperation.Set)),
            ),
        )
        add(
            TilePreset(
                id = "mute",
                name = "Mute",
                detail = "Toggle master audio mute",
                category = "Audio & media",
                tile = Tile(label = "Mute", icon = TileIcon(Glyph.Mute), tint = Tint.Magenta, kind = TileKind.Toggle, action = Action.Volume(VolumeOperation.Mute)),
            ),
        )
        add(
            TilePreset(
                id = "mic-mute",
                name = "Mic mute",
                detail = "Toggle microphone mute",
                category = "Audio & media",
                tile = Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute()),
            ),
        )
        add(
            TilePreset(
                id = "play-pause",
                name = "Play / Pause",
                detail = "Toggle media playback",
                category = "Audio & media",
                tile = Tile(label = "Play / Pause", icon = TileIcon(Glyph.Play), tint = Tint.Violet, action = Action.Media(MediaOperation.PlayPause)),
            ),
        )
        add(
            TilePreset(
                id = "previous",
                name = "Previous",
                detail = "Skip to previous track",
                category = "Audio & media",
                tile = Tile(label = "Previous", icon = TileIcon(Glyph.Previous), tint = Tint.Violet, action = Action.Media(MediaOperation.Previous)),
            ),
        )
        add(
            TilePreset(
                id = "next",
                name = "Next",
                detail = "Skip to next track",
                category = "Audio & media",
                tile = Tile(label = "Next", icon = TileIcon(Glyph.Next), tint = Tint.Violet, action = Action.Media(MediaOperation.Next)),
            ),
        )
        add(
            TilePreset(
                id = "stop",
                name = "Stop",
                detail = "Stop media playback",
                category = "Audio & media",
                tile = Tile(label = "Stop", icon = TileIcon(Glyph.Music), tint = Tint.Amber, action = Action.Media(MediaOperation.Stop)),
            ),
        )
        add(
            TilePreset(
                id = "seek-back",
                name = "Rewind",
                detail = "Seek media backward",
                category = "Audio & media",
                tile = Tile(label = "Rewind", icon = TileIcon(Glyph.Previous), tint = Tint.Violet, action = Action.Media(MediaOperation.SeekBackward)),
            ),
        )
        add(
            TilePreset(
                id = "seek-forward",
                name = "Fast forward",
                detail = "Seek media forward",
                category = "Audio & media",
                tile = Tile(label = "Forward", icon = TileIcon(Glyph.Next), tint = Tint.Violet, action = Action.Media(MediaOperation.SeekForward)),
            ),
        )
        add(
            TilePreset(
                id = "vol-up",
                name = "Volume +",
                detail = "Step master volume up",
                category = "Audio & media",
                tile = Tile(label = "Volume +", icon = TileIcon(Glyph.Audio), tint = Tint.Aqua, action = Action.Volume(VolumeOperation.Up)),
            ),
        )
        add(
            TilePreset(
                id = "vol-down",
                name = "Volume −",
                detail = "Step master volume down",
                category = "Audio & media",
                tile = Tile(label = "Volume −", icon = TileIcon(Glyph.Audio), tint = Tint.Aqua, action = Action.Volume(VolumeOperation.Down)),
            ),
        )

        add(
            TilePreset(
                id = "copy",
                name = "Copy",
                detail = "Ctrl + C",
                category = "Shortcuts & apps",
                tile = Tile(label = "Copy", icon = TileIcon(Glyph.Keyboard), tint = Tint.Aqua, action = Action.Hotkey(listOf(0x11, 0x43))),
            ),
        )
        add(
            TilePreset(
                id = "paste",
                name = "Paste",
                detail = "Ctrl + V",
                category = "Shortcuts & apps",
                tile = Tile(label = "Paste", icon = TileIcon(Glyph.Keyboard), tint = Tint.Aqua, action = Action.Hotkey(listOf(0x11, 0x56))),
            ),
        )
        add(
            TilePreset(
                id = "undo",
                name = "Undo",
                detail = "Ctrl + Z",
                category = "Shortcuts & apps",
                tile = Tile(label = "Undo", icon = TileIcon(Glyph.Back), tint = Tint.Amber, action = Action.Hotkey(listOf(0x11, 0x5A))),
            ),
        )
        add(
            TilePreset(
                id = "screenshot",
                name = "Screenshot",
                detail = "Win + Shift + S snipping tool",
                category = "Shortcuts & apps",
                tile = Tile(label = "Screenshot", icon = TileIcon(Glyph.Monitor), tint = Tint.Magenta, action = Action.Hotkey(listOf(0x5B, 0x10, 0x53))),
            ),
        )
        add(
            TilePreset(
                id = "task-manager",
                name = "Task Manager",
                detail = "Ctrl + Shift + Esc",
                category = "Shortcuts & apps",
                tile = Tile(label = "Tasks", icon = TileIcon(Glyph.Terminal), tint = Tint.Red, action = Action.Hotkey(listOf(0x11, 0x10, 0x1B))),
            ),
        )
        add(
            TilePreset(
                id = "terminal",
                name = "Terminal",
                detail = "Launch Windows Terminal",
                category = "Shortcuts & apps",
                tile = Tile(label = "Terminal", icon = TileIcon(Glyph.Terminal), tint = Tint.Violet, action = Action.Launch("wt.exe")),
            ),
        )
        add(
            TilePreset(
                id = "cut",
                name = "Cut",
                detail = "Ctrl + X",
                category = "Shortcuts & apps",
                tile = Tile(label = "Cut", icon = TileIcon(Glyph.Keyboard), tint = Tint.Aqua, action = Action.Hotkey(listOf(0x11, 0x58))),
            ),
        )
        add(
            TilePreset(
                id = "save",
                name = "Save",
                detail = "Ctrl + S",
                category = "Shortcuts & apps",
                tile = Tile(label = "Save", icon = TileIcon(Glyph.Keyboard), tint = Tint.Lime, action = Action.Hotkey(listOf(0x11, 0x53))),
            ),
        )
        add(
            TilePreset(
                id = "find",
                name = "Find",
                detail = "Ctrl + F",
                category = "Shortcuts & apps",
                tile = Tile(label = "Find", icon = TileIcon(Glyph.Keyboard), tint = Tint.Amber, action = Action.Hotkey(listOf(0x11, 0x46))),
            ),
        )
        add(
            TilePreset(
                id = "select-all",
                name = "Select all",
                detail = "Ctrl + A",
                category = "Shortcuts & apps",
                tile = Tile(label = "Select all", icon = TileIcon(Glyph.Keyboard), tint = Tint.Aqua, action = Action.Hotkey(listOf(0x11, 0x41))),
            ),
        )
        add(
            TilePreset(
                id = "new-tab",
                name = "New tab",
                detail = "Ctrl + T",
                category = "Shortcuts & apps",
                tile = Tile(label = "New tab", icon = TileIcon(Glyph.Plus), tint = Tint.Aqua, action = Action.Hotkey(listOf(0x11, 0x54))),
            ),
        )
        add(
            TilePreset(
                id = "close-tab",
                name = "Close tab",
                detail = "Ctrl + W",
                category = "Shortcuts & apps",
                tile = Tile(label = "Close tab", icon = TileIcon(Glyph.Window), tint = Tint.Red, action = Action.Hotkey(listOf(0x11, 0x57))),
            ),
        )
        add(
            TilePreset(
                id = "reopen-tab",
                name = "Reopen tab",
                detail = "Ctrl + Shift + T",
                category = "Shortcuts & apps",
                tile = Tile(label = "Reopen tab", icon = TileIcon(Glyph.Back), tint = Tint.Violet, action = Action.Hotkey(listOf(0x11, 0x10, 0x54))),
            ),
        )
        add(
            TilePreset(
                id = "alt-tab",
                name = "Switch app",
                detail = "Alt + Tab",
                category = "Shortcuts & apps",
                tile = Tile(label = "Switch app", icon = TileIcon(Glyph.Window), tint = Tint.Violet, action = Action.Hotkey(listOf(0x12, 0x09))),
            ),
        )
        add(
            TilePreset(
                id = "emoji-picker",
                name = "Emoji picker",
                detail = "Win + .",
                category = "Shortcuts & apps",
                tile = Tile(label = "Emoji", icon = TileIcon(Glyph.Emoji, emoji = "😊"), tint = Tint.Amber, action = Action.Hotkey(listOf(0x5B, 0xBE))),
            ),
        )
        add(
            TilePreset(
                id = "explorer",
                name = "Files",
                detail = "Open File Explorer (Win + E)",
                category = "Shortcuts & apps",
                tile = Tile(label = "Files", icon = TileIcon(Glyph.Folder), tint = Tint.Amber, action = Action.Hotkey(listOf(0x5B, 0x45))),
            ),
        )
        add(
            TilePreset(
                id = "calculator",
                name = "Calculator",
                detail = "Launch Windows Calculator",
                category = "Shortcuts & apps",
                tile = Tile(label = "Calc", icon = TileIcon(Glyph.Launch), tint = Tint.Lime, action = Action.Launch("calc.exe")),
            ),
        )
        add(
            TilePreset(
                id = "notepad",
                name = "Notepad",
                detail = "Launch Notepad",
                category = "Shortcuts & apps",
                tile = Tile(label = "Notepad", icon = TileIcon(Glyph.Text), tint = Tint.Aqua, action = Action.Launch("notepad.exe")),
            ),
        )

        add(
            TilePreset(
                id = "win-minimize",
                name = "Minimize",
                detail = "Minimize active window",
                category = "Window, power & layout",
                tile = Tile(label = "Minimize", icon = TileIcon(Glyph.Window), tint = Tint.Aqua, action = Action.Window(WindowOperation.Minimize)),
            ),
        )
        add(
            TilePreset(
                id = "win-maximize",
                name = "Maximize",
                detail = "Maximize active window",
                category = "Window, power & layout",
                tile = Tile(label = "Maximize", icon = TileIcon(Glyph.Window), tint = Tint.Aqua, action = Action.Window(WindowOperation.Maximize)),
            ),
        )
        add(
            TilePreset(
                id = "win-close",
                name = "Close window",
                detail = "Close active window",
                category = "Window, power & layout",
                tile = Tile(label = "Close", icon = TileIcon(Glyph.Window), tint = Tint.Red, action = Action.Window(WindowOperation.Close)),
            ),
        )
        add(
            TilePreset(
                id = "win-snap-left",
                name = "Snap left",
                detail = "Snap active window left",
                category = "Window, power & layout",
                tile = Tile(label = "Snap left", icon = TileIcon(Glyph.Window), tint = Tint.Aqua, action = Action.Window(WindowOperation.SnapLeft)),
            ),
        )
        add(
            TilePreset(
                id = "win-snap-right",
                name = "Snap right",
                detail = "Snap active window right",
                category = "Window, power & layout",
                tile = Tile(label = "Snap right", icon = TileIcon(Glyph.Window), tint = Tint.Aqua, action = Action.Window(WindowOperation.SnapRight)),
            ),
        )
        add(
            TilePreset(
                id = "win-restore",
                name = "Restore",
                detail = "Restore window size",
                category = "Window, power & layout",
                tile = Tile(label = "Restore", icon = TileIcon(Glyph.Window), tint = Tint.Violet, action = Action.Window(WindowOperation.Restore)),
            ),
        )
        add(
            TilePreset(
                id = "win-top",
                name = "Pin on top",
                detail = "Keep active window on top",
                category = "Window, power & layout",
                tile = Tile(label = "Pin top", icon = TileIcon(Glyph.Bolt), tint = Tint.Magenta, action = Action.Window(WindowOperation.AlwaysOnTop)),
            ),
        )
        add(
            TilePreset(
                id = "desktop-prev",
                name = "Prev desktop",
                detail = "Switch to previous virtual desktop",
                category = "Window, power & layout",
                tile = Tile(label = "Prev desk", icon = TileIcon(Glyph.Previous), tint = Tint.Violet, action = Action.Desktop(DesktopOperation.Previous)),
            ),
        )
        add(
            TilePreset(
                id = "desktop-next",
                name = "Next desktop",
                detail = "Switch to next virtual desktop",
                category = "Window, power & layout",
                tile = Tile(label = "Next desk", icon = TileIcon(Glyph.Next), tint = Tint.Violet, action = Action.Desktop(DesktopOperation.Next)),
            ),
        )
        add(
            TilePreset(
                id = "desktop-new",
                name = "New desktop",
                detail = "Create virtual desktop",
                category = "Window, power & layout",
                tile = Tile(label = "New desk", icon = TileIcon(Glyph.Plus), tint = Tint.Aqua, action = Action.Desktop(DesktopOperation.New)),
            ),
        )
        add(
            TilePreset(
                id = "lock-pc",
                name = "Lock PC",
                detail = "Lock Windows workstation",
                category = "Window, power & layout",
                tile = Tile(label = "Lock PC", icon = TileIcon(Glyph.Lock), tint = Tint.Red, action = Action.Power(PowerOperation.Lock)),
            ),
        )
        add(
            TilePreset(
                id = "sleep-pc",
                name = "Sleep PC",
                detail = "Put PC to sleep",
                category = "Window, power & layout",
                tile = Tile(label = "Sleep", icon = TileIcon(Glyph.Power), tint = Tint.Amber, action = Action.Power(PowerOperation.Sleep)),
            ),
        )
        add(
            TilePreset(
                id = "monitor-off",
                name = "Display off",
                detail = "Turn PC monitor off",
                category = "Window, power & layout",
                tile = Tile(label = "Screen off", icon = TileIcon(Glyph.Monitor), tint = Tint.Amber, action = Action.Power(PowerOperation.MonitorOff)),
            ),
        )
        add(
            TilePreset(
                id = "restart-pc",
                name = "Restart PC",
                detail = "Reboot Windows workstation",
                category = "Window, power & layout",
                tile = Tile(label = "Restart", icon = TileIcon(Glyph.Power), tint = Tint.Red, action = Action.Power(PowerOperation.Restart)),
            ),
        )
        add(
            TilePreset(
                id = "sign-out-pc",
                name = "Sign out",
                detail = "Sign out of Windows session",
                category = "Window, power & layout",
                tile = Tile(label = "Sign out", icon = TileIcon(Glyph.Lock), tint = Tint.Red, action = Action.Power(PowerOperation.SignOut)),
            ),
        )
        if (depth < 8) {
            add(
                TilePreset(
                    id = "folder",
                    name = "Folder",
                    detail = "Nested folder of tile pages",
                    category = "Window, power & layout",
                    tile = Tile(label = "Folder", icon = TileIcon(Glyph.Folder), tint = Tint.Violet, kind = TileKind.Folder, children = listOf(Page())),
                ),
            )
        }
        if (defaultDestination != null) {
            add(
                TilePreset(
                    id = "page-link",
                    name = "Page link",
                    detail = "Jump to another deck page",
                    category = "Window, power & layout",
                    tile = Tile(label = "Page", icon = TileIcon(Glyph.Page), tint = Tint.Aqua, kind = TileKind.Page, destination = defaultDestination),
                    needsConfig = true,
                ),
            )
        }
    }
}

fun Page.fresh(): Page = copy(id = newId(), tiles = tiles.map { it.copy(id = newId(), children = it.children.map(Page::fresh)) })

fun copyDeckPages(pages: List<Page>): List<Page> {
    val ids = pageIds(pages).associateWith { newId() }
    fun copy(level: List<Page>): List<Page> = level.map { page ->
        page.copy(id = ids.getValue(page.id), tiles = page.tiles.map { tile ->
            tile.copy(
                id = newId(),
                children = copy(tile.children),
                destination = ids[tile.destination] ?: tile.destination,
            )
        })
    }
    return copy(pages)
}

fun mergeImportedProfiles(existing: List<Profile>, imported: List<Profile>): Pair<List<Profile>, Int> {
    val slots = (32 - existing.size).coerceAtLeast(0)
    if (slots == 0) return existing to 0
    val added = imported.take(slots).map { profile ->
        profile.copy(
            id = newId(),
            pages = copyDeckPages(profile.pages),
        )
    }
    return (existing + added) to added.size
}

fun duplicatePageInList(pages: List<Page>, pageId: String): Pair<List<Page>, Page?> {
    if (pages.size >= 32) return pages to null
    val index = pages.indexOfFirst { it.id == pageId }
    if (index < 0) return pages to null
    val source = pages[index]
    val taken = pages.map { it.name.trim().lowercase() }.toSet()
    var copyName = "${source.name} copy".take(32)
    var n = 2
    while (copyName.trim().lowercase() in taken) {
        copyName = "${source.name.take(24)} $n"
        n++
    }
    val duplicated = source.fresh().copy(name = copyName)
    val next = pages.toMutableList().apply { add(index + 1, duplicated) }
    return next to duplicated
}

fun movePageInList(pages: List<Page>, pageId: String, delta: Int): List<Page> {
    val index = pages.indexOfFirst { it.id == pageId }
    val target = index + delta
    if (index < 0 || target !in pages.indices || index == target) return pages
    return pages.toMutableList().apply { add(target, removeAt(index)) }
}

fun copyOrMoveTileInPages(
    pages: List<Page>,
    fromPageId: String,
    toPageId: String,
    tile: Tile,
    removeOriginal: Boolean,
): List<Page> {
    if (fromPageId == toPageId) return pages
    val dest = pages.firstOrNull { it.id == toPageId } ?: return pages
    if (dest.tiles.size >= 96) return pages
    val added = if (removeOriginal) tile else tile.duplicate()
    return pages.map { page ->
        when (page.id) {
            fromPageId -> if (removeOriginal) page.copy(tiles = page.tiles.filterNot { it.id == tile.id }) else page
            toPageId -> page.copy(tiles = page.tiles + added)
            else -> page
        }
    }
}

fun starterPages(): List<Page> = starterDeck().first().pages

object DeckPresets {
    fun all(): List<DeckPreset> = listOf(
        DeckPreset("starter", "Starter", "Volume, transport and system meters", starterPages()),
        DeckPreset("media", "Media remote", "Transport, volume fader and now playing", media()),
        DeckPreset("system", "System monitor", "CPU, RAM, disk, network, uptime and clock", system()),
        DeckPreset("developer", "Developer", "Terminal, editor shortcuts and meters", developer()),
        DeckPreset("creator", "Creator", "Audio mixer, mic mute, screenshot and media", creator()),
        DeckPreset("focus", "Focus", "Clock, now playing, mute and lock", focus()),
    )

    private fun button(label: String, glyph: Glyph, tint: Tint, action: Action) =
        Tile(label = label, icon = TileIcon(glyph), tint = tint, action = action)
    private fun meter(widget: Widget, tint: Tint, cols: Int = 1, rows: Int = 1) = Tile(
        label = widget.label,
        icon = TileIcon(
            when (widget) {
                Widget.Network -> Glyph.Network
                Widget.Disk -> Glyph.Monitor
                Widget.Uptime -> Glyph.Clock
                else -> Glyph.Chip
            },
        ),
        kind = TileKind.Meter,
        widget = widget,
        tint = tint,
        cols = cols,
        rows = rows,
    )

    private fun media() = listOf(Page(name = "Media", tiles = listOf(
        Tile(label = "Now playing", icon = TileIcon(Glyph.Music), tint = Tint.Amber, kind = TileKind.NowPlaying, cols = 2),
        button("Previous", Glyph.Previous, Tint.Violet, Action.Media(MediaOperation.Previous)),
        button("Play / Pause", Glyph.Play, Tint.Violet, Action.Media(MediaOperation.PlayPause)),
        button("Next", Glyph.Next, Tint.Violet, Action.Media(MediaOperation.Next)),
        Tile(
            label = "Volume",
            icon = TileIcon(Glyph.Audio),
            cols = 1,
            rows = 2,
            kind = TileKind.Fader,
            action = Action.Volume(VolumeOperation.Set),
            vertical = true,
        ),
        Tile(label = "Mute", icon = TileIcon(Glyph.Mute), tint = Tint.Magenta, kind = TileKind.Toggle, action = Action.Volume(VolumeOperation.Mute)),
        Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute()),
    )))

    private fun system() = listOf(Page(name = "System", tiles = listOf(
        meter(Widget.CPU, Tint.Aqua, cols = 2, rows = 2),
        meter(Widget.RAM, Tint.Violet, cols = 2, rows = 2),
        meter(Widget.Disk, Tint.Lime, cols = 2),
        meter(Widget.Network, Tint.Lime, cols = 2),
        meter(Widget.GPU, Tint.Magenta),
        meter(Widget.Uptime, Tint.Violet),
        Tile(label = "Clock", icon = TileIcon(Glyph.Clock), tint = Tint.Amber, kind = TileKind.Clock),
    )))

    private fun focus() = listOf(Page(name = "Focus", tiles = listOf(
        Tile(label = "Clock", icon = TileIcon(Glyph.Clock), tint = Tint.Amber, kind = TileKind.Clock, cols = 2),
        Tile(label = "Now playing", icon = TileIcon(Glyph.Music), tint = Tint.Amber, kind = TileKind.NowPlaying, cols = 2),
        button("Play / Pause", Glyph.Play, Tint.Violet, Action.Media(MediaOperation.PlayPause)),
        Tile(label = "Mute", icon = TileIcon(Glyph.Mute), tint = Tint.Magenta, kind = TileKind.Toggle, action = Action.Volume(VolumeOperation.Mute)),
        button("Lock PC", Glyph.Lock, Tint.Red, Action.Power(PowerOperation.Lock)),
        Tile(
            label = "Volume",
            icon = TileIcon(Glyph.Audio),
            rows = 2,
            kind = TileKind.Fader,
            action = Action.Volume(VolumeOperation.Set),
            vertical = true,
        ),
    )))

    private fun developer() = listOf(
        Page(name = "Dev", tiles = listOf(
            button("Terminal", Glyph.Terminal, Tint.Violet, Action.Launch("wt.exe")),
            button("Save", Glyph.Keyboard, Tint.Lime, Action.Hotkey(listOf(0x11, 0x53))),
            button("Find", Glyph.Keyboard, Tint.Amber, Action.Hotkey(listOf(0x11, 0x46))),
            button("Undo", Glyph.Back, Tint.Amber, Action.Hotkey(listOf(0x11, 0x5A))),
            button("Copy", Glyph.Keyboard, Tint.Aqua, Action.Hotkey(listOf(0x11, 0x43))),
            button("Paste", Glyph.Keyboard, Tint.Aqua, Action.Hotkey(listOf(0x11, 0x56))),
            button("Switch app", Glyph.Window, Tint.Violet, Action.Hotkey(listOf(0x12, 0x09))),
            button("Screenshot", Glyph.Monitor, Tint.Magenta, Action.Hotkey(listOf(0x5B, 0x10, 0x53))),
            meter(Widget.CPU, Tint.Aqua, cols = 2),
            meter(Widget.RAM, Tint.Violet, cols = 2),
        )),
    )

    private fun creator() = listOf(
        Page(name = "Creator", tiles = listOf(
            Tile(label = "Volume", icon = TileIcon(Glyph.Audio), cols = 1, rows = 2, kind = TileKind.Fader, action = Action.Volume(VolumeOperation.Set), vertical = true),
            Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute()),
            Tile(label = "Mute", icon = TileIcon(Glyph.Mute), tint = Tint.Magenta, kind = TileKind.Toggle, action = Action.Volume(VolumeOperation.Mute)),
            button("Screenshot", Glyph.Monitor, Tint.Magenta, Action.Hotkey(listOf(0x5B, 0x10, 0x53))),
            Tile(label = "Now playing", icon = TileIcon(Glyph.Music), tint = Tint.Amber, kind = TileKind.NowPlaying, cols = 2),
            button("Play / Pause", Glyph.Play, Tint.Violet, Action.Media(MediaOperation.PlayPause)),
            button("Next", Glyph.Next, Tint.Violet, Action.Media(MediaOperation.Next)),
            button("Display off", Glyph.Monitor, Tint.Amber, Action.Power(PowerOperation.MonitorOff)),
        )),
    )
}

private fun starterDeck(): List<Profile> {
    fun button(label: String, glyph: Glyph, tint: Tint, action: Action) =
        Tile(label = label, icon = TileIcon(glyph), tint = tint, action = action)
    fun meter(widget: Widget, tint: Tint, cols: Int = 1) = Tile(
        label = widget.label,
        icon = TileIcon(
            when (widget) {
                Widget.Network -> Glyph.Network
                Widget.Disk -> Glyph.Monitor
                Widget.Uptime -> Glyph.Clock
                else -> Glyph.Chip
            },
        ),
        kind = TileKind.Meter,
        widget = widget,
        tint = tint,
        cols = cols,
    )
    return listOf(Profile(pages = listOf(
        Page(name = "Controls", tiles = listOf(
            Tile(label = "Volume", icon = TileIcon(Glyph.Audio), cols = 1, rows = 2, kind = TileKind.Fader, action = Action.Volume(VolumeOperation.Set), vertical = true),
            button("Play / Pause", Glyph.Play, Tint.Violet, Action.Media(MediaOperation.PlayPause)),
            button("Next", Glyph.Next, Tint.Violet, Action.Media(MediaOperation.Next)),
            Tile(label = "Mute", icon = TileIcon(Glyph.Mute), tint = Tint.Magenta, kind = TileKind.Toggle, action = Action.Volume(VolumeOperation.Mute)),
            Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute()),
            button("Volume +", Glyph.Audio, Tint.Aqua, Action.Volume(VolumeOperation.Up)),
            Tile(label = "Now playing", icon = TileIcon(Glyph.Music), tint = Tint.Amber, kind = TileKind.NowPlaying, cols = 2),
            button("Previous", Glyph.Previous, Tint.Violet, Action.Media(MediaOperation.Previous)),
            button("Stop", Glyph.Music, Tint.Amber, Action.Media(MediaOperation.Stop)),
            button("Volume −", Glyph.Audio, Tint.Aqua, Action.Volume(VolumeOperation.Down)),
        )),
        Page(name = "System", tiles = listOf(
            meter(Widget.CPU, Tint.Aqua), meter(Widget.RAM, Tint.Violet), meter(Widget.GPU, Tint.Magenta),
            meter(Widget.Network, Tint.Lime), Tile(label = "Clock", icon = TileIcon(Glyph.Clock), tint = Tint.Amber, kind = TileKind.Clock),
            meter(Widget.Disk, Tint.Lime, cols = 2), meter(Widget.Uptime, Tint.Violet),
            button("Previous", Glyph.Previous, Tint.Violet, Action.Media(MediaOperation.Previous)),
        )),
    )))
}
