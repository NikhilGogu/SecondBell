package phd.nikhil.secondbell.market

/** Prices are in cents and quantities in shares, so every comparison is exact. */
enum class Side { BUY, SELL }

/** The trading rule an exchange follows. */
enum class Rule { KEEP_TRADING, PAUSE_AND_REOPEN }

/**
 * One order a trader sends. The same list of intents is sent to both exchanges, so any difference
 * in what happens comes from the rule alone. A null [limit] is a market order.
 */
data class OrderIntent(
    val id: Int,
    val trader: String,
    val side: Side,
    val qty: Int,
    val limit: Int?,
    val atMs: Long,
) {
    init {
        require(qty > 0) { "qty must be positive" }
        require(limit == null || limit > 0) { "limit must be positive" }
        require(atMs >= 0) { "time must not be negative" }
    }

    val isMarket: Boolean get() = limit == null
}

sealed interface MarketEvent {
    val atMs: Long
}

data class Arrived(override val atMs: Long, val orderId: Int) : MarketEvent

data class Rested(override val atMs: Long, val orderId: Int, val price: Int, val qty: Int) : MarketEvent

data class Traded(
    override val atMs: Long,
    val buyId: Int,
    val sellId: Int,
    val price: Int,
    val qty: Int,
    val inAuction: Boolean,
) : MarketEvent

/** An order that arrived while trading was paused and now waits for the reopening auction. */
data class Queued(override val atMs: Long, val orderId: Int, val qty: Int) : MarketEvent

data class PauseStarted(
    override val atMs: Long,
    val reopenAtMs: Long,
    val bandLow: Int,
    val bandHigh: Int,
    val triggerOrderId: Int,
) : MarketEvent

data class Reopened(override val atMs: Long, val price: Int, val volume: Int) : MarketEvent

/** The unfilled part of a market order that found nobody to trade with. */
data class Cancelled(override val atMs: Long, val orderId: Int, val qty: Int) : MarketEvent

enum class FillStatus { FILLED, PARTLY_FILLED, NOT_FILLED }

/** What one order got on one exchange. */
data class Receipt(
    val orderId: Int,
    val trader: String,
    val side: Side,
    val qty: Int,
    val filled: Int,
    /** Volume-weighted average price in cents, or null when nothing traded. */
    val avgPrice: Double?,
    val arrivedMs: Long,
    /** When the last share of the order traded, or null when nothing traded. */
    val doneMs: Long?,
) {
    val status: FillStatus
        get() = when {
            filled == 0 -> FillStatus.NOT_FILLED
            filled < qty -> FillStatus.PARTLY_FILLED
            else -> FillStatus.FILLED
        }

    val waitMs: Long? get() = doneMs?.minus(arrivedMs)
}

data class RunResult(
    val rule: Rule,
    val events: List<MarketEvent>,
    val receipts: Map<Int, Receipt>,
)
