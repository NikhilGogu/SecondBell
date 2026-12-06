package phd.nikhil.secondbell.content.pair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.content.stage.StagePoint
import kotlin.math.PI

private const val TABLE_SCALE = 0.7f

class StageExchangePairTest {

    private val onTable = PlacementPose(StagePoint(0.3f, 0.74f, -1.2f), yawRadians = (PI / 2).toFloat())

    @Test
    fun `with no placement the pair is parked far below the floor`() {
        val root = RootPose.onStage(pose = null, scale = TABLE_SCALE)

        assertEquals(RootPose.Parked, root)
        assertTrue(root.y <= -100f)
    }

    @Test
    fun `a placed pair stands on its pose, turned to face the viewer, at table size`() {
        val root = RootPose.onStage(onTable, scale = TABLE_SCALE)

        assertEquals(0.3f, root.x, 1e-6f)
        assertEquals(0.74f, root.y, 1e-6f)
        assertEquals(-1.2f, root.z, 1e-6f)
        assertEquals(90f, root.yawDegrees, 1e-4f)
        assertEquals(TABLE_SCALE, root.scale)
    }

    @Test
    fun `tickets can be inspected only while the pair stands somewhere`() {
        assertFalse(canInspectOnStage(canInspect = true, placement = null))
        assertTrue(canInspectOnStage(canInspect = true, placement = onTable))
        assertFalse(canInspectOnStage(canInspect = false, placement = onTable))
    }
}
