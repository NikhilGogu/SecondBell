package phd.nikhil.secondbell.content.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan

private const val EPSILON = 1e-5f

class StageLayoutTest {
    @Test
    fun `the search card floats ahead of the viewer and faces them`() {
        val viewer = PlacementPose(StagePoint(1f, 1.6f, 2f), yawRadians = (PI / 2).toFloat())
        val card = cardAhead(viewer)
        assertEquals(1f - SEARCH_CARD_DISTANCE_M, card.position.x, EPSILON)
        assertEquals(1.6f - SEARCH_CARD_DROP_M, card.position.y, EPSILON)
        assertEquals(2f, card.position.z, EPSILON)
        assertEquals(viewer.yawRadians, card.yawRadians, EPSILON)
    }

    @Test
    fun `the control card stands clear of the left stand's front corner, turned to the viewer`() {
        val rig = PlacementPose(StagePoint(0.5f, 0.75f, -1f), yawRadians = 0.3f)
        val footprint = Footprint(widthM = 0.9f, depthM = 0.35f)
        val card = cardBeside(rig, footprint, cardHeightM = 0.2f, TABLE_CARD_TURN_RADIANS)

        val bottomRightCorner = rig.toLocal(card.toStage(StagePoint(CARD_WIDTH_M / 2, -0.1f, 0f)))
        assertEquals(-(footprint.widthM / 2 + CARD_GAP_M), bottomRightCorner.x, EPSILON)
        assertEquals(CARD_LIFT_M, bottomRightCorner.y, EPSILON)
        assertEquals(footprint.depthM / 2, bottomRightCorner.z, EPSILON)
        assertEquals(rig.yawRadians + TABLE_CARD_TURN_RADIANS, card.yawRadians, EPSILON)
    }

    @Test
    fun `the card turns towards a viewer over a table and stays square to a floating lesson`() {
        assertEquals(TABLE_CARD_TURN_RADIANS, cardTurn(PlacementStatus.Table("plane-1")), EPSILON)
        for (reason in FallbackReason.entries) {
            assertEquals(0f, cardTurn(PlacementStatus.Fallback(reason)), EPSILON)
        }
    }

    @Test
    fun `notes explain every fallback and stay quiet on a table`() {
        assertNull(placementNote(PlacementStatus.Table("plane-1")))
        assertNotNull(placementNote(PlacementStatus.Searching))
        for (reason in FallbackReason.entries) {
            val note = placementNote(PlacementStatus.Fallback(reason))
            assertTrue("$reason note: $note", note != null && "in front of you" in note && '—' !in note)
        }
    }

    @Test
    fun `searching again is offered only when a new search could find a table`() {
        assertTrue(canSearchAgain(PlacementStatus.Fallback(FallbackReason.TIMEOUT)))
        assertTrue(canSearchAgain(PlacementStatus.Fallback(FallbackReason.TABLE_REMOVED)))
        assertFalse(canSearchAgain(PlacementStatus.Fallback(FallbackReason.PERMISSION_DENIED)))
        assertFalse(canSearchAgain(PlacementStatus.Searching))
        assertFalse(canSearchAgain(PlacementStatus.Table("plane-1")))
    }

    @Test
    fun `local and Stage coordinates convert both ways`() {
        val pose = PlacementPose(StagePoint(0.5f, 0.75f, -1f), yawRadians = 0.3f)
        val local = StagePoint(0.2f, 0.1f, -0.4f)
        val roundTrip = pose.toLocal(pose.toStage(local))
        assertEquals(local.x, roundTrip.x, EPSILON)
        assertEquals(local.y, roundTrip.y, EPSILON)
        assertEquals(local.z, roundTrip.z, EPSILON)
    }

    @Test
    fun `the table cue sends the viewer down to the living room's coffee table`() {
        val viewer = PlacementPose(StagePoint(0f, 1.6f, 0f), yawRadians = 0f)
        val coffeeTable = PlacementPose(StagePoint(0.12f, 0.55f, -0.41f), yawRadians = -0.28f)
        assertEquals("Table found. Look down to see the lesson on it.", tableCue(viewer, coffeeTable))
    }

    @Test
    fun `the table cue names the side, measured from the viewer's own heading`() {
        val facingMinusX = PlacementPose(StagePoint(1f, 1.6f, 2f), yawRadians = (PI / 2).toFloat())
        val aheadAndRight = PlacementPose(StagePoint(0f, 0.75f, 1.2f), yawRadians = 0f)
        assertEquals("Table found. Look down and to the right to see the lesson on it.", tableCue(facingMinusX, aheadAndRight))

        val seated = PlacementPose(StagePoint(0f, 1f, 0f), yawRadians = 0f)
        val leftAtEyeLevel = PlacementPose(StagePoint(-0.9f, 0.9f, -1.5f), yawRadians = 0f)
        assertEquals("Table found. Look to the left to see the lesson on it.", tableCue(seated, leftAtEyeLevel))
    }

    @Test
    fun `the table cue names no direction for a lesson straight ahead`() {
        val seated = PlacementPose(StagePoint(0f, 1f, 0f), yawRadians = 0f)
        val ahead = PlacementPose(StagePoint(0f, 0.9f, -1.5f), yawRadians = 0f)
        assertEquals("Table found. The lesson stands on it, just ahead.", tableCue(seated, ahead))
    }

    @Test
    fun `the table cue shows its text more than twice as large as the card and stays inside the view`() {
        val cueMetresPerDp = CUE_WIDTH_M / CueLayoutWidth.value
        val cardMetresPerDp = CARD_WIDTH_M / ControlCardLayoutWidth.value
        assertTrue(cueMetresPerDp > 2 * cardMetresPerDp)
        // Ahead of the viewer at the search card's distance, the cue spans less than 40 degrees.
        val spanDegrees = Math.toDegrees(2 * atan(CUE_WIDTH_M / 2.0 / SEARCH_CARD_DISTANCE_M))
        assertTrue(spanDegrees < 40.0)
    }
}
