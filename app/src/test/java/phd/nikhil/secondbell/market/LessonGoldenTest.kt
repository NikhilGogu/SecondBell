package phd.nikhil.secondbell.market

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hand-calculated outcomes of both lessons on both exchanges, checked against the real engine.
 *
 * Keep trading: each market sell takes the best bid left, so S1 to S8 sell to Bid1 to Bid8 the
 * moment they arrive. The returning buyers bid below the lowest ask, 10020, and never trade.
 *
 * Pause and reopen: the reference stays 10000, so trades from 9700 to 10300 are allowed. S1 to S5
 * trade as above. S6 would trade at 9600, so trading halts from 3000 ms to 8000 ms, and S6, S7, S8
 * and any returning buyers queue for the reopening auction, where 600 shares of market sells meet
 * the bids.
 * - Buyers come back: B1 bids 300 at 9950 and B2 300 at 9900, the only bids above 9880. Every
 *   price from 9881 to 9900 matches all 600 shares with none left over, and 9900 is closest to
 *   the reference. B1 fills first for bidding higher, then B2, which leaves nobody bidding 9900.
 * - Nobody comes back: Bid6 has 200 at 9600, Bid7 200 at 9400 and Bid8 300 at 9200. Every price
 *   from 9001 to 9200 matches all 600 shares with the least left over, 100 bid, and 9200 is
 *   closest to the reference. Bid8 fills last and keeps 100 shares bid at 9200.
 */
class LessonGoldenTest {

    /** Seller N sells to Bid N on arrival. The pause exchange makes only the first five. */
    private val keepTradingPrints = listOf(
        continuousTrade(1_000, buyId = 101, sellId = 1, price = 10_000),
        continuousTrade(1_400, buyId = 102, sellId = 2, price = 9_980),
        continuousTrade(1_800, buyId = 103, sellId = 3, price = 9_950),
        continuousTrade(2_200, buyId = 104, sellId = 4, price = 9_900),
        continuousTrade(2_600, buyId = 105, sellId = 5, price = 9_800),
        continuousTrade(3_000, buyId = 106, sellId = 6, price = 9_600),
        continuousTrade(3_400, buyId = 107, sellId = 7, price = 9_400),
        continuousTrade(3_800, buyId = 108, sellId = 8, price = 9_200),
    )

    /** Market sells fill in arrival order; bids fill highest first. */
    private val auctionWhenBuyersReturn = listOf(
        auctionTrade(buyId = 301, sellId = 6, price = 9_900, qty = 200),
        auctionTrade(buyId = 301, sellId = 7, price = 9_900, qty = 100),
        auctionTrade(buyId = 302, sellId = 7, price = 9_900, qty = 100),
        auctionTrade(buyId = 302, sellId = 8, price = 9_900, qty = 200),
    )

    private val auctionWhenNobodyReturns = listOf(
        auctionTrade(buyId = 106, sellId = 6, price = 9_200, qty = 200),
        auctionTrade(buyId = 107, sellId = 7, price = 9_200, qty = 200),
        auctionTrade(buyId = 108, sellId = 8, price = 9_200, qty = 200),
    )

    private val sellerIds = 1..8
    private val returningBuyerIds = 301..305

    @Test
    fun `every seller sells all 200 shares under both rules in both lessons`() {
        forEachLesson { buyersReturn ->
            for (rule in Rule.entries) {
                val receipts = runLesson(rule, buyersReturn).receipts
                for (id in sellerIds) {
                    assertEquals("S$id under $rule", 200, receipts.getValue(id).filled)
                }
            }
        }
    }

    @Test
    fun `keep trading fills each seller at the next bid down without waiting`() {
        forEachLesson { buyersReturn ->
            val result = runLesson(Rule.KEEP_TRADING, buyersReturn)

            assertEquals(keepTradingPrints, result.trades())
            for (trade in keepTradingPrints) {
                val receipt = result.receipts.getValue(trade.sellId)
                assertFilled(receipt, shares = 200, price = trade.price, doneMs = trade.atMs)
                assertEquals(0L, receipt.waitMs)
            }
            assertTrue(result.events.none { it is PauseStarted || it is Queued || it is Reopened })
        }
    }

    @Test
    fun `keep trading leaves every returning buyer unfilled`() {
        val receipts = runLesson(Rule.KEEP_TRADING, buyersReturn = true).receipts
        for (id in returningBuyerIds) assertUnfilled(receipts.getValue(id))
    }

    @Test
    fun `pausing leaves the first five sellers exactly as keep trading does`() {
        forEachLesson { buyersReturn ->
            val keep = runLesson(Rule.KEEP_TRADING, buyersReturn)
            val pause = pauseRun(buyersReturn)

            assertEquals(keepTradingPrints.take(5), pause.trades().filterNot { it.inAuction })
            for (id in 1..5) {
                assertEquals(keep.receipts.getValue(id), pause.receipts.getValue(id))
            }
        }
    }

    @Test
    fun `pausing halts once when S6 would trade below 9700`() {
        val halt = PauseStarted(
            atMs = 3_000,
            reopenAtMs = REOPEN_AT_MS,
            bandLow = 9_700,
            bandHigh = 10_300,
            triggerOrderId = 6,
        )
        forEachLesson { buyersReturn ->
            assertEquals(listOf(halt), pauseRun(buyersReturn).halts())
        }
    }

    @Test
    fun `the halt queues S6 to S8 and every returning buyer`() {
        val lateSellers = listOf(
            Queued(atMs = 3_000, orderId = 6, qty = 200),
            Queued(atMs = 3_400, orderId = 7, qty = 200),
            Queued(atMs = 3_800, orderId = 8, qty = 200),
        )
        val returningBuyers = listOf(
            Queued(atMs = 4_200, orderId = 301, qty = 300),
            Queued(atMs = 4_800, orderId = 302, qty = 300),
            Queued(atMs = 5_400, orderId = 303, qty = 200),
            Queued(atMs = 6_000, orderId = 304, qty = 200),
            Queued(atMs = 6_600, orderId = 305, qty = 200),
        )

        assertEquals(lateSellers + returningBuyers, pauseRun(buyersReturn = true).queued())
        assertEquals(lateSellers, pauseRun(buyersReturn = false).queued())
    }

    @Test
    fun `trading reopens once at 8000 ms with 600 shares`() {
        assertEquals(
            listOf(Reopened(REOPEN_AT_MS, price = 9_900, volume = 600)),
            pauseRun(buyersReturn = true).reopenings(),
        )
        assertEquals(
            listOf(Reopened(REOPEN_AT_MS, price = 9_200, volume = 600)),
            pauseRun(buyersReturn = false).reopenings(),
        )
    }

    @Test
    fun `S6 to S8 get the clearing price after waiting for the reopening`() {
        for ((buyersReturn, clearingPrice) in listOf(true to 9_900, false to 9_200)) {
            val receipts = pauseRun(buyersReturn).receipts
            for ((id, waitMs) in listOf(6 to 5_000L, 7 to 4_600L, 8 to 4_200L)) {
                val receipt = receipts.getValue(id)
                assertFilled(receipt, shares = 200, price = clearingPrice, doneMs = REOPEN_AT_MS)
                assertEquals(waitMs, receipt.waitMs)
            }
        }
    }

    @Test
    fun `when buyers come back B1 and B2 take the auction and leave no bid at 9900`() {
        val orders = lessonOrders(buyersReturn = true)
        val result = runMarket(Rule.PAUSE_AND_REOPEN, orders, LESSON_REFERENCE_PRICE)

        assertEquals(keepTradingPrints.take(5) + auctionWhenBuyersReturn, result.trades())
        for (id in 301..302) {
            val receipt = result.receipts.getValue(id)
            assertFilled(receipt, shares = 300, price = 9_900, doneMs = REOPEN_AT_MS)
        }
        for (id in 303..305) assertUnfilled(result.receipts.getValue(id))
        assertEquals(0, result.bidDepthAt(9_900, orders))
    }

    @Test
    fun `when nobody comes back the old bids take the auction and Bid8 keeps 100 at 9200`() {
        val orders = lessonOrders(buyersReturn = false)
        val result = runMarket(Rule.PAUSE_AND_REOPEN, orders, LESSON_REFERENCE_PRICE)

        assertEquals(keepTradingPrints.take(5) + auctionWhenNobodyReturns, result.trades())
        for (id in 106..108) {
            val receipt = result.receipts.getValue(id)
            assertFilled(receipt, shares = 200, price = 9_200, doneMs = REOPEN_AT_MS)
        }
        assertEquals(100, result.bidDepthAt(9_200, orders))
    }

    @Test
    fun `the halt lifts S6 by 300 cents when buyers come back and cuts it 400 otherwise`() {
        assertEquals(300.0, s6PauseGain(buyersReturn = true), 0.0)
        assertEquals(-400.0, s6PauseGain(buyersReturn = false), 0.0)
    }

    private fun runLesson(rule: Rule, buyersReturn: Boolean): RunResult =
        runMarket(rule, lessonOrders(buyersReturn), LESSON_REFERENCE_PRICE)

    private fun pauseRun(buyersReturn: Boolean): RunResult =
        runLesson(Rule.PAUSE_AND_REOPEN, buyersReturn)

    private fun forEachLesson(check: (buyersReturn: Boolean) -> Unit) =
        listOf(true, false).forEach(check)

    /** What S6 gets per share on the pause exchange beyond keep trading, in cents. */
    private fun s6PauseGain(buyersReturn: Boolean): Double {
        fun s6Price(rule: Rule) =
            checkNotNull(runLesson(rule, buyersReturn).receipts.getValue(6).avgPrice)
        return s6Price(Rule.PAUSE_AND_REOPEN) - s6Price(Rule.KEEP_TRADING)
    }

    private fun continuousTrade(atMs: Long, buyId: Int, sellId: Int, price: Int) =
        Traded(atMs, buyId, sellId, price, qty = 200, inAuction = false)

    private fun auctionTrade(buyId: Int, sellId: Int, price: Int, qty: Int) =
        Traded(REOPEN_AT_MS, buyId, sellId, price, qty, inAuction = true)

    private fun RunResult.trades(): List<Traded> = events.filterIsInstance<Traded>()

    private fun RunResult.halts(): List<PauseStarted> = events.filterIsInstance<PauseStarted>()

    private fun RunResult.queued(): List<Queued> = events.filterIsInstance<Queued>()

    private fun RunResult.reopenings(): List<Reopened> = events.filterIsInstance<Reopened>()

    /** Shares still bid at [price] after the run: each buy limit there, less what it filled. */
    private fun RunResult.bidDepthAt(price: Int, orders: List<OrderIntent>): Int =
        orders.filter { it.side == Side.BUY && it.limit == price }
            .sumOf { it.qty - receipts.getValue(it.id).filled }

    private fun assertFilled(receipt: Receipt, shares: Int, price: Int, doneMs: Long) {
        assertEquals("${receipt.trader} filled", shares, receipt.filled)
        assertEquals("${receipt.trader} price", price.toDouble(), receipt.avgPrice)
        assertEquals("${receipt.trader} done", doneMs, receipt.doneMs)
    }

    private fun assertUnfilled(receipt: Receipt) {
        assertEquals("${receipt.trader} filled", 0, receipt.filled)
        assertNull("${receipt.trader} price", receipt.avgPrice)
        assertNull("${receipt.trader} done", receipt.doneMs)
    }

    private companion object {
        const val REOPEN_AT_MS = 8_000L
    }
}
