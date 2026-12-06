package phd.nikhil.secondbell.content.placement

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import phd.nikhil.secondbell.content.stage.FallbackReason
import phd.nikhil.secondbell.content.stage.Footprint
import phd.nikhil.secondbell.content.stage.PlacementController
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.content.stage.PlacementStatus

/** How long a search may run once permission is granted before the lesson falls back. */
internal const val SEARCH_DEADLINE_MS = 5_000L

/** How long to keep listening after the first fitting table, so arrival order cannot choose between tables. */
internal const val SETTLE_MS = 1_000L

/** A change reported by plane tracking. */
internal sealed interface PlaneEvent {
    data class Seen(val plane: DetectedPlane) : PlaneEvent

    data class Removed(val planeId: String) : PlaneEvent

    data object Failed : PlaneEvent
}

/** Plane tracking for one search, delivering events on the controller's thread until the handle is closed. */
internal fun interface PlaneFeed {
    fun open(onEvent: (PlaneEvent) -> Unit): AutoCloseable
}

/** Runs an action once on the controller's thread after a delay, unless the handle is closed first. */
internal fun interface Scheduler {
    fun runAfter(delayMs: Long, action: () -> Unit): AutoCloseable
}

/**
 * Places the lesson on the nearest fitting table ahead of the viewer, or once in front of them when there is none.
 * A placement never moves by itself: it ignores head motion and later tables, and only [retry] searches again.
 * Head poses from [updateViewer] only decide where the lesson falls back to if its table disappears.
 * Call it, and deliver feed and scheduler callbacks, on a single thread.
 */
internal class TablePlacementController(
    private val feed: PlaneFeed,
    private val scheduler: Scheduler,
    private val log: (String) -> Unit = {},
) : PlacementController {
    private val mutableStatus = MutableStateFlow<PlacementStatus>(PlacementStatus.Searching)
    private val mutablePose = MutableStateFlow<PlacementPose?>(null)
    override val status: StateFlow<PlacementStatus> = mutableStatus.asStateFlow()
    override val pose: StateFlow<PlacementPose?> = mutablePose.asStateFlow()

    private var request: Request? = null
    private var search: Search? = null

    override fun start(permissionGranted: Boolean, footprint: Footprint, viewer: PlacementPose) {
        request = Request(permissionGranted, footprint)
        retry(viewer)
    }

    override fun retry(viewer: PlacementPose) {
        val request = checkNotNull(request) { "Call start before retry" }
        dispose()
        if (request.permissionGranted) {
            publish(PlacementStatus.Searching, pose = null)
            Search(request.footprint, viewer).also { search = it }.begin()
        } else {
            fallBack(viewer, FallbackReason.PERMISSION_DENIED)
        }
    }

    override fun updateViewer(viewer: PlacementPose) {
        search?.latestViewer = viewer
    }

    override fun dispose() {
        search?.end()
        search = null
    }

    private fun fallBack(viewer: PlacementPose, reason: FallbackReason) {
        dispose()
        val pose = fallbackPose(viewer)
        log("Fallback ($reason): base $pose")
        publish(PlacementStatus.Fallback(reason), pose)
    }

    private fun publish(status: PlacementStatus, pose: PlacementPose?) {
        mutablePose.value = pose
        mutableStatus.value = status
    }

    private class Request(val permissionGranted: Boolean, val footprint: Footprint)

    /** One search, judging tables from [viewer]. Its callbacks fall silent once it is disposed or replaced. */
    private inner class Search(private val footprint: Footprint, private val viewer: PlacementPose) {
        /** The viewer's newest reported pose; the fallback for a lost table stands in front of it. */
        var latestViewer = viewer

        private val planes = mutableMapOf<String, DetectedPlane>()
        private var lockedPlaneId: String? = null
        private var tracking: AutoCloseable? = null
        private var deadline: AutoCloseable? = null
        private var settling: AutoCloseable? = null

        fun begin() {
            tracking = feed.open { event -> ifCurrent { onEvent(event) } }
            deadline = scheduler.runAfter(SEARCH_DEADLINE_MS) { ifCurrent(::onDeadline) }
        }

        fun end() {
            tracking?.close()
            cancelTimers()
        }

        private inline fun ifCurrent(action: () -> Unit) {
            if (search === this) action()
        }

        private fun onEvent(event: PlaneEvent) {
            val lockedId = lockedPlaneId
            if (lockedId != null) {
                // A locked lesson ignores updates and other tables, and leaves only when its own table goes.
                if (event is PlaneEvent.Removed && event.planeId == lockedId) {
                    fallBack(latestViewer, FallbackReason.TABLE_REMOVED)
                }
                return
            }
            when (event) {
                is PlaneEvent.Seen -> onSeen(event.plane)
                is PlaneEvent.Removed -> planes.remove(event.planeId)
                PlaneEvent.Failed -> fallBack(viewer, FallbackReason.TRACKING_FAILED)
            }
        }

        private fun onSeen(plane: DetectedPlane) {
            planes[plane.id] = plane
            if (settling == null && fitOnTable(plane, footprint, viewer) != null) {
                settling = scheduler.runAfter(SETTLE_MS) { ifCurrent(::onSettled) }
            }
        }

        private fun onSettled() {
            settling = null
            chooseTable(planes.values, footprint, viewer)?.let(::lock)
        }

        private fun onDeadline() {
            val table = chooseTable(planes.values, footprint, viewer)
            if (table != null) lock(table) else fallBack(viewer, FallbackReason.TIMEOUT)
        }

        private fun lock(table: TableFit) {
            cancelTimers()
            val plane = table.plane
            lockedPlaneId = plane.id
            log("Table ${plane.id}: ${plane.widthM} x ${plane.depthM} m at ${plane.center}, yaw ${plane.yawRadians}; base ${table.pose}")
            publish(PlacementStatus.Table(plane.id), table.pose)
        }

        private fun cancelTimers() {
            deadline?.close()
            settling?.close()
        }
    }
}
