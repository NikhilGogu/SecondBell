package phd.nikhil.secondbell.content.pair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.BookSnapshot
import phd.nikhil.secondbell.content.Lesson
import phd.nikhil.secondbell.content.LessonRuns
import phd.nikhil.secondbell.content.projectBook
import kotlin.math.abs

class SelectedTicketTest {

    private val buyersReturn = LessonRuns(Lesson.BuyersComeBack)
    private val nobodyReturns = LessonRuns(Lesson.NobodyComesBack)

    @Test
    fun `S6 waits on the pause shelf until the reopening, then sits in the fill slot`() {
        val waiting = ticketPose(buyersReturn.pauseAt(7_999), S6, trip = null, tripProgress = 1f)
        val filled = ticketPose(buyersReturn.pauseAt(8_000), S6, trip = null, tripProgress = 1f)

        assertEquals(ShelfZ, waiting?.center?.z)
        assertEquals(WaitingBlockY, waiting?.center?.y)
        assertEquals(filledPose(filledQty = 200), filled)
    }

    @Test
    fun `a live reopening sends S6 from where it waited to where it lands`() {
        val atReopening = buyersReturn.pauseAt(8_000)
        val trip = checkNotNull(buyersReturn.pauseTrip(atMs = 8_000, showingStartMs = 0))

        assertEquals(ticketPose(buyersReturn.pauseAt(7_999), S6, trip = null, tripProgress = 1f), trip.from)
        assertEquals(ticketPose(atReopening, S6, trip = null, tripProgress = 1f), trip.to)
        assertEquals(trip.from, ticketPose(atReopening, S6, trip, tripProgress = 0f))
        assertEquals(trip.to, ticketPose(atReopening, S6, trip, tripProgress = 1f))
    }

    @Test
    fun `the continuous stand fills S6 on arrival and never travels`() {
        for (atMs in listOf(3_000L, 8_000L)) {
            val book = projectBook(buyersReturn.orders, buyersReturn.keep, atMs)
            assertNull(liveFillTrip(buyersReturn.orders, buyersReturn.keep, book, S6, showingStartMs = 0))
            assertEquals(filledPose(filledQty = 200), ticketPose(book, S6, trip = null, tripProgress = 1f))
        }
    }

    @Test
    fun `no trip before the reopening or for a showing that began at it`() {
        assertNull(buyersReturn.pauseTrip(atMs = 7_999, showingStartMs = 0))
        assertNull("fresh mount or new selection", buyersReturn.pauseTrip(atMs = 8_000, showingStartMs = 8_000))
    }

    @Test
    fun `a resting order is tagged on its bar and never travels into a fill`() {
        val filledAtAuction = nobodyReturns.pauseAt(8_000)
        assertTrue(filledAtAuction.progress.getValue(BID6).hasFilledAndLeft)
        assertNull(liveFillTrip(nobodyReturns.orders, nobodyReturns.pause, filledAtAuction, BID6, showingStartMs = 0))

        val stillResting = buyersReturn.pauseAt(8_000)
        assertNull(ticketPose(stillResting, BID6, trip = null, tripProgress = 1f))
        assertNotNull(restingTagAt(stillResting, BID6))
    }

    @Test
    fun `the trip clears the lip and shelf before it drops and passes the bids in front of them`() {
        val trip = checkNotNull(buyersReturn.pauseTrip(atMs = 8_000, showingStartMs = 0))
        val bidsTop = bidRowY(0) + BlockHeight / 2
        val bidsBottom = bidRowY(BidRows - 1) - BlockHeight / 2
        val bids = Box(Dp3(BarStartX, (bidsTop + bidsBottom) / 2, BarZ), Dp3(StandWidth, bidsTop - bidsBottom, BlockDepth))

        for (step in 0..200) {
            val pose = trip.poseAt(step / 200f)
            val ticket = Box(pose.center, Dp3(pose.width, BlockHeight, BlockDepth))
            assertFalse("lip at step $step", ticket.crosses(Box(LipCenter, LipSize)))
            assertFalse("shelf at step $step", ticket.crosses(Box(ShelfPlateCenter, ShelfPlateSize)))
            assertFalse("bids at step $step", ticket.crosses(bids))
        }
        assertEquals(TripLaneZ.value, (0..100).maxOf { trip.poseAt(it / 100f).center.z.value }, 0.5f)
    }

    @Test
    fun `the tag rides on top of the waiting ticket and beside the filled one`() {
        val trip = checkNotNull(buyersReturn.pauseTrip(atMs = 8_000, showingStartMs = 0))
        val start = trip.poseAt(0f)
        val end = trip.poseAt(1f)

        assertEquals(start.center.x, start.tagAt.x)
        assertTrue(start.tagAt.y > start.center.y)
        assertEquals(end.center.y, end.tagAt.y)
        assertTrue(end.tagAt.x > end.center.x)
    }

    @Test
    fun `a rewind starts a new showing and playing on does not`() {
        val showing = Showing(startMs = 8_000)
        showing.observe(8_000)
        assertEquals(8_000L, showing.startMs)

        showing.observe(0)
        showing.observe(4_000)
        showing.observe(8_000)
        assertEquals(0L, showing.startMs)
        assertNotNull(buyersReturn.pauseTrip(atMs = 8_000, showingStartMs = showing.startMs))
    }

    private fun LessonRuns.pauseAt(atMs: Long): BookSnapshot = projectBook(orders, pause, atMs)

    private fun LessonRuns.pauseTrip(atMs: Long, showingStartMs: Long): FillTrip? =
        liveFillTrip(orders, pause, pauseAt(atMs), S6, showingStartMs)

    /** An axis-aligned box. The stand's parts span its width, so only height and depth decide a crossing. */
    private class Box(val center: Dp3, val size: Dp3) {
        fun crosses(other: Box): Boolean =
            abs((center.y - other.center.y).value) < ((size.y + other.size.y) / 2).value &&
                abs((center.z - other.center.z).value) < ((size.z + other.size.z) / 2).value
    }

    private companion object {
        const val S6 = 6
        const val BID6 = 106
    }
}
