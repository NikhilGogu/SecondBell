package phd.nikhil.secondbell.content.pair

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.QueuedShares
import phd.nikhil.secondbell.market.Side

class PairLayoutTest {

    @Test
    fun `waiting blocks stand well in front of the bars`() {
        val barsFront = BarZ + BlockDepth / 2
        val blocksBack = ShelfZ - BlockDepth / 2

        assertTrue(blocksBack - barsFront >= 30.dp)
    }

    @Test
    fun `the shelf, its lip, label and tag fit between the asks and the bids`() {
        val asksBottom = askRowY(0) - BlockHeight / 2
        val bidsTop = bidRowY(0) + BlockHeight / 2
        val tagTop = WaitingBlockY + TagAboveTicket.y + TagHeight / 2

        assertTrue(tagTop <= asksBottom)
        assertTrue(LipCenter.y - LipSize.y / 2 >= bidsTop)
        assertTrue(ShelfLabelAt.y + ShelfLabelHeight / 2 <= asksBottom)
        assertTrue(ShelfLabelAt.y - ShelfLabelHeight / 2 >= bidsTop)
    }

    @Test
    fun `the lip hides less than a quarter of a waiting block`() {
        val blockBottom = WaitingBlockY - BlockHeight / 2

        assertTrue(LipTopY - blockBottom < BlockHeight / 4)
    }

    @Test
    fun `waiting blocks share the depth bars' length per share`() {
        val queued = listOf(QueuedShares(6, Side.SELL, 200), QueuedShares(7, Side.SELL, 200))
        val centers = waitingCenters(queued)

        assertEquals(barLength(200), sharesLength(200))
        assertEquals(BarStartX + sharesLength(200) / 2, centers[0])
        assertEquals((sharesLength(200) + WaitingGap).value, (centers[1] - centers[0]).value, 0.001f)
    }

    @Test
    fun `the ten ticket targets never overlap and stay on the canvas`() {
        val centers = TicketIds.indices.map(::ticketX)

        assertEquals(10, PairPanels.filterIsInstance<PairPanel.Ticket>().map(::homeOf).distinct().size)
        centers.zipWithNext { left, right -> assertTrue(right - left >= TicketWidth) }
        assertTrue(centers.last() + TicketWidth / 2 <= CanvasWidth / 2)
    }

    @Test
    fun `the footprint is the canvas at table size, standing on its base`() {
        val footprint = EXCHANGE_PAIR_FOOTPRINT

        assertEquals(0.80f, footprint.widthM, 0.01f)
        assertEquals(LayoutDepth / CanvasWidth, footprint.depthM / footprint.widthM, 1e-5f)
        assertEquals(CanvasHeight / 2, CanvasCenterFromBase.y)
        assertTrue(TripLaneZ + BlockDepth / 2 <= TicketRailZ)
    }

    @Test
    fun `the largest fill and its tag stay inside the stand`() {
        val largest = filledPose(filledQty = 300)

        assertTrue(largest.tagAt.x + TagWidth / 2 <= StandWidth / 2)
    }
}
