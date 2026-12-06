package phd.nikhil.secondbell.content.pair

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import phd.nikhil.secondbell.content.BookSnapshot
import phd.nikhil.secondbell.content.eventCountAt
import phd.nikhil.secondbell.content.projectBook
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.RunResult

/** One exchange at one moment, and the selected ticket's trip to its fill when the host saw it start. */
internal data class StandFrame(val book: BookSnapshot, val trip: FillTrip?)

/** Everything both exchanges show at one moment. It stays equal between market events. */
internal data class PairFrame(
    val keep: StandFrame,
    val pause: StandFrame,
    val orders: Map<Int, OrderIntent>,
    val selectedId: Int,
    val canInspect: Boolean,
) {
    val trips: List<FillTrip> get() = listOfNotNull(keep.trip, pause.trip)

    fun standFor(rule: Rule): StandFrame = when (rule) {
        Rule.KEEP_TRADING -> keep
        Rule.PAUSE_AND_REOPEN -> pause
    }

    /** The trader tagged on [rule]'s stand: the selected one, while its order waits, rests or has filled there. */
    fun taggedTrader(rule: Rule): String? {
        val book = standFor(rule).book
        val shown = ticketPose(book, selectedId, trip = null, tripProgress = 1f) != null ||
            restingTagAt(book, selectedId) != null
        return orders[selectedId]?.trader?.takeIf { shown }
    }
}

/** Both exchanges as they stand at [elapsedMs], projected the same way for every host. */
@Composable
internal fun rememberPairFrame(
    orders: List<OrderIntent>,
    keep: RunResult,
    pause: RunResult,
    elapsedMs: Long,
    selectedId: Int,
    canInspect: Boolean,
): PairFrame {
    val ordersById = remember(orders) { orders.associateBy { it.id } }
    val showing = remember(orders, selectedId) { Showing(startMs = elapsedMs) }
    // A rewind is noticed only after its frame, which is harmless: that frame shows a book from
    // before the reopening, so it cannot start a trip.
    SideEffect { showing.observe(elapsedMs) }
    return PairFrame(
        keep = rememberStandFrame(orders, keep, elapsedMs, selectedId, showing.startMs),
        pause = rememberStandFrame(orders, pause, elapsedMs, selectedId, showing.startMs),
        orders = ordersById,
        selectedId = selectedId,
        canInspect = canInspect,
    )
}

/** Folds [run] again only when [elapsedMs] reaches another of its events, not on every frame. */
@Composable
private fun rememberStandFrame(
    orders: List<OrderIntent>,
    run: RunResult,
    elapsedMs: Long,
    selectedId: Int,
    showingStartMs: Long,
): StandFrame {
    val book = remember(orders, run, run.eventCountAt(elapsedMs)) { projectBook(orders, run, elapsedMs) }
    return remember(book, selectedId, showingStartMs) {
        StandFrame(book, liveFillTrip(orders, run, book, selectedId, showingStartMs))
    }
}

/**
 * How far the selected ticket has travelled on [trips], from 0 to 1. It runs on the frame clock
 * rather than lesson time, so a trip that starts as the lesson clock stops at the reopening still
 * finishes. Each new set of trips starts from 0 in the same frame, so no frame shows it arrived early.
 */
@Composable
internal fun rememberTripProgress(trips: List<FillTrip>): State<Float> {
    val progress = remember(trips) { Animatable(0f) }
    LaunchedEffect(progress) {
        if (trips.isNotEmpty()) progress.animateTo(1f, tween(TRIP_DURATION_MS, easing = LinearEasing))
    }
    return progress.asState()
}
