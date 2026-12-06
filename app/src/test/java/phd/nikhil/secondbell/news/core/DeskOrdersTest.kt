package phd.nikhil.secondbell.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Queued
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.Side
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.market.runMarket
import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskIntent
import phd.nikhil.secondbell.news.DeskSide

class DeskOrdersTest {

    private val news = bundledNewsDesk
    private val cardId = news.cards().first().id

    private val fullDesk = Desk(
        cardId,
        listOf(
            DeskIntent(DeskSide.BUY, lots = 3, offsetTicks = 2),
            DeskIntent(DeskSide.SELL, lots = 1, offsetTicks = -2),
            DeskIntent(DeskSide.BUY, lots = 2, offsetTicks = 0),
            DeskIntent(DeskSide.SELL, lots = 3, offsetTicks = 1),
        ),
    )

    @Test
    fun `a desk lesson is the wave in which nobody comes back followed by the desk`() {
        assertEquals(lessonOrders(buyersReturn = false), news.ordersFor(fullDesk).dropLast(fullDesk.intents.size))
    }

    @Test
    fun `intent n becomes order 400 plus n for trader Dn at a fixed time, size and price`() {
        val expected = listOf(
            OrderIntent(401, "D1", Side.BUY, qty = 300, limit = 10_100, atMs = 4_200),
            OrderIntent(402, "D2", Side.SELL, qty = 100, limit = 9_900, atMs = 4_800),
            OrderIntent(403, "D3", Side.BUY, qty = 200, limit = 10_000, atMs = 5_400),
            OrderIntent(404, "D4", Side.SELL, qty = 300, limit = 10_050, atMs = 6_000),
        )
        assertEquals(expected, news.ordersFor(fullDesk).takeLast(fullDesk.intents.size))
    }

    @Test
    fun `orders are listed in arrival order with unique ids`() {
        val orders = news.ordersFor(fullDesk)
        assertEquals(orders.sortedBy { it.atMs }, orders)
        assertEquals(orders.map { it.id }.distinct(), orders.map { it.id })
    }

    @Test
    fun `every desk order waits for the reopening auction when trading pauses`() {
        val run = runMarket(Rule.PAUSE_AND_REOPEN, news.ordersFor(fullDesk), LESSON_REFERENCE_PRICE)
        val queuedIds = run.events.filterIsInstance<Queued>().map { it.orderId }
        assertTrue(queuedIds.containsAll((401..404).toList()))
    }

    @Test
    fun `a desk outside the limits is refused whole before any order exists`() {
        val intent = DeskIntent(DeskSide.BUY, lots = 1, offsetTicks = 0)
        val outside = listOf(
            Desk(cardId, emptyList()),
            Desk(cardId, List(5) { intent }),
            Desk(cardId, listOf(intent, intent.copy(lots = 4))),
            Desk(cardId, listOf(intent, intent.copy(lots = 0))),
            Desk(cardId, listOf(intent, intent.copy(offsetTicks = 3))),
            Desk(cardId, listOf(intent.copy(offsetTicks = -3))),
            Desk("nimbus-merger", listOf(intent)),
        )
        for (desk in outside) {
            assertThrows(desk.toString(), IllegalArgumentException::class.java) { news.ordersFor(desk) }
        }
    }
}
