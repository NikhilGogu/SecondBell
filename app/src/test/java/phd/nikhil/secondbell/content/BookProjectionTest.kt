package phd.nikhil.secondbell.content

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.market.Arrived
import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.MarketEvent
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.PauseStarted
import phd.nikhil.secondbell.market.Queued
import phd.nikhil.secondbell.market.Reopened
import phd.nikhil.secondbell.market.Rested
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.RunResult
import phd.nikhil.secondbell.market.Side
import phd.nikhil.secondbell.market.Traded
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.market.runMarket

class BookProjectionTest {

    private val orders = listOf(
        OrderIntent(id = 101, trader = "Bid1", side = Side.BUY, qty = 200, limit = 9950, atMs = 0),
        OrderIntent(id = 106, trader = "Bid6", side = Side.BUY, qty = 200, limit = 9600, atMs = 0),
        OrderIntent(id = 108, trader = "Bid8", side = Side.BUY, qty = 300, limit = 9200, atMs = 0),
        OrderIntent(id = 201, trader = "Ask1", side = Side.SELL, qty = 300, limit = 10020, atMs = 0),
        OrderIntent(id = 1, trader = "S1", side = Side.SELL, qty = 200, limit = null, atMs = 1000),
        OrderIntent(id = 6, trader = "S6", side = Side.SELL, qty = 200, limit = null, atMs = 3000),
        OrderIntent(id = 8, trader = "S8", side = Side.SELL, qty = 200, limit = null, atMs = 3800),
        OrderIntent(id = 301, trader = "B1", side = Side.BUY, qty = 500, limit = 9900, atMs = 4200),
    )

    private val untilHalt = listOf(
        Arrived(0, 101), Rested(0, 101, price = 9950, qty = 200),
        Arrived(0, 106), Rested(0, 106, price = 9600, qty = 200),
        Arrived(0, 108), Rested(0, 108, price = 9200, qty = 300),
        Arrived(0, 201), Rested(0, 201, price = 10020, qty = 300),
        Arrived(1000, 1), Traded(1000, buyId = 101, sellId = 1, price = 9950, qty = 200, inAuction = false),
        Arrived(3000, 6),
        PauseStarted(3000, reopenAtMs = 8000, bandLow = 9700, bandHigh = 10300, triggerOrderId = 6),
        Queued(3000, 6, qty = 200),
        Arrived(3800, 8), Queued(3800, 8, qty = 200),
    )

    private val buyersReturn = pausedRun(
        untilHalt + listOf(
            Arrived(4200, 301), Queued(4200, 301, qty = 500),
            Reopened(8000, price = 9900, volume = 400),
            Traded(8000, buyId = 301, sellId = 6, price = 9900, qty = 200, inAuction = true),
            Traded(8000, buyId = 301, sellId = 8, price = 9900, qty = 200, inAuction = true),
            Rested(8000, 301, price = 9900, qty = 100),
        ),
    )

    private val nobodyReturns = pausedRun(
        untilHalt + listOf(
            Reopened(8000, price = 9200, volume = 400),
            Traded(8000, buyId = 106, sellId = 6, price = 9200, qty = 200, inAuction = true),
            Traded(8000, buyId = 108, sellId = 8, price = 9200, qty = 200, inAuction = true),
        ),
    )

    private val bidsDuringHalt = listOf(
        DepthLevel(9600, 200, listOf(106)),
        DepthLevel(9200, 300, listOf(108)),
    )

    private val paused = TradingPhase.Paused(reopenAtMs = 8000, bandLow = 9700, bandHigh = 10300)

    @Test
    fun `events at time zero are included`() {
        val book = projectBook(orders, buyersReturn, elapsedMs = 0)

        assertEquals(listOf(DepthLevel(9950, 200, listOf(101))) + bidsDuringHalt, book.bids)
        assertEquals(listOf(DepthLevel(10020, 300, listOf(201))), book.asks)
        assertEquals(TradingPhase.Continuous, book.phase)
        assertNull(book.lastTrade)
        assertEquals(setOf(101, 106, 108, 201), book.progress.keys)
    }

    @Test
    fun `a trade shrinks only resting depth`() {
        val book = projectBook(orders, buyersReturn, elapsedMs = 1000)

        assertEquals(bidsDuringHalt, book.bids)
        assertTrue(book.bids.none { 1 in it.orderIds })
        val seller = book.progress.getValue(1)
        assertEquals(200, seller.filledQty)
        assertEquals(0, seller.restingQty)
        assertEquals(9950.0, seller.avgPrice!!, 0.0)
        assertEquals(9950, book.lastTrade?.price)
    }

    @Test
    fun `nothing after the elapsed time is revealed`() {
        val justBefore = projectBook(orders, buyersReturn, elapsedMs = 2999)
        val atHalt = projectBook(orders, buyersReturn, elapsedMs = 3000)

        assertEquals(TradingPhase.Continuous, justBefore.phase)
        assertFalse(6 in justBefore.progress)
        assertTrue(justBefore.queued.isEmpty())
        assertEquals(paused, atHalt.phase)
        assertEquals(listOf(QueuedShares(6, Side.SELL, 200)), atHalt.queued)
    }

    @Test
    fun `during the halt queued shares stay out of depth`() {
        val book = projectBook(orders, buyersReturn, elapsedMs = 4500)

        assertEquals(paused, book.phase)
        assertEquals(
            listOf(
                QueuedShares(6, Side.SELL, 200),
                QueuedShares(8, Side.SELL, 200),
                QueuedShares(301, Side.BUY, 500),
            ),
            book.queued,
        )
        assertEquals(bidsDuringHalt, book.bids)
        assertEquals(OrderProgress(queuedQty = 200), book.progress.getValue(6))
        assertEquals(1000L, book.lastTrade?.atMs)
    }

    @Test
    fun `the countdown runs on the clock and stops at the reopening`() {
        assertEquals(5000L, paused.remainingMsAt(3000))
        assertEquals(3500L, paused.remainingMsAt(4500))
        assertEquals(1L, paused.remainingMsAt(7999))
        assertEquals(0L, paused.remainingMsAt(9000))
    }

    @Test
    fun `event counts include events at the elapsed time`() {
        assertEquals(0, buyersReturn.eventCountAt(-1))
        assertEquals(8, buyersReturn.eventCountAt(0))
        assertEquals(8, buyersReturn.eventCountAt(999))
        assertEquals(10, buyersReturn.eventCountAt(1000))
        assertEquals(17, buyersReturn.eventCountAt(7999))
        assertEquals(buyersReturn.events.size, buyersReturn.eventCountAt(8000))
    }

    @Test
    fun `a snapshot changes only when another event is included`() {
        val afterB1Queues = projectBook(orders, buyersReturn, elapsedMs = 4200)
        val beforeReopening = projectBook(orders, buyersReturn, elapsedMs = 7999)

        assertEquals(buyersReturn.eventCountAt(4200), buyersReturn.eventCountAt(7999))
        assertEquals(afterB1Queues, beforeReopening)
    }

    @Test
    fun `reopening clears the queue and rests the auction remainder`() {
        val book = projectBook(orders, buyersReturn, elapsedMs = 8000)

        assertEquals(TradingPhase.Reopened(8000, price = 9900, volume = 400), book.phase)
        assertTrue(book.queued.isEmpty())
        assertEquals(listOf(DepthLevel(9900, 100, listOf(301))) + bidsDuringHalt, book.bids)
        val seller = book.progress.getValue(6)
        assertEquals(0, seller.queuedQty)
        assertEquals(9900.0, seller.avgPrice!!, 0.0)
        assertEquals(
            OrderProgress(restingQty = 100, restingPrice = 9900, filledQty = 400, filledNotional = 3_960_000),
            book.progress.getValue(301),
        )
        assertEquals(true, book.lastTrade?.inAuction)
    }

    @Test
    fun `only orders that filled and left the book count as filled and left`() {
        val duringHalt = projectBook(orders, buyersReturn, elapsedMs = 4500)
        val reopened = projectBook(orders, buyersReturn, elapsedMs = 8000)

        assertTrue(duringHalt.progress.getValue(1).hasFilledAndLeft)
        assertFalse("queued", duringHalt.progress.getValue(6).hasFilledAndLeft)
        assertFalse("resting unfilled", duringHalt.progress.getValue(106).hasFilledAndLeft)
        assertTrue(reopened.progress.getValue(6).hasFilledAndLeft)
        assertFalse("partly filled, rest resting", reopened.progress.getValue(301).hasFilledAndLeft)
    }

    @Test
    fun `auction trades take shares from resting bids`() {
        val book = projectBook(orders, nobodyReturns, elapsedMs = 8000)

        assertEquals(listOf(DepthLevel(9200, 100, listOf(108))), book.bids)
        assertEquals(OrderProgress(filledQty = 200, filledNotional = 1_840_000), book.progress.getValue(106))
        assertEquals(9200.0, book.progress.getValue(8).avgPrice!!, 0.0)
    }

    @Test
    fun `rewinding restores the earlier book`() {
        val afterReopen = projectBook(orders, nobodyReturns, elapsedMs = 9000)
        val rewound = projectBook(orders, nobodyReturns, elapsedMs = 4500)

        assertTrue(afterReopen.queued.isEmpty())
        assertEquals(bidsDuringHalt, rewound.bids)
        assertEquals(listOf(QueuedShares(6, Side.SELL, 200), QueuedShares(8, Side.SELL, 200)), rewound.queued)
        assertEquals(paused, rewound.phase)
        assertEquals(OrderProgress(restingQty = 200, restingPrice = 9600), rewound.progress.getValue(106))
    }

    @Test
    fun `the deepest level in either lesson fills exactly one depth bar`() {
        val depths = listOf(true, false).flatMap { buyersReturn ->
            val orders = lessonOrders(buyersReturn)
            Rule.entries.flatMap { rule ->
                val run = runMarket(rule, orders, LESSON_REFERENCE_PRICE)
                run.events.map { it.atMs }.distinct().flatMap { atMs ->
                    val book = projectBook(orders, run, atMs)
                    (book.bids + book.asks).map { it.qty }
                }
            }
        }

        assertEquals(DEPTH_FULL_SCALE_SHARES, depths.max())
    }

    private fun pausedRun(events: List<MarketEvent>) =
        RunResult(Rule.PAUSE_AND_REOPEN, events, receipts = emptyMap())
}
