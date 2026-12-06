package app.dekta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckTest {

    private fun button() = Tile(label = "Play", action = Action.Media(MediaOperation.PlayPause))

    private fun deck(vararg tiles: Tile) = DeckFile(
        profiles = listOf(Profile(name = "Deck", pages = listOf(Page(name = "Main", tiles = tiles.toList())))),
    )

    @Test
    fun acceptsMinimalDeck() {
        val file = deck(button())
        assertEquals(file, file.validated())
    }

    @Test
    fun rejectsDuplicateTileIds() {
        val tile = button()
        assertThrows(IllegalArgumentException::class.java) { deck(tile, tile).validated() }
    }

    @Test
    fun rejectsTooManyProfiles() {
        assertThrows(IllegalArgumentException::class.java) {
            DeckFile(profiles = List(33) { Profile() }).validated()
        }
    }

    @Test
    fun rejectsFoldersNestedTooDeep() {
        fun nested(level: Int): Tile = Tile(
            label = "F$level",
            kind = TileKind.Folder,
            children = listOf(
                Page(name = "F$level", tiles = if (level == 0) emptyList() else listOf(nested(level - 1))),
            ),
        )
        deck(nested(7)).validated()
        assertThrows(IllegalArgumentException::class.java) { deck(nested(8)).validated() }
    }

    @Test
    fun rejectsInvalidTileActions() {
        assertThrows(IllegalArgumentException::class.java) {
            deck(Tile(label = "No action", kind = TileKind.Button)).validated()
        }
        assertThrows(IllegalArgumentException::class.java) {
            deck(Tile(label = "Fader", kind = TileKind.Fader, action = Action.Volume(VolumeOperation.Up))).validated()
        }
    }

    @Test
    fun rejectsPageTilesWithMissingDestination() {
        assertThrows(IllegalArgumentException::class.java) {
            deck(Tile(label = "Go", kind = TileKind.Page, destination = "missing")).validated()
        }
    }

    @Test
    fun pageLookupHelpersMatchNestedLayout() {
        val target = Page(name = "Target")
        val folder = Tile(label = "Tools", kind = TileKind.Folder, children = listOf(target))
        val main = Page(name = "Main", tiles = listOf(folder))
        val pages = listOf(main)
        assertEquals(setOf(main.id, target.id), pageIds(pages))
        assertEquals(PagePath(target.id, "Tools / Target", listOf(folder.id)), pagePath(pages, target.id))
        assertEquals(emptyList<String>(), pagePath(pages, main.id)?.ancestors)
        assertNull(pagePath(pages, "missing"))
    }

    @Test
    fun removeBrokenLinksDropsDanglingTargets() {
        val main = Page(
            name = "Main",
            tiles = listOf(
                Tile(label = "Go", kind = TileKind.Page, destination = "missing"),
                button(),
            ),
        )
        val cleaned = removeBrokenLinks(listOf(main))
        assertEquals(listOf(button().label), cleaned.single().tiles.map { it.label })
    }

    @Test
    fun prunedTogglesDropsStateForMissingTiles() {
        val tile = button()
        val stale = LocalDeck(
            profiles = listOf(Profile(pages = listOf(Page(name = "Main", tiles = listOf(tile))))),
            toggles = mapOf(tile.id to true, "deleted-tile" to false),
        )
        assertEquals(mapOf(tile.id to true), stale.prunedToggles().toggles)

        val clean = stale.copy(toggles = mapOf(tile.id to true))
        assertEquals(clean, clean.prunedToggles())
    }

    @Test
    fun prunedTogglesCoversTilesInsideFolders() {
        val inner = button()
        val folder = Tile(label = "Folder", kind = TileKind.Folder, children = listOf(Page(name = "Nested", tiles = listOf(inner))))
        val local = LocalDeck(
            profiles = listOf(Profile(pages = listOf(Page(name = "Main", tiles = listOf(folder))))),
            toggles = mapOf(inner.id to true, folder.id to false, "missing" to true),
        )
        assertTrue(local.prunedToggles().toggles.keys.containsAll(listOf(inner.id, folder.id)))
        assertEquals(2, local.prunedToggles().toggles.size)
    }
}
