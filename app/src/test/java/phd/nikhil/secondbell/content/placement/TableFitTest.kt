package phd.nikhil.secondbell.content.placement

import kotlin.math.PI
import kotlin.math.atan2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import phd.nikhil.secondbell.content.stage.Footprint
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.content.stage.StagePoint

class TableFitTest {

    private val quarterTurn = (PI / 2).toFloat()

    /** The paired exchanges at table size: 0.64 m wide and 0.09 m from plinth to ticket rail. */
    private val pair = Footprint(widthM = 0.64f, depthM = 0.09f)

    @Test
    fun `the lesson stands centred just above the table, facing the viewer`() {
        val fit = fitOnTable(table("desk", x = 0.4f, z = -1.2f), FOOTPRINT, VIEWER)

        assertPoseEquals(PlacementPose(StagePoint(0.4f, 0.76f, -1.2f), atan2(-0.4f, 1.2f)), fit?.pose)
    }

    @Test
    fun `a narrow table turned a quarter turn holds the footprint along its length`() {
        val bench = table("bench", widthM = 0.5f, depthM = 1f, yawRadians = quarterTurn)

        assertEquals(0f, fitOnTable(bench, FOOTPRINT, VIEWER)!!.pose.yawRadians, 1e-6f)
        assertNull(fitOnTable(bench.copy(yawRadians = 0f), FOOTPRINT, VIEWER))
    }

    @Test
    fun `a turned square table still lets the lesson face the viewer`() {
        val square = table("square", widthM = 1f, depthM = 1f, yawRadians = degrees(30))

        assertEquals(0f, fitOnTable(square, FOOTPRINT, VIEWER)!!.pose.yawRadians, 1e-6f)
    }

    @Test
    fun `a turned desk squares the lesson to its edge when facing the viewer would overhang`() {
        val desk = table("desk", widthM = 1.2f, depthM = 0.6f, yawRadians = degrees(30))

        assertEquals(degrees(30), fitOnTable(desk, FOOTPRINT, VIEWER)!!.pose.yawRadians, 1e-6f)
    }

    @Test
    fun `a table turned 46 degrees off its long edge still holds the pair along it`() {
        // Facing the viewer turns the pair diagonally across the table, and squaring it to the nearer edge puts
        // its width across the table's depth: both overhang.
        val coffeeTable = table("coffee table", widthM = 0.79f, depthM = 0.48f, yawRadians = degrees(-46))

        assertEquals(degrees(-46), fitOnTable(coffeeTable, pair, VIEWER)!!.pose.yawRadians, 1e-6f)
    }

    @Test
    fun `when both edge alignments fit, the one nearer to facing the viewer wins`() {
        val square = table("square", widthM = 0.92f, depthM = 0.92f, yawRadians = degrees(40))

        assertEquals(degrees(40), fitOnTable(square, FOOTPRINT, VIEWER)!!.pose.yawRadians, 1e-6f)
    }

    @Test
    fun `a table that holds the pair only when turned well away from the viewer is not used`() {
        // Squared to the long edge, the pair would face 65 degrees away from the viewer.
        val coffeeTable = table("coffee table", widthM = 0.79f, depthM = 0.48f, yawRadians = degrees(-65))

        assertNull(fitOnTable(coffeeTable, pair, VIEWER))
    }

    @Test
    fun `an undersized table is never used`() {
        assertNull(fitOnTable(table("nightstand", widthM = 0.5f, depthM = 0.4f), FOOTPRINT, VIEWER))
        assertNull(fitOnTable(table("shelf", widthM = 0.85f, depthM = 1f), FOOTPRINT, VIEWER))
    }

    @Test
    fun `floors and table undersides are never tables`() {
        assertNull(fitOnTable(floorPlane("floor"), FOOTPRINT, VIEWER))
        assertNull(fitOnTable(table("underside").copy(facesUp = false), FOOTPRINT, VIEWER))
    }

    @Test
    fun `only tables near and ahead of the viewer count`() {
        assertNull(fitOnTable(table("behind", z = 1f), FOOTPRINT, VIEWER))
        assertNull(fitOnTable(table("beside", x = -1f, z = -0.3f), FOOTPRINT, VIEWER))
        assertNull(fitOnTable(table("across the room", z = -3.5f), FOOTPRINT, VIEWER))
    }

    @Test
    fun `the nearest fitting table wins and equal distances go to the lower id`() {
        val near = table("near", z = -1f)
        val largerButFarther = table("far", z = -1.8f, widthM = 3f, depthM = 2f)
        assertEquals("near", chooseTable(listOf(largerButFarther, near), FOOTPRINT, VIEWER)?.plane?.id)

        val left = table("b", x = -0.5f)
        val right = table("a", x = 0.5f)
        assertEquals("a", chooseTable(listOf(left, right), FOOTPRINT, VIEWER)?.plane?.id)
        assertEquals("a", chooseTable(listOf(right, left), FOOTPRINT, VIEWER)?.plane?.id)
    }

    @Test
    fun `the fallback stands upright ahead of the viewer, a little below their eyes, facing them`() {
        assertPoseEquals(PlacementPose(StagePoint(0f, 1.1f, -1.2f), 0f), fallbackPose(VIEWER))

        val lookingLeft = PlacementPose(StagePoint(1f, 1.2f, 2f), yawRadians = quarterTurn)
        assertPoseEquals(PlacementPose(StagePoint(-0.2f, 0.7f, 2f), quarterTurn), fallbackPose(lookingLeft))
    }

    private fun degrees(value: Int) = (value * PI / 180).toFloat()
}
