package app.dekta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeckViewModelTest {

    private fun sampleProfiles(label: String) = listOf(
        Profile(
            id = "profile-1",
            name = label,
            pages = listOf(Page(id = "page-1", name = "Main")),
        ),
    )

    @Test
    fun profileHistoryUndoRedoAndCapWork() {
        val history = ProfileHistory(capacity = 3)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        val s0 = sampleProfiles("Zero")
        val s1 = sampleProfiles("One")
        val s2 = sampleProfiles("Two")
        val s3 = sampleProfiles("Three")
        val s4 = sampleProfiles("Four")

        history.record(s0)
        history.record(s1)
        history.record(s2)
        history.record(s3) // s0 evicted because capacity = 3

        assertTrue(history.canUndo)
        assertEquals(s3, history.undo(s4))
        assertTrue(history.canRedo)
        assertEquals(s2, history.undo(s3))
        assertEquals(s1, history.undo(s2))
        assertNull(history.undo(s1))
        assertFalse(history.canUndo)

        assertEquals(s2, history.redo(s1))
        history.record(s2) // new edit clears redo stack
        assertFalse(history.canRedo)
    }

    @Test
    fun moveTileAcrossPagesReordersAndEnforcesLimit() {
        val t1 = Tile(id = "t1", label = "One", action = Action.Media(MediaOperation.PlayPause))
        val t2 = Tile(id = "t2", label = "Two", action = Action.Media(MediaOperation.Next))
        val t3 = Tile(id = "t3", label = "Three", action = Action.Media(MediaOperation.Previous))
        val from = Page(id = "from", name = "From", tiles = listOf(t1))
        val to = Page(id = "to", name = "To", tiles = listOf(t2, t3))

        val movedBefore = moveTileAcrossPages(listOf(from, to), "from", "to", "t1", targetTileId = "t3")
        assertTrue(movedBefore[0].tiles.isEmpty())
        assertEquals(listOf("t2", "t1", "t3"), movedBefore[1].tiles.map { it.id })

        val full = Page(
            id = "full",
            name = "Full",
            tiles = List(96) { Tile(label = "Tile $it", action = Action.Media(MediaOperation.PlayPause)) },
        )
        val unchanged = moveTileAcrossPages(listOf(from, full), "from", "full", "t1")
        assertEquals(1, unchanged[0].tiles.size)
        assertEquals(96, unchanged[1].tiles.size)
    }
}
