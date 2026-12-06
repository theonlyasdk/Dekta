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

    @Test
    fun prunedTogglesMigratesLegacyPairingIntoHosts() {
        val pair = Pairing(
            v = WIRE_VERSION,
            type = "pairing",
            hostId = "8a".repeat(16),
            addresses = listOf("192.168.1.50"),
            port = 9001,
            fingerprint = "2c".repeat(32),
            deviceId = "3b".repeat(16),
            token = "64".repeat(32),
        )
        val migrated = LocalDeck(pairing = pair).prunedToggles()
        assertEquals(1, migrated.hosts.size)
        assertEquals(pair.hostId, migrated.hosts.first().pairing.hostId)
        assertEquals("192.168.1.50", migrated.hosts.first().displayName())
    }

    @Test
    fun tilePresetsAreAllValidWithUniqueDuplicates() {
        val presets = TilePresets.all(depth = 0, defaultDestination = "page-2")
        assertTrue(presets.isNotEmpty())
        presets.forEach { preset ->
            assertTrue("Preset ${preset.id} invalid", preset.tile.valid())
            val dup = preset.tile.duplicate()
            assertTrue(dup.id != preset.tile.id)
            assertTrue(dup.valid())
        }
    }

    @Test
    fun resolveDiskIdentifiesSingleMultiAndSelectedDrives() {
        val cDrive = Event.DiskInfo("C:", "Windows", 100L * 1_073_741_824L, 500L * 1_073_741_824L, "SSD", "NTFS")
        val dDrive = Event.DiskInfo("D:", "Games", 400L * 1_073_741_824L, 1_000L * 1_073_741_824L, "HDD", "NTFS")
        val diskTile = Tile(label = "Disk", kind = TileKind.Meter, widget = Widget.Disk)

        val single = resolveDisk(diskTile, Event.Stats(disks = listOf(cDrive)))
        assertEquals("C:", single.shortLabel)
        assertEquals("C: Windows", single.fullLabel)
        assertEquals(500L * 1_073_741_824L, single.totalBytes)
        assertEquals(400L * 1_073_741_824L, single.usedBytes)

        val multi = resolveDisk(diskTile, Event.Stats(disks = listOf(cDrive, dDrive)))
        assertEquals("C:+D:", multi.shortLabel)
        assertEquals("All (C:, D:)", multi.fullLabel)
        assertEquals(1_500L * 1_073_741_824L, multi.totalBytes)

        val specific = resolveDisk(diskTile.copy(disk = "D:"), Event.Stats(disks = listOf(cDrive, dDrive)))
        assertEquals("D:", specific.shortLabel)
        assertEquals("D: Games", specific.fullLabel)
        assertEquals(1_000L * 1_073_741_824L, specific.totalBytes)
        assertEquals(600L * 1_073_741_824L, specific.usedBytes)
    }

    @Test
    fun storagePairFormatsGigabytesAndTerabytes() {
        val gib = 1_073_741_824L
        val tib = 1_099_511_627_776L
        assertEquals("200 / 500 GB", storagePairText(200L * gib, 500L * gib))
        assertEquals("512 GB / 2.0 TB", storagePairText(512L * gib, 2L * tib))
        assertEquals("1.5 / 2.0 TB", storagePairText(3L * tib / 2, 2L * tib))
    }
}
