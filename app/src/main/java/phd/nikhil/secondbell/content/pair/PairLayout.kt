package phd.nikhil.secondbell.content.pair

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import phd.nikhil.secondbell.content.DEPTH_FULL_SCALE_SHARES
import phd.nikhil.secondbell.content.QueuedShares
import phd.nikhil.secondbell.market.Rule

/** A point or a size in the dp layout. It becomes meters only when it reaches the rig. */
internal data class Dp3(val x: Dp, val y: Dp, val z: Dp) {
    operator fun plus(other: Dp3) = Dp3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Dp3) = Dp3(x - other.x, y - other.y, z - other.z)
}

internal fun lerp(start: Dp3, stop: Dp3, fraction: Float) = Dp3(
    lerp(start.x, stop.x, fraction),
    lerp(start.y, stop.y, fraction),
    lerp(start.z, stop.z, fraction),
)

// The layout in dp around the canvas centre: +x right, +y up, +z towards the viewer. From the top:
// each stand's header, then its ladder (asks, shelf row, bids, follow row), then the shared ticket
// rail in front. Stand parts are measured from their stand's centre.
internal val CanvasWidth = 920.dp
internal val CanvasHeight = 632.dp
internal val StandWidth = 440.dp
private val StandCenterX = 232.dp
internal val HeaderHeight = 136.dp
private val PanelGap = 6.dp
internal val RowHeight = 24.dp

/** Between the asks and the bids: the pause stand keeps its waiting shelf here. */
internal val ShelfRowHeight = 56.dp
internal val FollowRowHeight = 32.dp
internal const val AskRows = 3
internal const val BidRows = 9
private val LadderHeight = RowHeight * (AskRows + BidRows) + ShelfRowHeight + FollowRowHeight
private val HeaderY = CanvasHeight / 2 - HeaderHeight / 2
private val LadderTop = CanvasHeight / 2 - HeaderHeight - PanelGap
private val LadderBottom = LadderTop - LadderHeight
private val LadderPanelY = LadderTop - LadderHeight / 2
private val ShelfRowY = LadderTop - RowHeight * AskRows - ShelfRowHeight / 2
internal val FollowRowY = LadderBottom + FollowRowHeight / 2
internal val TextColumnWidth = 186.dp
internal val BarStartX = -StandWidth / 2 + TextColumnWidth + 6.dp
private val MaxBarLength = 220.dp
private val MinBarLength = 4.dp

/** Depth bars, waiting blocks and the selected ticket share one height and one depth. */
internal val BlockHeight = 18.dp
internal val BlockDepth = 18.dp
internal val BarZ = 11.dp

/** Waiting blocks stand this far forward, with clear air between them and the bars' front faces. */
internal val ShelfZ = 60.dp

/** Below the row's centre, so a tag on top of a waiting block still clears the asks. */
private val ShelfTopY = ShelfRowY - 14.dp
internal val WaitingBlockY = ShelfTopY + BlockHeight / 2
internal val WaitingGap = 4.dp
internal const val WaitingSlots = 8
private val ShelfBackZ = ShelfZ - 16.dp
private val ShelfFrontZ = ShelfZ + 18.dp
private val ShelfThickness = 3.dp
private val ShelfWidth = StandWidth - 16.dp
internal val ShelfPlateSize = Dp3(ShelfWidth, ShelfThickness, ShelfFrontZ - ShelfBackZ)
internal val ShelfPlateCenter = Dp3(0.dp, ShelfTopY - ShelfThickness / 2, (ShelfBackZ + ShelfFrontZ) / 2)

/** The lip rises just above the plate: enough to read as an edge, too little to hide a block's width. */
internal val LipTopY = ShelfTopY + 4.dp
private val LipDepth = 3.dp
internal val LipSize = Dp3(ShelfWidth, LipTopY - (ShelfTopY - ShelfThickness), LipDepth)
internal val LipCenter = Dp3(0.dp, LipTopY - LipSize.y / 2, ShelfFrontZ + LipDepth / 2)
internal val ShelfLabelWidth = 180.dp
internal val ShelfLabelHeight = 46.dp

/** The label stands on the shelf's front edge, left of the waiting blocks, over the empty text column. */
internal val ShelfLabelAt = Dp3(-StandWidth / 2 + 6.dp + ShelfLabelWidth / 2, ShelfRowY, ShelfFrontZ + LipDepth + 1.dp)

/** The middle of the waiting blocks, where the auction happens. */
internal val BellAnchorAt = Dp3((BarStartX + StandWidth / 2) / 2, WaitingBlockY, ShelfZ)

internal val TagWidth = 48.dp
internal val TagHeight = 20.dp
private val TagGap = 3.dp

/** A waiting ticket's tag sits on top of it, clear of its neighbours on the shelf. */
internal val TagAboveTicket = Dp3(0.dp, BlockHeight / 2 + TagGap + TagHeight / 2, BlockDepth / 2)

/** Everywhere else the tag sits to the right, clear of the bids above the follow row. */
internal fun tagRightOf(width: Dp) = Dp3(width / 2 + TagGap + TagWidth / 2, 0.dp, BlockDepth / 2)

/** The left edge of the fill slot in the follow row: right of the status text, apart from live depth. */
internal val FillSlotX = 130.dp

/** How high a travelling ticket lifts off the shelf, and the depth it glides down at, in front of the rest. */
internal val TripLift = 16.dp
internal val TripLaneZ = 100.dp

internal val PlinthSize = Dp3(StandWidth, 8.dp, 120.dp)
internal val PlinthCenter = Dp3(0.dp, LadderBottom - 6.dp, 40.dp)
internal val TicketWidth = 86.dp
internal val TicketHeight = 104.dp
private val TicketGap = 6.dp
private val TicketRailY = -CanvasHeight / 2 + TicketHeight / 2
internal val TicketRailZ = 110.dp
private val BackZ = PlinthCenter.z - PlinthSize.z / 2

/** Front to back, from the plinths to the ticket rail. */
internal val LayoutDepth = TicketRailZ - BackZ

/** The canvas centre seen from the footprint's bottom centre: the ticket rail stands on the base. */
internal val CanvasCenterFromBase = Dp3(0.dp, CanvasHeight / 2, -(BackZ + TicketRailZ) / 2)

/** The ten tickets a viewer can follow: sellers S1 to S8, then the resting bids Bid6 and Bid8. */
internal val TicketIds = (1..8).toList() + listOf(106, 108)

internal fun standX(rule: Rule): Dp = when (rule) {
    Rule.KEEP_TRADING -> -StandCenterX
    Rule.PAUSE_AND_REOPEN -> StandCenterX
}

/** Slot 0 is the best price on each side, next to the shelf row. */
internal fun askRowY(slot: Int): Dp = ShelfRowY + ShelfRowHeight / 2 + RowHeight * (slot + 0.5f)

internal fun bidRowY(slot: Int): Dp = ShelfRowY - ShelfRowHeight / 2 - RowHeight * (slot + 0.5f)

internal fun ticketX(index: Int): Dp = (TicketWidth + TicketGap) * (index - (TicketIds.size - 1) / 2f)

/** Depth bars, waiting blocks and tickets share one length per share. */
internal fun sharesLength(qty: Int): Dp = MaxBarLength * (qty.toFloat() / DEPTH_FULL_SCALE_SHARES)

internal fun barLength(qty: Int): Dp = sharesLength(qty).coerceAtLeast(MinBarLength)

/** The centre of each waiting block, in queue order: they line up from the bars' start, each as wide as its shares. */
internal fun waitingCenters(queued: List<QueuedShares>): List<Dp> {
    var left = BarStartX
    return queued.map { shares ->
        val width = sharesLength(shares.qty)
        (left + width / 2).also { left += width + WaitingGap }
    }
}

/** Where each panel rests on the canvas. Tags have no fixed place: they follow the selected order. */
internal fun homeOf(panel: PairPanel): Dp3? = when (panel) {
    is PairPanel.Header -> Dp3(standX(panel.rule), HeaderY, 0.dp)
    is PairPanel.Ladder -> Dp3(standX(panel.rule), LadderPanelY, 0.dp)
    is PairPanel.Tag -> null
    is PairPanel.Ticket -> Dp3(ticketX(TicketIds.indexOf(panel.orderId)), TicketRailY, TicketRailZ)
    PairPanel.ShelfLabel -> Dp3(standX(Rule.PAUSE_AND_REOPEN), 0.dp, 0.dp) + ShelfLabelAt
}
