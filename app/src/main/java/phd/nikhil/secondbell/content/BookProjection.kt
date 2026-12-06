package phd.nikhil.secondbell.content

import phd.nikhil.secondbell.market.Arrived
import phd.nikhil.secondbell.market.Cancelled
import phd.nikhil.secondbell.market.MarketEvent
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.PauseStarted
import phd.nikhil.secondbell.market.Queued
import phd.nikhil.secondbell.market.Reopened
import phd.nikhil.secondbell.market.Rested
import phd.nikhil.secondbell.market.RunResult
import phd.nikhil.secondbell.market.Side
import phd.nikhil.secondbell.market.Traded

/** Shares resting at one price, with the resting orders in time priority. */
data class DepthLevel(val price: Int, val qty: Int, val orderIds: List<Int>)

/** Shares one order has waiting for the reopening auction. They are not part of displayed depth. */
data class QueuedShares(val orderId: Int, val side: Side, val qty: Int)

/** Whether an exchange is trading, paused, or back after its reopening auction. */
sealed interface TradingPhase {
    data object Continuous : TradingPhase

    /** Trading is paused, and [bandLow] to [bandHigh] is the band continuous trading must stay within. */
    data class Paused(val reopenAtMs: Long, val bandLow: Int, val bandHigh: Int) : TradingPhase {
        /** The countdown comes from the clock, so a snapshot stays valid until the next event. */
        fun remainingMsAt(elapsedMs: Long): Long = (reopenAtMs - elapsedMs).coerceAtLeast(0)
    }

    data class Reopened(val atMs: Long, val price: Int, val volume: Int) : TradingPhase
}

/** What one order has done so far on one exchange. */
data class OrderProgress(
    val restingQty: Int = 0,
    /** The price the order rests at, or null when none of it rests. */
    val restingPrice: Int? = null,
    val queuedQty: Int = 0,
    val filledQty: Int = 0,
    /** Price times shares summed over the fills so far, in cent-shares. */
    val filledNotional: Long = 0,
    val cancelledQty: Int = 0,
) {
    /** Volume-weighted average fill price in cents, or null when nothing has traded yet. */
    val avgPrice: Double? get() = if (filledQty == 0) null else filledNotional.toDouble() / filledQty

    /** The order traded and none of it rests or waits any more, so only its fills are left to show. */
    val hasFilledAndLeft: Boolean get() = filledQty > 0 && restingQty == 0 && queuedQty == 0
}

/** One exchange as it stood at one moment, built only from events at or before that moment. */
data class BookSnapshot(
    /** Best (lowest) price first. */
    val asks: List<DepthLevel>,
    /** Best (highest) price first. */
    val bids: List<DepthLevel>,
    /** In arrival order. Cleared when the exchange reopens. */
    val queued: List<QueuedShares>,
    /** The most recent execution. By the time anyone reads it, it is history. */
    val lastTrade: Traded?,
    val phase: TradingPhase,
    /** Orders that have not been sent yet are absent. */
    val progress: Map<Int, OrderProgress>,
)

/**
 * Folds the events of [run] that happened at or before [elapsedMs], so the result never reveals
 * the future. Events are in time order, so rewinding is just projecting an earlier moment.
 *
 * The result depends only on how many events are included, so a caller can keep it until
 * [eventCountAt] changes.
 */
fun projectBook(orders: List<OrderIntent>, run: RunResult, elapsedMs: Long): BookSnapshot {
    val fold = BookFold(sides = orders.associate { it.id to it.side })
    run.events.subList(0, run.eventCountAt(elapsedMs)).forEach(fold::record)
    return fold.snapshot()
}

/** How many of the run's events happened at or before [elapsedMs]. */
fun RunResult.eventCountAt(elapsedMs: Long): Int {
    // The comparison never reports a match, so the search returns -(index of the first later event) - 1.
    val firstLater = events.binarySearch { if (it.atMs <= elapsedMs) -1 else 1 }
    return -(firstLater + 1)
}

private class BookFold(private val sides: Map<Int, Side>) {
    private data class RestingOrder(val price: Int, val qty: Int)

    private val arrived = LinkedHashSet<Int>()
    private val resting = LinkedHashMap<Int, RestingOrder>()
    private val queued = LinkedHashMap<Int, Int>()
    private val filledQty = HashMap<Int, Int>()
    private val filledNotional = HashMap<Int, Long>()
    private val cancelledQty = HashMap<Int, Int>()
    private var lastTrade: Traded? = null
    private var lastPhaseChange: MarketEvent? = null

    fun record(event: MarketEvent) {
        when (event) {
            is Arrived -> arrived += event.orderId
            is Rested -> resting[event.orderId] = RestingOrder(event.price, event.qty)
            is Queued -> queued.merge(event.orderId, event.qty, Int::plus)
            is Traded -> recordTrade(event)
            is Cancelled -> cancelledQty.merge(event.orderId, event.qty, Int::plus)
            is PauseStarted -> lastPhaseChange = event
            is Reopened -> {
                queued.clear()
                lastPhaseChange = event
            }
        }
    }

    private fun recordTrade(trade: Traded) {
        lastTrade = trade
        for (orderId in listOf(trade.buyId, trade.sellId)) {
            filledQty.merge(orderId, trade.qty, Int::plus)
            filledNotional.merge(orderId, trade.price.toLong() * trade.qty, Long::plus)
            takeFromResting(orderId, trade.qty)
        }
    }

    /** An arriving or queued order is not on the book yet, so only resting shares shrink. */
    private fun takeFromResting(orderId: Int, qty: Int) {
        val order = resting[orderId] ?: return
        if (order.qty > qty) {
            resting[orderId] = order.copy(qty = order.qty - qty)
        } else {
            resting.remove(orderId)
        }
    }

    fun snapshot() = BookSnapshot(
        asks = levels(Side.SELL).sortedBy { it.price },
        bids = levels(Side.BUY).sortedByDescending { it.price },
        queued = queued.map { (orderId, qty) -> QueuedShares(orderId, sides.getValue(orderId), qty) },
        lastTrade = lastTrade,
        phase = phase(),
        progress = arrived.associateWith(::progressOf),
    )

    private fun levels(side: Side): List<DepthLevel> =
        resting.entries
            .filter { sides.getValue(it.key) == side }
            .groupBy(keySelector = { it.value.price }, valueTransform = { it.key })
            .map { (price, orderIds) ->
                DepthLevel(price, orderIds.sumOf { resting.getValue(it).qty }, orderIds)
            }

    private fun phase(): TradingPhase = when (val change = lastPhaseChange) {
        is PauseStarted -> TradingPhase.Paused(change.reopenAtMs, change.bandLow, change.bandHigh)
        is Reopened -> TradingPhase.Reopened(change.atMs, change.price, change.volume)
        else -> TradingPhase.Continuous
    }

    private fun progressOf(orderId: Int): OrderProgress {
        val rest = resting[orderId]
        return OrderProgress(
            restingQty = rest?.qty ?: 0,
            restingPrice = rest?.price,
            queuedQty = queued[orderId] ?: 0,
            filledQty = filledQty[orderId] ?: 0,
            filledNotional = filledNotional[orderId] ?: 0,
            cancelledQty = cancelledQty[orderId] ?: 0,
        )
    }
}
