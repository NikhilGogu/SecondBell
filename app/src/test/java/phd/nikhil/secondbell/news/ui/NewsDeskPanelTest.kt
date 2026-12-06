package phd.nikhil.secondbell.news.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.news.client.LiveFailure

class NewsDeskPanelTest {

    @Test
    fun `every failure says Live is unavailable and promises no time to try again`() {
        for (failure in LiveFailure.entries) {
            val text = failure.explanation()
            assertTrue(text, text.startsWith("Live is unavailable"))
            assertFalse(text, text.contains("minute") || text.contains("again") || text.contains("switched off"))
        }
    }

    @Test
    fun `a status with more than one cause names no reason`() {
        assertEquals("Live is unavailable.", LiveFailure.UNAVAILABLE.explanation())
    }
}
