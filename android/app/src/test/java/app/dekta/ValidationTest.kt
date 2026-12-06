package app.dekta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ValidationTest {
    private fun page(id: String, name: String) = Page(id = id, name = name)

    @Test
    fun blankTileTitleIsRejected() {
        assertEquals("Title can't be blank", tileLabelError("   "))
        assertNull(tileLabelError("Volume"))
    }

    @Test
    fun blankPageNameIsRejected() {
        assertEquals("Name can't be blank", pageNameError("  ", listOf(page("a", "Controls"))))
    }

    @Test
    fun duplicatePageNameIsRejectedIgnoringCaseAndPadding() {
        val pages = listOf(page("a", "Controls"), page("b", "System"))
        assertEquals("Name already used", pageNameError(" system ", pages, "a"))
    }

    @Test
    fun renamingToOwnNameIsAllowed() {
        assertNull(pageNameError("controls", listOf(page("a", "Controls")), "a"))
    }

    @Test
    fun uniquePageNameIsAllowed() {
        assertNull(pageNameError("Media", listOf(page("a", "Controls")), "a"))
    }
}
