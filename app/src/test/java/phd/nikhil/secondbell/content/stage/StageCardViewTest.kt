package phd.nikhil.secondbell.content.stage

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.pair.CanvasHeight
import phd.nikhil.secondbell.content.pair.CanvasWidth
import phd.nikhil.secondbell.content.pair.EXCHANGE_PAIR_FOOTPRINT
import phd.nikhil.secondbell.content.pair.TicketHeight
import phd.nikhil.secondbell.content.placement.fallbackPose
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** The emulator's default capture reaches about 33 degrees either side of the gaze; 31 keeps clear of its edges. */
private val DefaultViewHalfAngle = Math.toRadians(31.0).toFloat()

/** Taller than the card grows at any step of the lesson, fallback note included. */
private const val TALLEST_CARD_M = 0.3f

private val PairMetersPerDp = EXCHANGE_PAIR_FOOTPRINT.widthM / CanvasWidth.value
private val PairHeightM = CanvasHeight.value * PairMetersPerDp
private val TicketRowHeightM = TicketHeight.value * PairMetersPerDp

/** Where the table search began in the emulator's living room, and the pose the lesson took on its coffee table. */
private val LivingRoomViewer = PlacementPose(StagePoint(0f, 1.65f, 0f), yawRadians = 0f)
private val CoffeeTable = PlacementPose(StagePoint(0.12f, 0.55f, -0.41f), yawRadians = -0.28f)

private val Floating = PlacementStatus.Fallback(FallbackReason.TIMEOUT)

/** The control card seen from the viewer the lesson was placed for: never in front of or behind the pair. */
class StageCardViewTest {
    @Test
    fun `beside a floating lesson the card stays clear of the tickets and the books`() {
        assertCardInTheClear(DefaultViewer, rig = fallbackPose(DefaultViewer), Floating)
    }

    @Test
    fun `beside a lesson on the living room's coffee table the card stays clear of the tickets and the books`() {
        assertCardInTheClear(LivingRoomViewer, rig = CoffeeTable, PlacementStatus.Table("coffee-table"))
    }

    @Test
    fun `a floating lesson and its card fit the default field of view`() {
        val rig = fallbackPose(DefaultViewer)
        val view = (cardCorners(rig, Floating) + pairCorners(rig)).seenFrom(DefaultViewer)
        assertTrue("$view", view.within(DefaultViewHalfAngle))
    }

    private fun assertCardInTheClear(viewer: PlacementPose, rig: PlacementPose, status: PlacementStatus) {
        val card = cardCorners(rig, status).seenFrom(viewer)
        val tickets = ticketRowCorners(rig).seenFrom(viewer)
        val pair = pairCorners(rig).seenFrom(viewer)
        assertFalse("card $card, tickets $tickets", card.overlaps(tickets))
        assertFalse("card $card, pair $pair", card.overlaps(pair))
    }
}

/** A part of the view, as angles in radians off the viewer's heading: to the right and upwards. */
private data class ViewBounds(val left: Float, val right: Float, val bottom: Float, val top: Float) {
    fun overlaps(other: ViewBounds): Boolean =
        left < other.right && other.left < right && bottom < other.top && other.bottom < top

    fun within(halfAngle: Float): Boolean = listOf(left, right, bottom, top).all { abs(it) <= halfAngle }
}

/** The smallest part of [viewer]'s view that holds all these points. */
private fun List<StagePoint>.seenFrom(viewer: PlacementPose): ViewBounds {
    val local = map(viewer::toLocal)
    val rightwards = local.map { atan2(it.x, -it.z) }
    val upwards = local.map { atan2(it.y, hypot(it.x, it.z)) }
    return ViewBounds(rightwards.min(), rightwards.max(), upwards.min(), upwards.max())
}

/** The corners of the card beside the lesson at [rig], as tall as it ever grows. */
private fun cardCorners(rig: PlacementPose, status: PlacementStatus): List<StagePoint> {
    val card = cardBeside(rig, EXCHANGE_PAIR_FOOTPRINT, TALLEST_CARD_M, cardTurn(status))
    val halfWidth = CARD_WIDTH_M / 2
    val halfHeight = TALLEST_CARD_M / 2
    return boxCorners(card, -halfWidth..halfWidth, -halfHeight..halfHeight, 0f..0f)
}

/** The pair at [rig]: from its base to the tops of the books, and from the plinths' back to the ticket rail. */
private fun pairCorners(rig: PlacementPose): List<StagePoint> {
    val (width, depth) = EXCHANGE_PAIR_FOOTPRINT
    return boxCorners(rig, -width / 2..width / 2, 0f..PairHeightM, -depth / 2..depth / 2)
}

/** The row of tickets standing on the front edge of the footprint at [rig]. */
private fun ticketRowCorners(rig: PlacementPose): List<StagePoint> {
    val (width, depth) = EXCHANGE_PAIR_FOOTPRINT
    return boxCorners(rig, -width / 2..width / 2, 0f..TicketRowHeightM, depth / 2..depth / 2)
}

/** The corners, in Stage space, of the box spanning [xs], [ys] and [zs] in [pose]'s own frame. */
private fun boxCorners(
    pose: PlacementPose,
    xs: ClosedFloatingPointRange<Float>,
    ys: ClosedFloatingPointRange<Float>,
    zs: ClosedFloatingPointRange<Float>,
): List<StagePoint> = buildList {
    for (x in listOf(xs.start, xs.endInclusive)) {
        for (y in listOf(ys.start, ys.endInclusive)) {
            for (z in listOf(zs.start, zs.endInclusive)) add(pose.toStage(StagePoint(x, y, z)))
        }
    }
}
