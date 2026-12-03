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
    CPU("CPU"), RAM("RAM"), GPU("GPU"), Network("Network"),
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
    val children: List<Page> = emptyList(),
    val destination: String? = null,
) {
    fun duplicate(): Tile = copy(id = newId(), children = children.map { page ->
        page.copy(id = newId(), tiles = page.tiles.map(Tile::duplicate))
    })

    fun valid(): Boolean = label.length <= 40 && cols in 1..4 && rows in 1..3 &&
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
            val destinations = pagePaths(it.pages).map { entry -> entry.id }.toSet()
            require(allTiles(it.pages).all { tile -> tile.kind != TileKind.Page || tile.destination in destinations })
        }
        return this
    }
}

@Serializable
data class Preferences(
    val haptics: Boolean = true,
    val sound: Boolean = false,
    val keepAwake: Boolean = true,
    val dimIdle: Boolean = false,
)

@Serializable
data class LocalDeck(
    val profiles: List<Profile> = starterDeck(),
    val manualProfile: String? = null,
    val preferences: Preferences = Preferences(),
    val pairing: Pairing? = null,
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

private fun allTiles(pages: List<Page>): Sequence<Tile> = pages.asSequence().flatMap { page ->
    page.tiles.asSequence().flatMap { sequenceOf(it) + allTiles(it.children) }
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
    val allowed = pagePaths(pages).map { it.id }.toSet()
    fun clean(level: List<Page>): List<Page> = level.map { page ->
        page.copy(tiles = page.tiles.filter { it.kind != TileKind.Page || it.destination in allowed }
            .map { it.copy(children = clean(it.children)) })
    }
    return clean(pages)
}

private fun starterDeck(): List<Profile> {
    fun button(label: String, glyph: Glyph, tint: Tint, action: Action) =
        Tile(label = label, icon = TileIcon(glyph), tint = tint, action = action)
    fun meter(widget: Widget, tint: Tint) =
        Tile(label = widget.label, icon = TileIcon(if (widget == Widget.Network) Glyph.Network else Glyph.Chip),
            kind = TileKind.Meter, widget = widget, tint = tint)
    return listOf(Profile(pages = listOf(
        Page(name = "Controls", tiles = listOf(
            Tile(label = "Volume", icon = TileIcon(Glyph.Audio), cols = 2, kind = TileKind.Fader, action = Action.Volume(VolumeOperation.Set)),
            button("Play / Pause", Glyph.Play, Tint.Violet, Action.Media(MediaOperation.PlayPause)),
            button("Next", Glyph.Next, Tint.Violet, Action.Media(MediaOperation.Next)),
            Tile(label = "Mute", icon = TileIcon(Glyph.Mute), tint = Tint.Magenta, kind = TileKind.Toggle, action = Action.Volume(VolumeOperation.Mute)),
            Tile(label = "Mic mute", icon = TileIcon(Glyph.Mic), tint = Tint.Red, kind = TileKind.Toggle, action = Action.MicMute),
            Tile(label = "Now playing", icon = TileIcon(Glyph.Music), tint = Tint.Amber, kind = TileKind.NowPlaying, cols = 2),
            button("Previous", Glyph.Previous, Tint.Violet, Action.Media(MediaOperation.Previous)),
            button("Stop", Glyph.Music, Tint.Amber, Action.Media(MediaOperation.Stop)),
            button("Volume −", Glyph.Audio, Tint.Aqua, Action.Volume(VolumeOperation.Down)),
            button("Volume +", Glyph.Audio, Tint.Aqua, Action.Volume(VolumeOperation.Up)),
        )),
        Page(name = "System", tiles = listOf(
            meter(Widget.CPU, Tint.Aqua), meter(Widget.RAM, Tint.Violet), meter(Widget.GPU, Tint.Magenta),
            meter(Widget.Network, Tint.Lime), Tile(label = "Clock", icon = TileIcon(Glyph.Clock), tint = Tint.Amber, kind = TileKind.Clock),
            button("Previous", Glyph.Previous, Tint.Violet, Action.Media(MediaOperation.Previous)),
        )),
    )))
}
