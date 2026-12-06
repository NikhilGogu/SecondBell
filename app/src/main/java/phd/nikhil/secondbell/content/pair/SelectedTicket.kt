package phd.nikhil.secondbell.content.pair

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import phd.nikhil.secondbell.content.BookSnapshot
import phd.nikhil.secondbell.content.DepthLevel
import phd.nikhil.secondbell.content.QueuedShares
import phd.nikhil.secondbell.content.TradingPhase
import phd.nikhil.secondbell.content.projectBook
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.RunResult

/** How long the selected ticket takes to travel from the waiting shelf to its fill. */
internal const val TRIP_DURATION_MS = 1_500

/** The selected ticket's centre and width, and the centre of the name tag that rides with it, on its stand. */
internal data class TicketPose(val center: Dp3, val width: Dp, val tagAt: Dp3)

/** The selected order waiting in its queue slot on the shelf. */
internal fun waitingPose(queued: List<QueuedShares>, index: Int): TicketPose {
    val center = Dp3(waitingCenters(queued)[index], WaitingBlockY, ShelfZ)
    return TicketPose(center, sharesLength(queued[index].qty), center + TagAboveTicket)
}

/** A filled order's ticket, kept in the fill slot of the follow row. */
internal fun filledPose(filledQty: Int): TicketPose {
    val width = sharesLength(filledQty)
    val center = Dp3(FillSlotX + width / 2, FollowRowY, BarZ)
    return TicketPose(center, width, center + tagRightOf(width))
}

/**
 * The selected ticket's move from the waiting shelf to its fill slot. It lifts clear of the shelf's
 * lip, comes forward, glides down in front of the bids and slides back into the slot, so it never
 * cuts through resting depth.
 */
internal data class FillTrip(val from: TicketPose, val to: TicketPose) {
    fun poseAt(fraction: Float): TicketPose {
        val lift = stage(fraction, start = 0f, end = 0.2f)
        val forward = stage(fraction, start = 0.1f, end = 0.35f)
        val glide = stage(fraction, start = 0.3f, end = 0.8f)
        val settle = stage(fraction, start = 0.75f, end = 1f)
        val center = Dp3(
            x = lerp(from.center.x, to.center.x, glide),
            y = lerp(from.center.y + TripLift * lift, to.center.y, glide),
            z = lerp(lerp(from.center.z, TripLaneZ, forward), to.center.z, settle),
        )
        val tagOffset = lerp(from.tagAt - from.center, to.tagAt - to.center, glide)
        return TicketPose(center, lerp(from.width, to.width, glide), center + tagOffset)
    }

    /** Eased progress through the part of the trip from [start] to [end]. */
    private fun stage(fraction: Float, start: Float, end: Float): Float {
        val t = ((fraction - start) / (end - start)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }
}

/**
 * The trip to animate on [run]'s stand, or null to show the selected ticket where it is. Only an
 * order that waited on the shelf until the reopening, then filled and left the book, travels, and
 * only when the host's current showing began before that reopening. A fresh mount, a selection
 * change or a rewind therefore snaps to the truth.
 */
internal fun liveFillTrip(
    orders: List<OrderIntent>,
    run: RunResult,
    book: BookSnapshot,
    selectedId: Int,
    showingStartMs: Long,
): FillTrip? {
    val reopening = book.phase as? TradingPhase.Reopened ?: return null
    if (showingStartMs >= reopening.atMs) return null
    val progress = book.progress[selectedId]?.takeIf { it.hasFilledAndLeft } ?: return null
    val waiting = projectBook(orders, run, reopening.atMs - 1).queued
    val index = waiting.indexOfFirst { it.orderId == selectedId }
    if (index < 0) return null
    return FillTrip(from = waitingPose(waiting, index), to = filledPose(progress.filledQty))
}

/**
 * Where the selected ticket shows on one stand: along its trip while one runs, otherwise waiting on
 * the shelf, or in the fill slot once the order has filled and left the book. Null while the order
 * rests, has not been sent or found nobody to trade with.
 */
internal fun ticketPose(book: BookSnapshot, selectedId: Int, trip: FillTrip?, tripProgress: Float): TicketPose? {
    if (trip != null && tripProgress < 1f) return trip.poseAt(tripProgress)
    val waitingIndex = book.queued.indexOfFirst { it.orderId == selectedId }
    if (waitingIndex >= 0) return waitingPose(book.queued, waitingIndex)
    val progress = book.progress[selectedId]
    return if (progress != null && progress.hasFilledAndLeft) filledPose(progress.filledQty) else null
}

/** Beside the depth bar the selected order rests in, which is tagged instead of drawn as a ticket. */
internal fun restingTagAt(book: BookSnapshot, selectedId: Int): Dp3? {
    fun besideBar(levels: List<DepthLevel>, rows: Int, rowY: (Int) -> Dp): Dp3? {
        val slot = levels.indexOfFirst { selectedId in it.orderIds }
        if (slot !in 0 until rows) return null
        val barEnd = BarStartX + barLength(levels[slot].qty)
        return Dp3(barEnd, rowY(slot), BarZ) + tagRightOf(0.dp)
    }
    return besideBar(book.asks, AskRows, ::askRowY) ?: besideBar(book.bids, BidRows, ::bidRowY)
}

/**
 * When a host's current showing began, in lesson time: its first frame of a lesson and selection, or
 * the frame a rewind lands on. Playing on never starts a new showing.
 */
internal class Showing(startMs: Long) {
    var startMs = startMs
        private set
    private var lastMs = startMs

    fun observe(elapsedMs: Long) {
        if (elapsedMs < lastMs) startMs = elapsedMs
        lastMs = elapsedMs
    }
}
