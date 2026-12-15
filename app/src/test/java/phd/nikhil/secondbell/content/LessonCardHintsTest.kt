package phd.nikhil.secondbell.content

import org.junit.Assert.assertEquals
import org.junit.Test

/** The lesson card always names the next step, in the room its rows already have. */
class LessonCardHintsTest {
    @Test
    fun `before a prediction the card asks for one`() {
        assertEquals("Pick a prediction first.", predictionHint(guess = null))
    }

    @Test
    fun `after any prediction the card points to the sell wave`() {
        PriceMove.entries.forEach { move -> assertEquals("Then start the sell wave.", predictionHint(move)) }
    }
}
