package phd.nikhil.secondbell.market

import org.junit.Assert.assertEquals
import org.junit.Test

class LessonsTest {

    private val seedBook = listOf(
        OrderIntent(101, "Bid1", Side.BUY, qty = 200, limit = 10_000, atMs = 0),
        OrderIntent(102, "Bid2", Side.BUY, qty = 200, limit = 9_980, atMs = 0),
        OrderIntent(103, "Bid3", Side.BUY, qty = 200, limit = 9_950, atMs = 0),
        OrderIntent(104, "Bid4", Side.BUY, qty = 200, limit = 9_900, atMs = 0),
        OrderIntent(105, "Bid5", Side.BUY, qty = 200, limit = 9_800, atMs = 0),
        OrderIntent(106, "Bid6", Side.BUY, qty = 200, limit = 9_600, atMs = 0),
        OrderIntent(107, "Bid7", Side.BUY, qty = 200, limit = 9_400, atMs = 0),
        OrderIntent(108, "Bid8", Side.BUY, qty = 300, limit = 9_200, atMs = 0),
        OrderIntent(109, "Bid9", Side.BUY, qty = 2_000, limit = 9_000, atMs = 0),
        OrderIntent(201, "Ask1", Side.SELL, qty = 300, limit = 10_020, atMs = 0),
        OrderIntent(202, "Ask2", Side.SELL, qty = 300, limit = 10_050, atMs = 0),
        OrderIntent(203, "Ask3", Side.SELL, qty = 300, limit = 10_100, atMs = 0),
    )

    private val sellWave = listOf(
        OrderIntent(1, "S1", Side.SELL, qty = 200, limit = null, atMs = 1_000),
        OrderIntent(2, "S2", Side.SELL, qty = 200, limit = null, atMs = 1_400),
        OrderIntent(3, "S3", Side.SELL, qty = 200, limit = null, atMs = 1_800),
        OrderIntent(4, "S4", Side.SELL, qty = 200, limit = null, atMs = 2_200),
        OrderIntent(5, "S5", Side.SELL, qty = 200, limit = null, atMs = 2_600),
        OrderIntent(6, "S6", Side.SELL, qty = 200, limit = null, atMs = 3_000),
        OrderIntent(7, "S7", Side.SELL, qty = 200, limit = null, atMs = 3_400),
        OrderIntent(8, "S8", Side.SELL, qty = 200, limit = null, atMs = 3_800),
    )

    private val returningBuyers = listOf(
        OrderIntent(301, "B1", Side.BUY, qty = 300, limit = 9_950, atMs = 4_200),
        OrderIntent(302, "B2", Side.BUY, qty = 300, limit = 9_900, atMs = 4_800),
        OrderIntent(303, "B3", Side.BUY, qty = 200, limit = 9_880, atMs = 5_400),
        OrderIntent(304, "B4", Side.BUY, qty = 200, limit = 9_850, atMs = 6_000),
        OrderIntent(305, "B5", Side.BUY, qty = 200, limit = 9_800, atMs = 6_600),
    )

    @Test
    fun `when nobody comes back the lesson is the seed book then the sell wave`() {
        assertEquals(seedBook + sellWave, lessonOrders(buyersReturn = false))
    }

    @Test
    fun `when buyers come back the lesson only appends the five returning buyers`() {
        assertEquals(
            lessonOrders(buyersReturn = false) + returningBuyers,
            lessonOrders(buyersReturn = true),
        )
    }

    @Test
    fun `every order has its own id`() {
        val ids = lessonOrders(buyersReturn = true).map { it.id }
        assertEquals(ids.distinct(), ids)
    }

    @Test
    fun `orders are listed in arrival order`() {
        val orders = lessonOrders(buyersReturn = true)
        assertEquals(orders.sortedBy { it.atMs }, orders)
    }

    @Test
    fun `both exchanges start from 10000 cents`() {
        assertEquals(10_000, LESSON_REFERENCE_PRICE)
    }
}
