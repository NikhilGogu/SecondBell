package phd.nikhil.secondbell.content.stage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

private const val EPSILON = 1e-5f

/** Where the emulator's living room table put the lesson: 0.41 m ahead, at coffee table height. */
private val CoffeeTableLesson = StagePoint(0.12f, 0.55f, -0.41f)

class StageViewerTest {
    @Test
    fun `an upright head's heading is its yaw`() {
        for (degrees in listOf(0.0, 30.0, 90.0, 179.0, -45.0)) {
            val yaw = Math.toRadians(degrees).toFloat()
            assertEquals(yaw, headTurnedBy(yawQuat(yaw)).viewer.yawRadians, EPSILON)
        }
    }

    @Test
    fun `looking down tilts the gaze but does not change the heading`() {
        val yaw = Math.toRadians(40.0).toFloat()
        val pitch = Math.toRadians(-30.0).toFloat()
        val head = headTurnedBy(yawQuat(yaw) * pitchQuat(pitch))
        assertEquals(yaw, head.viewer.yawRadians, EPSILON)
        assertEquals(sin(pitch), head.gaze.y, EPSILON)
    }

    @Test
    fun `seated and standing heads are usable`() {
        assertTrue(headTurnedBy(Identity, eyeHeight = 1.15f).isUsable())
        assertTrue(headTurnedBy(Identity, eyeHeight = 1.75f).isUsable())
    }

    @Test
    fun `an unready tracker's zero height is refused, so a fallback cannot sink under the floor`() {
        assertFalse(headTurnedBy(Identity, eyeHeight = 0f).isUsable())
        assertFalse(headTurnedBy(Identity, eyeHeight = 3f).isUsable())
    }

    @Test
    fun `a sample with any value that is not finite is refused`() {
        assertFalse(headTurnedBy(Identity).copy(eyes = StagePoint(Float.NaN, 1.6f, 0f)).isUsable())
        assertFalse(headTurnedBy(Identity, eyeHeight = Float.POSITIVE_INFINITY).isUsable())
        assertFalse(headTurnedBy(Q(Float.NaN, 0f, 0f, 1f)).isUsable())
    }

    @Test
    fun `a lesson on a low table is out of view straight ahead and in view once the viewer looks down`() {
        assertFalse(headTurnedBy(Identity).sees(CoffeeTableLesson))
        assertTrue(headTurnedBy(pitchQuat(Math.toRadians(-60.0).toFloat())).sees(CoffeeTableLesson))
    }

    @Test
    fun `looking down the wrong side does not count as seeing the lesson`() {
        val downAndAway = yawQuat(Math.toRadians(90.0).toFloat()) * pitchQuat(Math.toRadians(-60.0).toFloat())
        assertFalse(headTurnedBy(downAndAway).sees(CoffeeTableLesson))
    }
}

/** A head at the Stage origin with its eyes [eyeHeight] up, turned by [rotation]. */
private fun headTurnedBy(rotation: Q, eyeHeight: Float = 1.6f) =
    HeadPose(StagePoint(0f, eyeHeight, 0f), gazeDirection(rotation.x, rotation.y, rotation.z, rotation.w))

private data class Q(val x: Float, val y: Float, val z: Float, val w: Float) {
    operator fun times(o: Q) = Q(
        x = w * o.x + x * o.w + y * o.z - z * o.y,
        y = w * o.y - x * o.z + y * o.w + z * o.x,
        z = w * o.z + x * o.y - y * o.x + z * o.w,
        w = w * o.w - x * o.x - y * o.y - z * o.z,
    )
}

private val Identity = Q(0f, 0f, 0f, 1f)

private fun yawQuat(radians: Float) = Q(0f, sin(radians / 2), 0f, cos(radians / 2))

private fun pitchQuat(radians: Float) = Q(sin(radians / 2), 0f, 0f, cos(radians / 2))
