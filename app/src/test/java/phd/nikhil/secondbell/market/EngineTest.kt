package phd.nikhil.secondbell.market

import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REFERENCE = 10_000

class EngineTest {

    @Test
    fun `better price fills first then earlier arrival and every fill is at the resting price`() {
        val result = keepTrading(
            sell(1, 100, limit = 10_010),
            sell(2, 100, limit = 10_000),
            sell(3, 100, limit = 10_000, atMs = 10),
            buy(4, 250, limit = 10_010, atMs = 20),
        )

        assertEquals(
            listOf(
                Traded(20, buyId = 4, sellId = 2, price = 10_000, qty = 100, inAuction = false),
                Traded(20, buyId = 4, sellId = 3, price = 10_000, qty = 100, inAuction = false),
                Traded(20, buyId = 4, sellId = 1, price = 10_010, qty = 50, inAuction = false),
            ),
            result.eventsOf<Traded>(),
        )
        assertEquals(
            Receipt(4, "Buyer4", Side.BUY, qty = 250, filled = 250, avgPrice = 10_002.0, arrivedMs = 20, doneMs = 20),
            result.receipts[4],
        )
    }

    @Test
    fun `orders are handled by time and then by list position`() {
        val result = keepTrading(
            sell(1, 100, limit = 10_000, atMs = 50),
            sell(2, 100, limit = 10_000),
            sell(3, 100, limit = 10_000),
            buy(4, 150, atMs = 100),
        )

        assertEquals(listOf(2, 3, 1, 4), result.eventsOf<Arrived>().map { it.orderId })
        assertEquals(
            listOf(Traded(100, 4, 2, 10_000, 100, false), Traded(100, 4, 3, 10_000, 50, false)),
            result.eventsOf<Traded>(),
        )
    }

    @Test
    fun `a limit order rests its unfilled part and a market order cancels it`() {
        val result = keepTrading(
            sell(1, 100, limit = 10_000),
            buy(2, 150, limit = 10_000, atMs = 5),
            sell(3, 80, atMs = 9),
        )

        assertEquals(
            listOf(
                Arrived(0, 1), Rested(0, 1, price = 10_000, qty = 100),
                Arrived(5, 2), Traded(5, 2, 1, 10_000, 100, false), Rested(5, 2, price = 10_000, qty = 50),
                Arrived(9, 3), Traded(9, 2, 3, 10_000, 50, false), Cancelled(9, 3, qty = 30),
            ),
            result.events,
        )
        assertEquals(
            Receipt(2, "Buyer2", Side.BUY, qty = 150, filled = 150, avgPrice = 10_000.0, arrivedMs = 5, doneMs = 9),
            result.receipts[2],
        )
        assertEquals(FillStatus.PARTLY_FILLED, result.receipts.getValue(3).status)
    }

    @Test
    fun `orders that find no counterparty report no price and no wait`() {
        val result = keepTrading(
            buy(1, 100),
            buy(2, 100, limit = 9_900, atMs = 1),
            sell(3, 100, limit = 10_100, atMs = 2),
        )

        assertEquals(
            listOf(
                Arrived(0, 1), Cancelled(0, 1, qty = 100),
                Arrived(1, 2), Rested(1, 2, price = 9_900, qty = 100),
                Arrived(2, 3), Rested(2, 3, price = 10_100, qty = 100),
            ),
            result.events,
        )
        for (receipt in result.receipts.values) {
            assertEquals(FillStatus.NOT_FILLED, receipt.status)
            assertNull(receipt.avgPrice)
            assertNull(receipt.waitMs)
        }
    }

    @Test
    fun `the band includes its edges exactly`() {
        assertFalse(haltsOnPrintAt(9_700, reference = 10_000))
        assertTrue(haltsOnPrintAt(9_699, reference = 10_000))
        assertFalse(haltsOnPrintAt(10_300, reference = 10_000))
        assertTrue(haltsOnPrintAt(10_301, reference = 10_000))
        // 3% of 99.99 is 2.9997, so the highest legal print is 2.99 above it.
        assertFalse(haltsOnPrintAt(10_298, reference = 9_999))
        assertTrue(haltsOnPrintAt(10_299, reference = 9_999))
    }

    @Test
    fun `a pause reports its inclusive legal band and deadline`() {
        val result = pauseAndReopen(sell(1, 100, limit = 10_299), buy(2, 100, atMs = 1), reference = 9_999)

        assertEquals(
            listOf(PauseStarted(1, reopenAtMs = 5_001, bandLow = 9_700, bandHigh = 10_298, triggerOrderId = 2)),
            result.eventsOf<PauseStarted>(),
        )
    }

    @Test
    fun `band arithmetic stays exact for prices where three percent overflows an Int`() {
        assertFalse(haltsOnPrintAt(2_060_000_000, reference = 2_000_000_000))
        assertTrue(haltsOnPrintAt(2_060_000_001, reference = 2_000_000_000))

        val result = pauseAndReopen(sell(1, 1, limit = 1), buy(2, 1, atMs = 1), reference = Int.MAX_VALUE)
        assertEquals(Int.MAX_VALUE, result.eventsOf<PauseStarted>().single().bandHigh)
    }

    @Test
    fun `a sweep pauses at the first print outside the band and queues the rest`() {
        val result = pauseAndReopen(
            buy(1, 100, limit = 9_800),
            buy(2, 100, limit = 9_700),
            buy(3, 100, limit = 9_690),
            sell(4, 250, atMs = 100),
        )

        // Continuous prints never move the reference, so 96.90 halts even after a print at 97.00.
        // Nothing arrives after the pause, yet it still reopens at its deadline.
        assertEquals(
            listOf(
                Arrived(100, 4),
                Traded(100, 1, 4, 9_800, 100, false),
                Traded(100, 2, 4, 9_700, 100, false),
                PauseStarted(100, reopenAtMs = 5_100, bandLow = 9_700, bandHigh = 10_300, triggerOrderId = 4),
                Queued(100, 4, qty = 50),
                Reopened(5_100, price = 9_690, volume = 50),
                Traded(5_100, 3, 4, 9_690, 50, true),
            ),
            result.events.dropWhile { it != Arrived(100, 4) },
        )
        assertEquals(
            Receipt(4, "Seller4", Side.SELL, qty = 250, filled = 250, avgPrice = 9_738.0, arrivedMs = 100, doneMs = 5_100),
            result.receipts[4],
        )
    }

    @Test
    fun `the auction matches the most shares even away from the reference`() {
        val result = pauseAndReopen(
            buy(1, 100, limit = 9_600),
            sell(2, 100, atMs = 1),
            buy(3, 100, limit = 9_500, atMs = 2),
            sell(4, 100, limit = 9_500, atMs = 3),
        )

        // 96.00 is nearer the reference but matches 100 shares; 95.00 matches 200.
        assertEquals(
            listOf(
                Reopened(5_001, price = 9_500, volume = 200),
                Traded(5_001, 1, 2, 9_500, 100, true),
                Traded(5_001, 3, 4, 9_500, 100, true),
            ),
            result.events.dropWhile { it !is Reopened },
        )
    }

    @Test
    fun `among equal volumes the auction leaves the fewest shares unmatched and then stays nearest the reference`() {
        // Every price up to 96.50 matches 100 shares, but only below 96.20 is nobody left over.
        val below = pauseAndReopen(
            buy(1, 100, limit = 9_650),
            sell(2, 100, atMs = 1),
            sell(3, 50, limit = 9_620, atMs = 2),
        )
        assertEquals(listOf(Reopened(5_001, price = 9_619, volume = 100)), below.eventsOf<Reopened>())
        assertEquals(Rested(5_001, 3, price = 9_620, qty = 50), below.events.last())

        val above = pauseAndReopen(
            sell(1, 100, limit = 10_350),
            buy(2, 100, atMs = 1),
            buy(3, 50, limit = 10_380, atMs = 2),
        )
        assertEquals(listOf(Reopened(5_001, price = 10_381, volume = 100)), above.eventsOf<Reopened>())
    }

    @Test
    fun `the auction clears at the reference when it is one of the best prices`() {
        val result = pauseAndReopen(
            buy(1, 100, limit = 9_600),
            sell(2, 100, atMs = 1),
            buy(3, 200, limit = 10_100, atMs = 2),
            sell(4, 100, limit = 9_900, atMs = 3),
        )

        assertEquals(listOf(Reopened(5_001, price = 10_000, volume = 200)), result.eventsOf<Reopened>())
    }

    @Test
    fun `the auction fills market orders first then better limits then earlier arrivals`() {
        val result = pauseAndReopen(
            buy(1, 100, limit = 9_600),
            sell(2, 150, atMs = 1),
            buy(3, 100, limit = 9_600, atMs = 2),
            buy(4, 100, atMs = 3),
            buy(5, 100, limit = 9_650, atMs = 4),
            sell(6, 100, limit = 9_500, atMs = 5),
        )

        // Buyer 1 rested before the pause, so it fills ahead of buyer 3 at the same limit.
        assertEquals(
            listOf(
                Reopened(5_001, price = 9_600, volume = 250),
                Traded(5_001, 4, 2, 9_600, 100, true),
                Traded(5_001, 5, 2, 9_600, 50, true),
                Traded(5_001, 5, 6, 9_600, 50, true),
                Traded(5_001, 1, 6, 9_600, 50, true),
                Rested(5_001, 3, price = 9_600, qty = 100),
            ),
            result.events.dropWhile { it !is Reopened },
        )
    }

    @Test
    fun `an order arriving at the deadline trades after the reopening`() {
        val result = pauseAndReopen(
            buy(1, 100, limit = 9_600),
            sell(2, 100, atMs = 1_000),
            buy(3, 50, limit = 9_600, atMs = 5_999),
            sell(4, 50, atMs = 6_000),
        )

        assertEquals(
            listOf(
                Arrived(0, 1), Rested(0, 1, 9_600, 100),
                Arrived(1_000, 2), PauseStarted(1_000, 6_000, 9_700, 10_300, 2), Queued(1_000, 2, 100),
                Arrived(5_999, 3), Queued(5_999, 3, 50),
                Reopened(6_000, 9_600, 100), Traded(6_000, 1, 2, 9_600, 100, true), Rested(6_000, 3, 9_600, 50),
                Arrived(6_000, 4), Traded(6_000, 3, 4, 9_600, 50, false),
            ),
            result.events,
        )
    }

    @Test
    fun `the reopening price becomes the reference for the next band`() {
        val result = pauseAndReopen(
            buy(1, 100, limit = 9_600),
            sell(2, 100, atMs = 10),
            buy(3, 100, limit = 9_400, atMs = 6_000),
            sell(4, 100, atMs = 6_100),
            sell(5, 100, limit = 9_890, atMs = 6_200),
            buy(6, 100, atMs = 6_300),
        )

        assertEquals(Reopened(5_010, price = 9_600, volume = 100), result.eventsOf<Reopened>().first())
        // The band around 96.00 runs from 93.12 to 98.88: 94.00 now trades and 98.90 pauses.
        assertTrue(Traded(6_100, 3, 4, 9_400, 100, false) in result.events)
        assertEquals(
            PauseStarted(6_300, reopenAtMs = 11_300, bandLow = 9_312, bandHigh = 9_888, triggerOrderId = 6),
            result.eventsOf<PauseStarted>().last(),
        )
    }

    @Test
    fun `random order flow conserves every share and replays identically`() {
        var reopenings = 0
        for (seed in 1..25) {
            val orders = randomOrders(Random(seed))
            for (rule in Rule.entries) {
                val result = runMarket(rule, orders, REFERENCE)
                assertEquals(result, runMarket(rule, orders, REFERENCE))
                assertEquals(orders.map { it.id }.sorted(), result.eventsOf<Arrived>().map { it.orderId }.sorted())
                assertEquals("events are chronological", result.events.sortedBy { it.atMs }, result.events)
                assertAuctionsMatchTheirTrades(result.events)
                if (rule == Rule.PAUSE_AND_REOPEN) assertContinuousPrintsStayInBand(result.events)
                assertSharesConserved(result, orders)
                reopenings += result.eventsOf<Reopened>().size
            }
        }
        assertTrue("the flow should pause and reopen", reopenings > 0)
    }

    @Test
    fun `rejects a non-positive reference and repeated ids`() {
        assertThrows(IllegalArgumentException::class.java) { keepTrading(buy(1, 100), reference = 0) }
        assertThrows(IllegalArgumentException::class.java) { keepTrading(buy(1, 100), sell(1, 100)) }
    }
}

private fun buy(id: Int, qty: Int, limit: Int? = null, atMs: Long = 0) =
    OrderIntent(id, "Buyer$id", Side.BUY, qty, limit, atMs)

private fun sell(id: Int, qty: Int, limit: Int? = null, atMs: Long = 0) =
    OrderIntent(id, "Seller$id", Side.SELL, qty, limit, atMs)

private fun keepTrading(vararg orders: OrderIntent, reference: Int = REFERENCE) =
    runMarket(Rule.KEEP_TRADING, orders.toList(), reference)

private fun pauseAndReopen(vararg orders: OrderIntent, reference: Int = REFERENCE) =
    runMarket(Rule.PAUSE_AND_REOPEN, orders.toList(), reference)

private inline fun <reified T : MarketEvent> RunResult.eventsOf(): List<T> = events.filterIsInstance<T>()

/** Whether a single print at [price], a market buy lifting a resting sell, pauses trading. */
private fun haltsOnPrintAt(price: Int, reference: Int): Boolean =
    pauseAndReopen(sell(1, 100, limit = price), buy(2, 100, atMs = 1), reference = reference)
        .eventsOf<PauseStarted>()
        .isNotEmpty()

/** Limits spread past the band on both sides plus some market orders, often several at the same time. */
private fun randomOrders(random: Random): List<OrderIntent> {
    var atMs = 0L
    return (1..150).map { id ->
        atMs += random.nextLong(0, 4) * 100
        val side = if (random.nextBoolean()) Side.BUY else Side.SELL
        val limit = if (random.nextInt(5) == 0) null else REFERENCE + random.nextInt(-700, 701)
        OrderIntent(id, "Trader$id", side, random.nextInt(1, 400), limit, atMs)
    }
}

private fun assertAuctionsMatchTheirTrades(events: List<MarketEvent>) {
    val auctionTrades = events.filterIsInstance<Traded>().filter { it.inAuction }.groupBy { it.atMs }
    val reopenings = events.filterIsInstance<Reopened>()
    assertEquals(reopenings.filter { it.volume > 0 }.map { it.atMs }, auctionTrades.keys.toList())
    for (reopened in reopenings) {
        val trades = auctionTrades[reopened.atMs].orEmpty()
        assertEquals(reopened.volume, trades.sumOf { it.qty })
        assertTrue(trades.all { it.price == reopened.price })
    }
}

private fun assertContinuousPrintsStayInBand(events: List<MarketEvent>) {
    var reference = REFERENCE.toLong()
    for (event in events) {
        if (event is Reopened && event.volume > 0) reference = event.price.toLong()
        if (event is Traded && !event.inAuction) {
            assertTrue("${event.price} against $reference", abs(event.price - reference) * 100 <= 3 * reference)
        }
    }
}

/**
 * Rebuilds each order's outcome from the events alone: every share must be filled, cancelled or still
 * resting, and the receipt must agree with the trades.
 */
private fun assertSharesConserved(result: RunResult, orders: List<OrderIntent>) {
    val limits = orders.associate { it.id to it.limit }
    val filled = mutableMapOf<Int, Int>()
    val notional = mutableMapOf<Int, Long>()
    val lastFillMs = mutableMapOf<Int, Long>()
    val cancelled = mutableMapOf<Int, Int>()
    val resting = mutableMapOf<Int, Int>()
    val waiting = mutableSetOf<Int>()
    for (event in result.events) {
        when (event) {
            is Traded -> for (id in listOf(event.buyId, event.sellId)) {
                filled.merge(id, event.qty, Int::plus)
                notional.merge(id, event.qty.toLong() * event.price, Long::plus)
                lastFillMs[id] = event.atMs
                resting.computeIfPresent(id) { _, qty -> qty - event.qty }
            }
            is Rested -> {
                assertFalse("a queued order rests only after the auction", event.orderId in waiting)
                assertEquals(limits[event.orderId], event.price)
                resting[event.orderId] = event.qty
            }
            is Queued -> waiting += event.orderId
            is Reopened -> waiting.clear()
            is Cancelled -> cancelled.merge(event.orderId, event.qty, Int::plus)
            is Arrived, is PauseStarted -> Unit
        }
    }
    for (order in orders) {
        val id = order.id
        val stillResting = resting[id] ?: 0
        if (order.isMarket) assertNull("market orders never rest", resting[id])
        assertTrue(stillResting >= 0)
        assertEquals(order.qty, (filled[id] ?: 0) + (cancelled[id] ?: 0) + stillResting)
        val receipt = result.receipts.getValue(id)
        assertEquals(filled[id] ?: 0, receipt.filled)
        assertEquals(notional[id]?.let { it.toDouble() / receipt.filled }, receipt.avgPrice)
        assertEquals(lastFillMs[id], receipt.doneMs)
    }
}
