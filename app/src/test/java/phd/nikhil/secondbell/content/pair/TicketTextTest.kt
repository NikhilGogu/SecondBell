package phd.nikhil.secondbell.content.pair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.Lesson
import phd.nikhil.secondbell.content.LessonRuns

/**
 * Every line of every ticket must show whole. The 6.3.1 cold run of 15 Dec rendered "Sell 200" and "at 96.00"
 * about 53 dp wide at 16 sp (01-stage-books.png: a ticket is 204 px for 86 dp), and "at market" wrapped at 16 sp
 * inside 66 dp (10 dp padding then). Lines no longer wrap; they shrink from [TICKET_LINE_MAX_SP] towards
 * [TICKET_LINE_MIN_SP] until they fit. This test bounds the worst case: with every character half as wide again
 * as the emulator's average, each line still fits at the smallest size, so no line is cut or loses a word.
 */
class TicketTextTest {

    private val ordersById = LessonRuns(Lesson.NobodyComesBack).orders.associateBy { it.id }
    private val tickets = TicketIds.map { ordersById.getValue(it) }

    private val innerWidthDp = TicketWidth.value - 2 * TicketPaddingX.value
    private val emulatorDpPerCharAt16Sp = 53f / 8
    private val pessimisticDpPerCharAt16Sp = 1.5f * emulatorDpPerCharAt16Sp

    @Test
    fun `seller and bid tickets read as before`() {
        assertEquals(listOf("S1", "Sell 200", "at market", "1.0 s"), ticketLines(ordersById.getValue(1)))
        assertEquals(listOf("S6", "Sell 200", "at market", "3.0 s"), ticketLines(ordersById.getValue(6)))
        assertEquals(listOf("Bid6", "Buy 200", "at 96.00", "0.0 s"), ticketLines(ordersById.getValue(106)))
        assertEquals(listOf("Bid8", "Buy 300", "at 92.00", "0.0 s"), ticketLines(ordersById.getValue(108)))
    }

    @Test
    fun `each short line fits whole at the smallest size even with characters half as wide again`() {
        val widthAtMin = pessimisticDpPerCharAt16Sp * TICKET_LINE_MIN_SP / 16f
        for (order in tickets) {
            for (line in ticketLines(order).drop(1)) {
                assertTrue("\"$line\" on ${order.trader}", line.length * widthAtMin <= innerWidthDp)
            }
        }
    }

    @Test
    fun `the trader line fits at its fixed bold size with the same margin`() {
        // 20 sp, and bold glyphs about a tenth wider than regular ones.
        val widthPerChar = pessimisticDpPerCharAt16Sp * 20f / 16f * 1.1f
        for (order in tickets) assertTrue(order.trader, order.trader.length * widthPerChar <= innerWidthDp)
    }

    @Test
    fun `the four lines fit the ticket's height at their fixed line heights`() {
        val linesDp = 24f + 3 * 19f + 3 * 2f
        assertTrue(linesDp <= TicketHeight.value - 2 * 6f)
    }

    @Test
    fun `at the largest size the emulator wrapped at market, so shrinking is what keeps it whole`() {
        val atMarket = "at market"
        assertTrue(atMarket.length * pessimisticDpPerCharAt16Sp > innerWidthDp)
    }
}
