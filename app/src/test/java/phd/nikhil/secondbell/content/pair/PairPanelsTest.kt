package phd.nikhil.secondbell.content.pair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.Lesson
import phd.nikhil.secondbell.content.LessonRuns
import phd.nikhil.secondbell.content.TradingPhase
import phd.nikhil.secondbell.content.projectBook
import phd.nikhil.secondbell.market.Rule

class PairPanelsTest {

    private val runs = LessonRuns(Lesson.BuyersComeBack)
    private val ordersById = runs.orders.associateBy { it.id }

    @Test
    fun `each ticket button has exactly one name`() {
        val names = TicketIds.map { inspectLabel(ordersById.getValue(it)) }

        assertEquals((1..8).map { "Inspect S$it" } + listOf("Inspect Bid6", "Inspect Bid8"), names)
    }

    @Test
    fun `captions say orders match when prices cross and what starts the pause`() {
        assertEquals(
            listOf("Orders match on arrival when prices cross"),
            phaseLines(Rule.KEEP_TRADING, TradingPhase.Continuous) { 0 },
        )
        val pauseRule = phaseLines(Rule.PAUSE_AND_REOPEN, TradingPhase.Continuous) { 0 }.single()
        assertTrue(pauseRule.endsWith("a would-be trade outside the band starts the pause"))
    }

    @Test
    fun `S6 sells at once for 96 on keep trading and for 99 after waiting for the auction`() {
        val s6 = ordersById.getValue(6)

        assertEquals("sold 200 of 200 at 96.00", followStatus(s6, progressAt(Rule.KEEP_TRADING, 8_000, 6)))
        assertEquals("200 waiting for the auction", followStatus(s6, progressAt(Rule.PAUSE_AND_REOPEN, 7_999, 6)))
        assertEquals("sold 200 of 200 at 99.00", followStatus(s6, progressAt(Rule.PAUSE_AND_REOPEN, 8_000, 6)))
    }

    @Test
    fun `Bid6 fills on keep trading and still rests on the pause book`() {
        val bid6 = ordersById.getValue(106)

        assertEquals("bought 200 of 200 at 96.00", followStatus(bid6, progressAt(Rule.KEEP_TRADING, 8_000, 106)))
        assertEquals("200 resting at 96.00", followStatus(bid6, progressAt(Rule.PAUSE_AND_REOPEN, 8_000, 106)))
    }

    @Test
    fun `the shelf label totals what waits for the auction`() {
        assertEquals("Nothing waiting", waitingTotals(emptyList()))
        assertEquals("Sell 600, buy 1200", waitingTotals(projectBook(runs.orders, runs.pause, 7_999).queued))
    }

    private fun progressAt(rule: Rule, atMs: Long, orderId: Int) =
        projectBook(runs.orders, if (rule == Rule.KEEP_TRADING) runs.keep else runs.pause, atMs).progress[orderId]
}
