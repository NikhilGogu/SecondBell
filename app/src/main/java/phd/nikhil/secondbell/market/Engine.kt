package phd.nikhil.secondbell.market

import kotlin.math.abs

/** Under [Rule.PAUSE_AND_REOPEN], a print further than this percentage from the reference pauses trading. */
private const val BAND_PERCENT = 3L

private const val PAUSE_MS = 5_000L

/** Prices an auction may choose: positive cents that fit in an [Int]. */
private val VALID_CENTS = 1L..Int.MAX_VALUE

/**
 * Replays [orders] on an exchange that follows [rule], starting from a [reference] price in cents.
 *
 * Orders arrive by time, ties in list order. Each trades with the best opposite price, earliest order
 * first, at the resting order's price; a limit order rests what is left and a market order cancels it.
 * Under [Rule.PAUSE_AND_REOPEN] a print more than 3% from the reference pauses trading for five seconds
 * instead, and a call auction reopens it. Only that auction moves the reference.
 */
fun runMarket(rule: Rule, orders: List<OrderIntent>, reference: Int): RunResult {
    require(reference > 0) { "reference must be positive" }
    require(orders.distinctBy { it.id }.size == orders.size) { "order ids must be unique" }
    // sortedBy is stable, so orders sent at the same time keep their list order.
    val arrivals = orders.sortedBy { it.atMs }.mapIndexed { sequence, intent -> WorkingOrder(intent, sequence) }
    val events = Exchange(rule, reference).replay(arrivals)
    return RunResult(rule, events, arrivals.associate { it.id to it.receipt() })
}

/** One exchange's book, pause and event log while it replays a run. */
private class Exchange(private val rule: Rule, private var reference: Int) {
    private val events = mutableListOf<MarketEvent>()

    // Resting limit orders, each side in byPriority order.
    private val bids = mutableListOf<WorkingOrder>()
    private val asks = mutableListOf<WorkingOrder>()

    /** Orders waiting for the reopening auction while trading is paused. */
    private val queued = mutableListOf<WorkingOrder>()
    private var reopenAtMs: Long? = null

    fun replay(arrivals: List<WorkingOrder>): List<MarketEvent> {
        arrivals.forEach(::accept)
        // A pause still running reopens at its deadline even when nothing else arrives.
        reopenAtMs?.let(::reopen)
        return events
    }

    private fun accept(order: WorkingOrder) {
        val deadline = reopenAtMs
        if (deadline != null && order.atMs >= deadline) reopen(deadline)
        events += Arrived(order.atMs, order.id)
        if (reopenAtMs == null) trade(order) else queue(order)
    }

    private fun trade(order: WorkingOrder) {
        val opposite = if (order.side == Side.BUY) asks else bids
        while (order.remaining > 0) {
            val resting = opposite.firstOrNull() ?: break
            val price = resting.restingPrice
            if (!order.accepts(price)) break
            // Each print is checked before it happens, so a sweep can pause partway through.
            if (rule == Rule.PAUSE_AND_REOPEN && price !in band()) {
                pause(order)
                return
            }
            val (buy, sell) = if (order.side == Side.BUY) order to resting else resting to order
            execute(buy, sell, price, order.atMs, inAuction = false)
            if (resting.remaining == 0) opposite.removeAt(0)
        }
        if (order.remaining > 0) restOrCancel(order, order.atMs)
    }

    private fun restOrCancel(order: WorkingOrder, atMs: Long) {
        val limit = order.limit
        if (limit == null) {
            events += Cancelled(atMs, order.id, order.remaining)
        } else {
            (if (order.side == Side.BUY) bids else asks).insertByPriority(order)
            events += Rested(atMs, order.id, limit, order.remaining)
        }
    }

    private fun pause(trigger: WorkingOrder) {
        val band = band()
        val deadline = trigger.atMs + PAUSE_MS
        reopenAtMs = deadline
        events += PauseStarted(trigger.atMs, deadline, band.first, band.last, trigger.id)
        queue(trigger)
    }

    private fun queue(order: WorkingOrder) {
        queued += order
        events += Queued(order.atMs, order.id, order.remaining)
    }

    /**
     * Legal print prices, inclusive. Rounding the half width down keeps exactly the cents within
     * [BAND_PERCENT] of the reference, and Long arithmetic keeps that exact for any [Int] price.
     */
    private fun band(): IntRange {
        val halfWidth = BAND_PERCENT * reference / 100
        val high = (reference + halfWidth).coerceAtMost(Int.MAX_VALUE.toLong())
        return (reference - halfWidth).toInt()..high.toInt()
    }

    /** Runs the call auction over the surviving book and the queue, then resumes continuous trading. */
    private fun reopen(atMs: Long) {
        val participants = bids + asks + queued
        val clearing = findClearing(participants, reference)
        events += Reopened(atMs, clearing.price, Math.toIntExact(clearing.volume))
        cross(participants, clearing.price, atMs)
        bids.removeAll { it.remaining == 0 }
        asks.removeAll { it.remaining == 0 }
        queued.filter { it.remaining > 0 }.forEach { restOrCancel(it, atMs) }
        queued.clear()
        if (clearing.volume > 0) reference = clearing.price
        reopenAtMs = null
    }

    /** Fills eligible buyers against eligible sellers, each side in [byPriority] order, all at [price]. */
    private fun cross(participants: List<WorkingOrder>, price: Int, atMs: Long) {
        val buyers = ArrayDeque(participants.eligible(Side.BUY, price).sortedWith(byPriority))
        val sellers = ArrayDeque(participants.eligible(Side.SELL, price).sortedWith(byPriority))
        while (buyers.isNotEmpty() && sellers.isNotEmpty()) {
            execute(buyers.first(), sellers.first(), price, atMs, inAuction = true)
            if (buyers.first().remaining == 0) buyers.removeFirst()
            if (sellers.first().remaining == 0) sellers.removeFirst()
        }
    }

    private fun execute(buy: WorkingOrder, sell: WorkingOrder, price: Int, atMs: Long, inAuction: Boolean) {
        val qty = minOf(buy.remaining, sell.remaining)
        buy.fill(qty, price, atMs)
        sell.fill(qty, price, atMs)
        events += Traded(atMs, buy.id, sell.id, price, qty, inAuction)
    }
}

/** An order inside the exchange: what was sent, its place in arrival order and what it has filled. */
private class WorkingOrder(private val intent: OrderIntent, val sequence: Int) {
    val id: Int get() = intent.id
    val side: Side get() = intent.side
    val limit: Int? get() = intent.limit
    val atMs: Long get() = intent.atMs

    private var filled = 0
    private var notional = 0L
    private var lastFillMs: Long? = null

    val remaining: Int get() = intent.qty - filled

    /** The price this order rests at; only limit orders rest. */
    val restingPrice: Int get() = checkNotNull(limit) { "market orders never rest" }

    fun accepts(price: Int): Boolean {
        val limit = intent.limit ?: return true
        return if (side == Side.BUY) price <= limit else price >= limit
    }

    fun fill(qty: Int, price: Int, atMs: Long) {
        filled += qty
        notional += qty.toLong() * price
        lastFillMs = atMs
    }

    fun receipt() = Receipt(
        orderId = id,
        trader = intent.trader,
        side = side,
        qty = intent.qty,
        filled = filled,
        avgPrice = if (filled == 0) null else notional.toDouble() / filled,
        arrivedMs = atMs,
        doneMs = lastFillMs,
    )
}

/** Market orders first, then the better limit, then the earlier arrival. */
private val byPriority: Comparator<WorkingOrder> = compareBy<WorkingOrder> { it.limit != null }
    .thenBy { order -> order.limit?.let { if (order.side == Side.BUY) -it else it } }
    .thenBy { it.sequence }

/** Sequences are unique, so the search never finds an equal and returns where [order] belongs. */
private fun MutableList<WorkingOrder>.insertByPriority(order: WorkingOrder) {
    add(-(binarySearch(order, byPriority) + 1), order)
}

private fun List<WorkingOrder>.eligible(side: Side, price: Int) = filter { it.side == side && it.accepts(price) }

private fun List<WorkingOrder>.sharesAt(side: Side, price: Int) = eligible(side, price).sumOf { it.remaining.toLong() }

/** A candidate auction price with the shares that would trade there and the shares left over. */
private class Clearing(val price: Int, buyShares: Long, sellShares: Long) {
    val volume = minOf(buyShares, sellShares)
    val imbalance = abs(buyShares - sellShares)
}

/**
 * Eligible shares only change at a limit, so the best price between two neighbouring limits is the
 * reference or an end of that stretch, and every end is a limit or the cent beside one.
 */
private fun candidatePrices(participants: List<WorkingOrder>, reference: Int): List<Int> =
    participants.mapNotNull { it.limit }
        .flatMap { limit -> listOf(limit - 1L, limit.toLong(), limit + 1L) }
        .plus(reference.toLong())
        .filter { it in VALID_CENTS }
        .distinct()
        .map { it.toInt() }

/** Most shares matched, then the smallest imbalance, then nearest the reference, then the lower price. */
private fun findClearing(participants: List<WorkingOrder>, reference: Int): Clearing =
    candidatePrices(participants, reference)
        .map { price -> Clearing(price, participants.sharesAt(Side.BUY, price), participants.sharesAt(Side.SELL, price)) }
        .minWith(
            compareByDescending<Clearing> { it.volume }
                .thenBy { it.imbalance }
                .thenBy { abs(it.price.toLong() - reference) }
                .thenBy { it.price },
        )
