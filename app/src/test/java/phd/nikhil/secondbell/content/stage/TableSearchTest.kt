package phd.nikhil.secondbell.content.stage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

private val StandingViewer = PlacementPose(StagePoint(0f, 1.6f, 0f), yawRadians = 0f)

class TableSearchTest {
    private val controller = CountingController()

    @Test
    fun `two taps while the head sample is missing start one search`() = runBlocking {
        val headSample = CompletableDeferred<PlacementPose>()
        coroutineScope {
            val search = TableSearch(controller, scope = this, awaitViewer = headSample::await)
            search.retry()
            yield() // The first search now waits for the head sample.
            search.retry()
            assertEquals(0, controller.searchStarts)
            headSample.complete(StandingViewer)
        }
        assertEquals(1, controller.searchStarts)
    }

    @Test
    fun `a tap after the search reaches the controller starts a new one`() = runBlocking {
        coroutineScope {
            val search = TableSearch(controller, scope = this, awaitViewer = { StandingViewer })
            search.retry()
            yield() // The first search hands off to the controller.
            search.retry()
        }
        assertEquals(2, controller.searchStarts)
    }
}

/** A placement controller that only counts the searches it is asked to start. */
private class CountingController : PlacementController {
    var searchStarts = 0
        private set

    override val status: StateFlow<PlacementStatus> = MutableStateFlow(PlacementStatus.Fallback(FallbackReason.TIMEOUT))
    override val pose: StateFlow<PlacementPose?> = MutableStateFlow(StandingViewer)

    override fun start(permissionGranted: Boolean, footprint: Footprint, viewer: PlacementPose) {
        searchStarts++
    }

    override fun retry(viewer: PlacementPose) {
        searchStarts++
    }

    override fun updateViewer(viewer: PlacementPose) = Unit

    override fun dispose() = Unit
}
