package phd.nikhil.secondbell.content.stage

import kotlinx.coroutines.flow.StateFlow

/** A point in Stage space, in meters: +X right, +Y up, +Z toward the viewer, origin at the user's feet. */
data class StagePoint(val x: Float, val y: Float, val z: Float)

/** Where the lesson stands: the bottom centre of its footprint, and the yaw that turns its front to the viewer. */
data class PlacementPose(val position: StagePoint, val yawRadians: Float)

/** The surface area the paired exchanges need, bottom-centred, in meters. */
data class Footprint(val widthM: Float, val depthM: Float)

enum class FallbackReason { PERMISSION_DENIED, TRACKING_FAILED, TIMEOUT, TABLE_REMOVED }

sealed interface PlacementStatus {
    data object Searching : PlacementStatus
    data class Table(val planeId: String) : PlacementStatus
    data class Fallback(val reason: FallbackReason) : PlacementStatus
}

/** Finds one stable place for the lesson inside an open Stage. */
interface PlacementController {
    val status: StateFlow<PlacementStatus>

    /** Null while searching, then the locked pose. The pose never follows the head. */
    val pose: StateFlow<PlacementPose?>

    fun start(permissionGranted: Boolean, footprint: Footprint, viewer: PlacementPose)

    fun retry(viewer: PlacementPose)

    /** The latest validated viewer pose; a fallback after the locked table disappears stands in front of it. */
    fun updateViewer(viewer: PlacementPose)

    fun dispose()
}

/** The surface that currently drives lesson playback. Only one drives at a time. */
enum class LessonSurface { HOME_VOLUME, STAGE }
