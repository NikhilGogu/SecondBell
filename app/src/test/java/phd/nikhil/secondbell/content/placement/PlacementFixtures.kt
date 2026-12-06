package phd.nikhil.secondbell.content.placement

import org.junit.Assert.assertEquals
import phd.nikhil.secondbell.content.stage.Footprint
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.content.stage.StagePoint

/** Eyes 1.6 m above the Stage origin, looking toward -Z. */
internal val VIEWER = PlacementPose(StagePoint(0f, 1.6f, 0f), yawRadians = 0f)

/** Needs 0.9 m by 0.4 m of tabletop once its margins are added. */
internal val FOOTPRINT = Footprint(widthM = 0.8f, depthM = 0.3f)

/** An upward table, one meter straight ahead of [VIEWER] unless moved. */
internal fun table(
    id: String,
    x: Float = 0f,
    z: Float = -1f,
    widthM: Float = 1.2f,
    depthM: Float = 1f,
    yawRadians: Float = 0f,
) = DetectedPlane(
    id = id,
    isTable = true,
    facesUp = true,
    center = StagePoint(x, 0.75f, z),
    yawRadians = yawRadians,
    widthM = widthM,
    depthM = depthM,
)

internal fun floorPlane(id: String) =
    table(id, widthM = 4f, depthM = 4f).copy(isTable = false, center = StagePoint(0f, 0f, -1f))

internal fun assertPoseEquals(expected: PlacementPose, actual: PlacementPose?) {
    val pose = checkNotNull(actual) { "Expected $expected but there was no pose" }
    val tolerance = 1e-5f
    assertEquals(expected.position.x, pose.position.x, tolerance)
    assertEquals(expected.position.y, pose.position.y, tolerance)
    assertEquals(expected.position.z, pose.position.z, tolerance)
    assertEquals(expected.yawRadians, pose.yawRadians, tolerance)
}
