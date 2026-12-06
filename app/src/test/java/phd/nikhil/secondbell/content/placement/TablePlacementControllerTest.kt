package phd.nikhil.secondbell.content.placement

import kotlin.math.PI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import phd.nikhil.secondbell.content.stage.FallbackReason
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.content.stage.PlacementStatus
import phd.nikhil.secondbell.content.stage.StagePoint

/** Drives the controller with a hand-fed plane feed and a scheduler whose clock the test advances. */
class TablePlacementControllerTest {

    private val feed = FakePlaneFeed()
    private val scheduler = FakeScheduler()
    private val controller = TablePlacementController(feed, scheduler)

    private val quarterTurn = (PI / 2).toFloat()
    private val lookingLeft = VIEWER.copy(yawRadians = quarterTurn)

    /** A table one meter ahead of [lookingLeft]. */
    private val sideTable = table("side", x = -1f, z = 0f, yawRadians = quarterTurn)

    @Test
    fun `denied permission falls back in front without tracking`() {
        controller.start(permissionGranted = false, FOOTPRINT, VIEWER)

        assertEquals(PlacementStatus.Fallback(FallbackReason.PERMISSION_DENIED), controller.status.value)
        assertPoseEquals(fallbackPose(VIEWER), controller.pose.value)
        assertEquals(0, feed.openCount)
        assertEquals(0, scheduler.pendingCount)
    }

    @Test
    fun `shows nothing while searching, then locks the fitting table once settled`() {
        startSearch()
        feed.emit(PlaneEvent.Seen(table("desk")))

        assertEquals(PlacementStatus.Searching, controller.status.value)
        assertNull(controller.pose.value)

        scheduler.advanceBy(SETTLE_MS)
        assertEquals(PlacementStatus.Table("desk"), controller.status.value)
        assertPoseEquals(fitOnTable(table("desk"), FOOTPRINT, VIEWER)!!.pose, controller.pose.value)
        assertEquals(0, scheduler.pendingCount)
    }

    @Test
    fun `picks the same table whatever order or jitter the updates arrive with`() {
        val updates = listOf(
            table("far", z = -1.6f),
            table("near", z = -1f),
            table("near", x = 0.01f, z = -1.01f),
            table("far", x = -0.01f, z = -1.59f),
            floorPlane("floor"),
            table("nightstand", z = -0.6f, widthM = 0.4f, depthM = 0.4f),
        ).map { PlaneEvent.Seen(it) }

        for (order in listOf(updates, updates.reversed(), updates.shuffled(Random(7)))) {
            assertEquals(PlacementStatus.Table("near"), statusAfterSettling(order))
        }
    }

    @Test
    fun `a locked table ignores jitter, larger tables and tracking hiccups`() {
        startSearch()
        feed.emit(PlaneEvent.Seen(table("desk")))
        scheduler.advanceBy(SETTLE_MS)
        val locked = controller.pose.value

        feed.emit(PlaneEvent.Seen(table("desk", x = 0.02f, z = -1.03f, widthM = 1.3f)))
        feed.emit(PlaneEvent.Seen(table("banquet", z = -0.8f, widthM = 3f, depthM = 1.5f)))
        feed.emit(PlaneEvent.Failed)
        scheduler.advanceBy(SEARCH_DEADLINE_MS)

        assertEquals(PlacementStatus.Table("desk"), controller.status.value)
        assertEquals(locked, controller.pose.value)
    }

    @Test
    fun `times out in front when nothing fits, then stops tracking for good`() {
        startSearch()
        feed.emit(PlaneEvent.Seen(floorPlane("floor")))
        feed.emit(PlaneEvent.Seen(table("nightstand", widthM = 0.5f, depthM = 0.4f)))

        scheduler.advanceBy(SEARCH_DEADLINE_MS - 1)
        assertEquals(PlacementStatus.Searching, controller.status.value)
        scheduler.advanceBy(1)
        assertEquals(PlacementStatus.Fallback(FallbackReason.TIMEOUT), controller.status.value)
        assertPoseEquals(fallbackPose(VIEWER), controller.pose.value)
        assertEquals(1, feed.closeCount)

        feed.emit(PlaneEvent.Seen(table("desk")))
        scheduler.advanceBy(SETTLE_MS)
        assertEquals(PlacementStatus.Fallback(FallbackReason.TIMEOUT), controller.status.value)
    }

    @Test
    fun `a table still settling at the deadline is used rather than abandoned`() {
        startSearch()
        scheduler.advanceBy(SEARCH_DEADLINE_MS - 200)
        feed.emit(PlaneEvent.Seen(table("desk")))
        scheduler.advanceBy(200)

        assertEquals(PlacementStatus.Table("desk"), controller.status.value)
    }

    @Test
    fun `a candidate removed before settling is forgotten`() {
        startSearch()
        feed.emit(PlaneEvent.Seen(table("desk")))
        feed.emit(PlaneEvent.Removed("desk"))
        scheduler.advanceBy(SEARCH_DEADLINE_MS)

        assertEquals(PlacementStatus.Fallback(FallbackReason.TIMEOUT), controller.status.value)
    }

    @Test
    fun `losing the locked table falls back even when another table fits`() {
        startSearch()
        feed.emit(PlaneEvent.Seen(table("desk")))
        feed.emit(PlaneEvent.Seen(table("counter", z = -1.8f)))
        scheduler.advanceBy(SETTLE_MS)
        assertEquals(PlacementStatus.Table("desk"), controller.status.value)

        feed.emit(PlaneEvent.Removed("desk"))
        assertEquals(PlacementStatus.Fallback(FallbackReason.TABLE_REMOVED), controller.status.value)
        assertPoseEquals(fallbackPose(VIEWER), controller.pose.value)
        assertEquals(1, feed.closeCount)
    }

    @Test
    fun `losing the locked table falls back in front of where the viewer is now`() {
        startSearch()
        feed.emit(PlaneEvent.Seen(table("desk")))
        scheduler.advanceBy(SETTLE_MS)
        val steppedBack = PlacementPose(StagePoint(0.3f, 1.5f, 1f), yawRadians = 0.4f)
        controller.updateViewer(lookingLeft)
        controller.updateViewer(steppedBack)

        feed.emit(PlaneEvent.Removed("desk"))
        assertEquals(PlacementStatus.Fallback(FallbackReason.TABLE_REMOVED), controller.status.value)
        assertPoseEquals(fallbackPose(steppedBack), controller.pose.value)
    }

    @Test
    fun `head motion moves neither the search nor the locked lesson`() {
        startSearch()
        // Judged from this pose the desk would be behind the viewer, but a search keeps the pose it began from.
        controller.updateViewer(VIEWER.copy(yawRadians = PI.toFloat()))
        feed.emit(PlaneEvent.Seen(table("desk")))
        scheduler.advanceBy(SETTLE_MS)
        controller.updateViewer(lookingLeft)

        assertEquals(PlacementStatus.Table("desk"), controller.status.value)
        assertPoseEquals(fitOnTable(table("desk"), FOOTPRINT, VIEWER)!!.pose, controller.pose.value)
    }

    @Test
    fun `after a retry, a lost table falls back in front of the retry's viewer, not an older pose`() {
        startSearch()
        controller.updateViewer(PlacementPose(StagePoint(2f, 1.6f, 2f), yawRadians = 0f))
        controller.retry(lookingLeft)
        feed.emit(PlaneEvent.Seen(sideTable))
        scheduler.advanceBy(SETTLE_MS)

        feed.emit(PlaneEvent.Removed("side"))
        assertPoseEquals(fallbackPose(lookingLeft), controller.pose.value)
    }

    @Test
    fun `a tracking failure falls back in front`() {
        startSearch()
        feed.emit(PlaneEvent.Failed)

        assertEquals(PlacementStatus.Fallback(FallbackReason.TRACKING_FAILED), controller.status.value)
        assertPoseEquals(fallbackPose(VIEWER), controller.pose.value)
        assertEquals(1, feed.closeCount)
        assertEquals(0, scheduler.pendingCount)
    }

    @Test
    fun `retry starts a fresh search from the viewer's new pose`() {
        startSearch()
        scheduler.advanceBy(SEARCH_DEADLINE_MS)

        controller.retry(lookingLeft)
        assertEquals(PlacementStatus.Searching, controller.status.value)
        assertNull(controller.pose.value)
        assertEquals(2, feed.openCount)

        feed.emit(PlaneEvent.Seen(sideTable))
        scheduler.advanceBy(SETTLE_MS)
        assertEquals(PlacementStatus.Table("side"), controller.status.value)
    }

    @Test
    fun `late callbacks from replaced or disposed searches are ignored`() {
        startSearch()
        val replacedSearch = feed.listeners.last()
        controller.retry(VIEWER)
        replacedSearch(PlaneEvent.Seen(table("desk")))
        replacedSearch(PlaneEvent.Failed)
        scheduler.advanceBy(SETTLE_MS)
        assertEquals(PlacementStatus.Searching, controller.status.value)

        controller.dispose()
        feed.emit(PlaneEvent.Seen(table("desk")))
        scheduler.advanceBy(SEARCH_DEADLINE_MS)
        assertEquals(PlacementStatus.Searching, controller.status.value)
        assertEquals(2, feed.closeCount)
        assertEquals(0, scheduler.pendingCount)
    }

    private fun startSearch() = controller.start(permissionGranted = true, FOOTPRINT, VIEWER)

    private fun statusAfterSettling(updates: List<PlaneEvent>): PlacementStatus {
        val tracking = FakePlaneFeed()
        val clock = FakeScheduler()
        val fresh = TablePlacementController(tracking, clock)
        fresh.start(permissionGranted = true, FOOTPRINT, VIEWER)
        updates.forEach { tracking.emit(it) }
        clock.advanceBy(SETTLE_MS)
        return fresh.status.value
    }
}

/** Hands each search's listener to the test, which plays tracking events into it. */
private class FakePlaneFeed : PlaneFeed {
    val listeners = mutableListOf<(PlaneEvent) -> Unit>()
    val openCount get() = listeners.size
    var closeCount = 0
        private set

    override fun open(onEvent: (PlaneEvent) -> Unit): AutoCloseable {
        listeners += onEvent
        return AutoCloseable { closeCount++ }
    }

    /** Delivers to the newest search. */
    fun emit(event: PlaneEvent) = listeners.last()(event)
}

/** Runs due actions in time order as the test advances its clock. */
private class FakeScheduler : Scheduler {
    private class Task(val dueMs: Long, val action: () -> Unit) {
        var cancelled = false
    }

    private val tasks = mutableListOf<Task>()
    private var nowMs = 0L
    val pendingCount get() = tasks.count { !it.cancelled }

    override fun runAfter(delayMs: Long, action: () -> Unit): AutoCloseable {
        val task = Task(nowMs + delayMs, action)
        tasks += task
        return AutoCloseable { task.cancelled = true }
    }

    fun advanceBy(ms: Long) {
        val untilMs = nowMs + ms
        while (true) {
            val next = tasks.filter { !it.cancelled && it.dueMs <= untilMs }.minByOrNull { it.dueMs } ?: break
            tasks -= next
            nowMs = next.dueMs
            next.action()
        }
        nowMs = untilMs
    }
}
