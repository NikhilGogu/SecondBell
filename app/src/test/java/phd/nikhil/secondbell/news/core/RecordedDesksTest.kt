package phd.nikhil.secondbell.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.market.Arrived
import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Reopened
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.RunResult
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.market.runMarket
import phd.nikhil.secondbell.news.DeskDecode
import kotlin.math.sign

/**
 * Hand-calculated outcomes of every recorded desk on both exchanges, checked against the real engine.
 *
 * A desk lesson is the sell wave in which nobody comes back, plus the desk's orders from 4200 ms. So
 * on both exchanges S1 to S5 sell to Bid1 to Bid5 as before, and keep trading sells S6 to Bid6 at
 * 9600. With the pause, trading halts at 3000 ms and the desk's orders join S6 to S8, 600 shares of
 * market sells, in the reopening auction at 8000 ms.
 *
 * - ostrel-restart bids 300 at 10050, 200 at 10000 and 200 at 9950. Every price from 9601 to 9950
 *   matches all 600 shares with 100 bid left over, and 9950 is nearest the reference, so D1 to D3
 *   fill in bid order: 300, 200, then 100 of D3's 200. Keep trading: D1 lifts Ask1's 300 at 10020,
 *   and D2 and D3 rest below the asks.
 * - quillon-costs bids 200 at 10000 and 200 at 9900 and offers 100 at 10100. With Bid6's 200 at
 *   9600, every price from 9401 to 9600 matches all 600 shares exactly, and 9600 is nearest the
 *   reference, so S6 gets what keep trading paid. Keep trading: all three rest untouched.
 * - varden-grounded only offers, from 9900 up, above every bid left, so its auction is the one in
 *   which nobody comes back, at 9200, and none of its offers trade on either exchange.
 */
class RecordedDesksTest {

    private val news = bundledNewsDesk
    private val cardIds = news.cards().map { it.id }

    /** A recorded desk's reopening price and the shares each desk order fills, D1 first. */
    private class Reviewed(val reopenPrice: Int, val keepFills: List<Int>, val pauseFills: List<Int>)

    private val reviewed = mapOf(
        "ostrel-restart" to Reviewed(reopenPrice = 9_950, keepFills = listOf(300, 0, 0), pauseFills = listOf(300, 200, 100)),
        "quillon-costs" to Reviewed(reopenPrice = 9_600, keepFills = listOf(0, 0, 0), pauseFills = listOf(200, 200, 0)),
        "varden-grounded" to Reviewed(reopenPrice = 9_200, keepFills = listOf(0, 0, 0, 0), pauseFills = listOf(0, 0, 0, 0)),
    )

    @Test
    fun `at least three distinct curated cards all have reviewed results`() {
        assertTrue(cardIds.size >= 3)
        assertEquals(cardIds.size, news.cards().map { it.headline }.distinct().size)
        assertEquals(reviewed.keys, cardIds.toSet())
    }

    @Test
    fun `card copy quotes no figures and has no em dashes`() {
        for (card in news.cards()) {
            val copy = "${card.headline} ${card.context}"
            assertTrue(card.id, copy.none { it.isDigit() || it in "\$%—" })
        }
    }

    @Test
    fun `every recorded file passes the decoder used for Live`() {
        for (id in cardIds) {
            val decoded = news.decodeDesk(id, bundledAsset(recordedDeskAsset(id)))
            assertEquals(id, DeskDecode.Valid(news.recorded(id)), decoded)
        }
    }

    @Test
    fun `both exchanges receive identical starting orders`() {
        for (id in cardIds) {
            val runs = runs(id)
            val sent = runs.orders.map { Arrived(it.atMs, it.id) }
            assertEquals(id, sent, runs.keep.arrivals())
            assertEquals(id, sent, runs.pause.arrivals())
        }
    }

    @Test
    fun `the desk changes nothing before its orders arrive`() {
        val wave = CardRuns(lessonOrders(buyersReturn = false))
        for (id in cardIds) {
            val runs = runs(id)
            for (seller in 1..8) assertEquals(id, wave.keep.receipts[seller], runs.keep.receipts[seller])
            for (seller in 1..5) assertEquals(id, wave.pause.receipts[seller], runs.pause.receipts[seller])
        }
    }

    @Test
    fun `each card reopens once at its reviewed price with all 600 queued shares`() {
        for (id in cardIds) {
            val reopening = Reopened(REOPEN_AT_MS, reviewed.getValue(id).reopenPrice, volume = 600)
            assertEquals(id, listOf(reopening), runs(id).pause.events.filterIsInstance<Reopened>())
        }
    }

    @Test
    fun `S6 sells at 9600 without the pause and at the reopening price with it`() {
        for (id in cardIds) {
            val runs = runs(id)
            assertEquals(id, 9_600.0, runs.keep.receipts.getValue(S6).avgPrice)
            assertEquals(id, reviewed.getValue(id).reopenPrice.toDouble(), runs.pause.receipts.getValue(S6).avgPrice)
        }
    }

    @Test
    fun `between them the cards give S6 a higher, an equal and a lower price with the pause`() {
        val changes = cardIds.map { id ->
            val runs = runs(id)
            val keep = checkNotNull(runs.keep.receipts.getValue(S6).avgPrice)
            val pause = checkNotNull(runs.pause.receipts.getValue(S6).avgPrice)
            (pause - keep).sign
        }
        assertEquals(setOf(1.0, 0.0, -1.0), changes.toSet())
    }

    @Test
    fun `desk orders fill as reviewed on each exchange`() {
        for (id in cardIds) {
            val runs = runs(id)
            val deskIds = runs.orders.takeLast(news.recorded(id).intents.size).map { it.id }
            assertEquals(id, reviewed.getValue(id).keepFills, deskIds.map { runs.keep.receipts.getValue(it).filled })
            assertEquals(id, reviewed.getValue(id).pauseFills, deskIds.map { runs.pause.receipts.getValue(it).filled })
        }
    }

    @Test
    fun `asking for the recorded desk of a card that is not curated fails`() {
        assertThrows(IllegalArgumentException::class.java) { news.recorded("nimbus-merger") }
    }

    @Test
    fun `a broken bundle fails when the desk is created`() {
        val broken = recordedDeskAsset(cardIds.first())
        assertThrows(IllegalStateException::class.java) {
            createNewsDesk { path -> if (path == broken) "{}".toByteArray() else bundledAsset(path) }
        }
    }

    private fun runs(cardId: String) = CardRuns(news.ordersFor(news.recorded(cardId)))

    private class CardRuns(val orders: List<OrderIntent>) {
        val keep: RunResult = runMarket(Rule.KEEP_TRADING, orders, LESSON_REFERENCE_PRICE)
        val pause: RunResult = runMarket(Rule.PAUSE_AND_REOPEN, orders, LESSON_REFERENCE_PRICE)
    }

    private fun RunResult.arrivals(): List<Arrived> = events.filterIsInstance<Arrived>()

    private companion object {
        const val S6 = 6
        const val REOPEN_AT_MS = 8_000L
    }
}
