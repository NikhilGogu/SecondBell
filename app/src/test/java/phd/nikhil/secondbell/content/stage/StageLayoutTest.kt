package phd.nikhil.secondbell.content.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val EPSILON = 1e-5f

class StageLayoutTest {
    @Test
    fun `an upright head's heading is its yaw`() {
        for (degrees in listOf(0.0, 30.0, 90.0, 179.0, -45.0)) {
            val yaw = Math.toRadians(degrees).toFloat()
            val head = yawQuat(yaw)
            assertEquals(yaw, headingYaw(head.x, head.y, head.z, head.w), EPSILON)
        }
    }

    @Test
    fun `looking down does not change the heading`() {
        val yaw = Math.toRadians(40.0).toFloat()
        val head = yawQuat(yaw) * pitchQuat(Math.toRadians(-30.0).toFloat())
        assertEquals(yaw, headingYaw(head.x, head.y, head.z, head.w), EPSILON)
    }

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
        val card = cardBeside(rig, footprint, cardHeightM = 0.2f)

        val bottomRightCorner = rig.toLocal(card.toStage(StagePoint(CARD_WIDTH_M / 2, -0.1f, 0f)))
        assertEquals(-(footprint.widthM / 2 + CARD_GAP_M), bottomRightCorner.x, EPSILON)
        assertEquals(CARD_LIFT_M, bottomRightCorner.y, EPSILON)
        assertEquals(footprint.depthM / 2, bottomRightCorner.z, EPSILON)
        assertEquals(rig.yawRadians + CARD_TURN_RADIANS, card.yawRadians, EPSILON)
    }

    @Test
    fun `under a floating lesson the card hangs centred below the base, level with its front`() {
        val rig = PlacementPose(StagePoint(0.5f, 1.15f, -1f), yawRadians = -0.4f)
        val footprint = Footprint(widthM = 0.9f, depthM = 0.35f)
        val card = cardBelow(rig, footprint, cardHeightM = 0.2f)

        val topCentre = rig.toLocal(card.toStage(StagePoint(0f, 0.1f, 0f)))
        assertEquals(0f, topCentre.x, EPSILON)
        assertEquals(-CARD_LIFT_M, topCentre.y, EPSILON)
        assertEquals(footprint.depthM / 2, topCentre.z, EPSILON)
        assertEquals(rig.yawRadians, card.yawRadians, EPSILON)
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
}

private data class Q(val x: Float, val y: Float, val z: Float, val w: Float) {
    operator fun times(o: Q) = Q(
        x = w * o.x + x * o.w + y * o.z - z * o.y,
        y = w * o.y - x * o.z + y * o.w + z * o.x,
        z = w * o.z + x * o.y - y * o.x + z * o.w,
        w = w * o.w - x * o.x - y * o.y - z * o.z,
    )
}

private fun yawQuat(radians: Float) = Q(0f, sin(radians / 2), 0f, cos(radians / 2))

private fun pitchQuat(radians: Float) = Q(sin(radians / 2), 0f, 0f, cos(radians / 2))

/** The inverse of [toStage]: a Stage-space point in this pose's own frame. */
private fun PlacementPose.toLocal(point: StagePoint): StagePoint {
    val dx = point.x - position.x
    val dz = point.z - position.z
    val cosYaw = cos(yawRadians)
    val sinYaw = sin(yawRadians)
    return StagePoint(dx * cosYaw - dz * sinYaw, point.y - position.y, dx * sinYaw + dz * cosYaw)
}
