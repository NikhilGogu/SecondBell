package phd.nikhil.secondbell.content.placement

import android.util.Log
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.base.SemanticLabelType
import com.pico.spatial.sense.base.TrackingState
import com.pico.spatial.sense.plane.PlaneAnchor
import com.pico.spatial.sense.plane.PlaneOrientation
import com.pico.spatial.sense.plane.PlaneTrackingManager
import kotlin.math.atan2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import phd.nikhil.secondbell.content.stage.PlacementController
import phd.nikhil.secondbell.content.stage.StagePoint

private const val TAG = "TablePlacement"

/**
 * The Stage's placement controller, backed by PICO plane tracking. Start it only inside an open Stage once the
 * spatial data permission is settled, and call it on [scope]'s thread, the main thread for rememberCoroutineScope().
 * The viewer pose is the head in Stage space, looking toward -Z at yaw 0.
 */
fun createTablePlacementController(scope: CoroutineScope): PlacementController =
    TablePlacementController(
        feed = PlaneTrackingFeed(scope),
        scheduler = { delayMs, action ->
            val job = scope.launch {
                delay(delayMs)
                action()
            }
            AutoCloseable { job.cancel() }
        },
        log = { message -> Log.i(TAG, message) },
    )

/** Tracking calls back on its own thread, so each update hops onto [scope], where the controller runs. */
private class PlaneTrackingFeed(private val scope: CoroutineScope) : PlaneFeed {
    override fun open(onEvent: (PlaneEvent) -> Unit): AutoCloseable {
        val deliver = { event: PlaneEvent -> scope.launch { onEvent(event) } }
        val subscription = PlaneTrackingManager.subscribeAnchorUpdate { update ->
            update.toPlaneEvent()?.let(deliver)
        }
        val started = runCatching { PlaneTrackingManager.start() }.isSuccess &&
            PlaneTrackingManager.state != TrackingState.INVALID
        if (!started) deliver(PlaneEvent.Failed)
        return AutoCloseable {
            subscription.cancel()
            if (started) PlaneTrackingManager.stop()
        }
    }
}

private fun AnchorUpdate<PlaneAnchor>.toPlaneEvent(): PlaneEvent? =
    when (event) {
        AnchorUpdate.Event.ADDED, AnchorUpdate.Event.UPDATED, AnchorUpdate.Event.LOADED ->
            PlaneEvent.Seen(anchor.toDetectedPlane())
        AnchorUpdate.Event.REMOVED -> PlaneEvent.Removed(anchor.anchorUUID.toString())
        AnchorUpdate.Event.UNKNOWN -> null
    }

private fun PlaneAnchor.toDetectedPlane(): DetectedPlane {
    // The bounding box spans local X and the plane's other in-plane axis, so local X gives the table's heading
    // whichever of local Y or Z the SDK uses as the plane normal.
    val widthAxis = transform.quaternion.rotateVector(Vector3(1f, 0f, 0f))
    val center = transform.position
    return DetectedPlane(
        id = anchorUUID.toString(),
        isTable = semantics == SemanticLabelType.TABLE,
        // The emulator labels its table tops HORIZONTAL_DOWNWARD (and some ceilings upward), so any
        // horizontal TABLE plane counts as a surface to stand on.
        facesUp = planeOrientation != PlaneOrientation.VERTICAL,
        center = StagePoint(center.x, center.y, center.z),
        yawRadians = atan2(-widthAxis.z, widthAxis.x),
        widthM = boundingBoxSize.x,
        depthM = boundingBoxSize.y,
    )
}
