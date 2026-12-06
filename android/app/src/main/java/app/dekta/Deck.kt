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
        add(meter("ram", Widget.RAM, Tint.Violet, Glyph.Chip, "Memory used, free & total capacity", cols = 2))
        add(meter("gpu", Widget.GPU, Tint.Magenta, Glyph.Chip, "GPU utilization & active engine"))
        add(meter("disk", Widget.Disk, Tint.Lime, Glyph.Monitor, "Drive name, used & total storage", cols = 2))
        add(meter("network", Widget.Network, Tint.Lime, Glyph.Network, "Live download, upload & session total", cols = 2))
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
                tile = Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute),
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

fun starterPages(): List<Page> = starterDeck().first().pages

object DeckPresets {
    fun all(): List<DeckPreset> = listOf(
        DeckPreset("starter", "Starter", "Volume, transport and system meters", starterPages()),
        DeckPreset("media", "Media remote", "Transport, volume fader and now playing", media()),
        DeckPreset("system", "System monitor", "CPU, RAM, disk, network, uptime and clock", system()),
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
        Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute),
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
            Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute),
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
