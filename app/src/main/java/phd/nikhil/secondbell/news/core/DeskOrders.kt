package phd.nikhil.secondbell.news.core

import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Side
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskIntent
import phd.nikhil.secondbell.news.DeskSide

/** Shares in one lot. */
internal const val DESK_LOT_SHARES = 100

/** Cents in one tick of an intent's offset from [LESSON_REFERENCE_PRICE]. */
internal const val DESK_TICK_CENTS = 50

private const val DESK_ORDER_ID_BASE = 400
private const val FIRST_RELEASE_MS = 4_200L
private const val RELEASE_GAP_MS = 600L

/**
 * The fixed Desk v1 lesson: the sell wave in which nobody comes back (the seed book, then sellers
 * S1 to S8 from 1000 ms), followed by the desk's orders where the returning buyers would be.
 *
 * Intent n, counting from 1, becomes order 400 + n for trader `Dn`, sent at 4200 + 600 (n - 1) ms,
 * for its lots of [DESK_LOT_SHARES] shares at a limit of [LESSON_REFERENCE_PRICE] plus its offset
 * in ticks of [DESK_TICK_CENTS]. Each desk order has a release time of its own after the wave, so
 * the desk never ties with another order and the list stays in arrival order. Both exchanges
 * receive this one list.
 */
internal fun deskLessonOrders(desk: Desk): List<OrderIntent> =
    lessonOrders(buyersReturn = false) + desk.intents.mapIndexed(::deskOrder)

private fun deskOrder(index: Int, intent: DeskIntent): OrderIntent {
    val number = index + 1
    return OrderIntent(
        id = DESK_ORDER_ID_BASE + number,
        trader = "D$number",
        side = when (intent.side) {
            DeskSide.BUY -> Side.BUY
            DeskSide.SELL -> Side.SELL
        },
        qty = intent.lots * DESK_LOT_SHARES,
        limit = LESSON_REFERENCE_PRICE + intent.offsetTicks * DESK_TICK_CENTS,
        atMs = FIRST_RELEASE_MS + RELEASE_GAP_MS * index,
    )
}

/** Whether this desk keeps to the Desk v1 limits, as every decoded desk does. */
internal fun Desk.keepsToLimits(): Boolean =
    intents.size in DESK_INTENT_COUNT &&
        intents.all { it.lots in DESK_LOTS && it.offsetTicks in DESK_OFFSET_TICKS }
