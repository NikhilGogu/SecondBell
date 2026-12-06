package phd.nikhil.secondbell.content.placement

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import phd.nikhil.secondbell.content.stage.Footprint
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.content.stage.StagePoint

/** Clear space kept around the footprint on every side, so the rig never overhangs an edge. */
private const val EDGE_MARGIN_M = 0.05f

/** Lift above the detected surface, so tracking noise cannot sink the base into the table. */
private const val SURFACE_CLEARANCE_M = 0.01f

/** Farther tables would leave the lesson too small to read from where the viewer stands. */
private const val MAX_TABLE_DISTANCE_M = 3f

/** The cosine of 60 degrees: a table farther off the viewer's heading is beside them, not in front. */
private const val MIN_AHEAD_COSINE = 0.5f

/** The cosine of 60 degrees: a lesson turned farther from the viewer shows its panels too edge-on to read. */
private const val MIN_FACING_COSINE = 0.5f

/** Far enough that the whole pair and the control card beside it fit in the emulator's field of view. */
private const val FALLBACK_DISTANCE_M = 1.2f

/** The fallback base sits this far below eye level, like a tabletop the viewer looks slightly down on. */
private const val FALLBACK_DROP_M = 0.5f

private val QUARTER_TURN = (PI / 2).toFloat()

/**
 * A tracked plane, reduced to what table placement needs: a [widthM] by [depthM] rectangle centred on [center].
 * The width runs along the plane's local X axis, which [yawRadians] turns Stage +X onto about +Y.
 */
internal data class DetectedPlane(
    val id: String,
    val isTable: Boolean,
    val facesUp: Boolean,
    val center: StagePoint,
    val yawRadians: Float,
    val widthM: Float,
    val depthM: Float,
)

/** A table that holds the footprint, the pose the lesson takes on it, and its distance from the viewer. */
internal data class TableFit(val plane: DetectedPlane, val pose: PlacementPose, val distanceM: Float)

/**
 * The nearest table that fits, as judged by [fitOnTable]. Equally near tables go to the lower id, so the order
 * planes arrive in never decides.
 */
internal fun chooseTable(planes: Iterable<DetectedPlane>, footprint: Footprint, viewer: PlacementPose): TableFit? =
    planes.mapNotNull { fitOnTable(it, footprint, viewer) }
        .minWithOrNull(compareBy<TableFit> { it.distanceM }.thenBy { it.plane.id })

/**
 * Where the lesson stands on [plane], or null unless it is an upward table, near and ahead of the [viewer] (whose
 * yaw 0 looks toward -Z), with room for the footprint and its margin. The base is centred just above the surface
 * and faces the viewer or, when that would overhang, squares to the table's edges as nearly facing them as fits.
 */
internal fun fitOnTable(plane: DetectedPlane, footprint: Footprint, viewer: PlacementPose): TableFit? {
    if (!plane.isTable || !plane.facesUp) return null
    val dx = plane.center.x - viewer.position.x
    val dz = plane.center.z - viewer.position.z
    val distance = hypot(dx, dz)
    if (distance > MAX_TABLE_DISTANCE_M || !viewer.isAhead(dx, dz)) return null
    val facingViewer = atan2(-dx, -dz)
    val yaw = plane.yawsToTry(facingViewer).firstOrNull { footprint.fitsOn(plane, it) } ?: return null
    val base = plane.center.copy(y = plane.center.y + SURFACE_CLEARANCE_M)
    return TableFit(plane, PlacementPose(base, yaw), distance)
}

/** Upright, a comfortable step ahead of the [viewer] and a little below their eyes, facing them. */
internal fun fallbackPose(viewer: PlacementPose): PlacementPose {
    val eyes = viewer.position
    val ahead = StagePoint(
        x = eyes.x - sin(viewer.yawRadians) * FALLBACK_DISTANCE_M,
        y = eyes.y - FALLBACK_DROP_M,
        z = eyes.z - cos(viewer.yawRadians) * FALLBACK_DISTANCE_M,
    )
    return PlacementPose(ahead, viewer.yawRadians)
}

private fun PlacementPose.isAhead(dx: Float, dz: Float): Boolean {
    val alongHeading = -dx * sin(yawRadians) - dz * cos(yawRadians)
    return alongHeading >= hypot(dx, dz) * MIN_AHEAD_COSINE
}

/**
 * The yaws to try on this plane, nearest to [facing] first: [facing] itself, then the yaw square to the plane's
 * edges on either side of it, one for each way the footprint can line up with them. A square yaw too far from
 * [facing] for the lesson to be read is left out.
 */
private fun DetectedPlane.yawsToTry(facing: Float): List<Float> {
    val squareBelow = yawRadians + QUARTER_TURN * floor((facing - yawRadians) / QUARTER_TURN)
    val squares = listOf(squareBelow, squareBelow + QUARTER_TURN)
        .filter { cos(it - facing) >= MIN_FACING_COSINE }
        .sortedBy { abs(it - facing) }
    return listOf(facing) + squares
}

/**
 * Whether the footprint plus margin, centred on [plane] and turned to [yaw], stays inside the plane's bounds.
 * Turned by t against the table, half sides w and d reach w|cos t| + d|sin t| along the table's width and
 * w|sin t| + d|cos t| across it.
 */
private fun Footprint.fitsOn(plane: DetectedPlane, yaw: Float): Boolean {
    val turn = yaw - plane.yawRadians
    val cosTurn = abs(cos(turn))
    val sinTurn = abs(sin(turn))
    val halfWidth = widthM / 2 + EDGE_MARGIN_M
    val halfDepth = depthM / 2 + EDGE_MARGIN_M
    return halfWidth * cosTurn + halfDepth * sinTurn <= plane.widthM / 2 &&
        halfWidth * sinTurn + halfDepth * cosTurn <= plane.depthM / 2
}
