package phd.nikhil.secondbell.content

import android.os.Bundle
import androidx.compose.runtime.BroadcastFrameClock
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.stage.LessonSurface

/** Pinches tickets against a receipt window whose start, stop and clock the test controls. */
class ReceiptWindowTest {

    private var nowMs = 0L
    private val window = ReceiptWindow(uptimeMs = { nowMs })
    private val navigator = RecordingNavigator()
    private val session = finishedSession()

    @Test
    fun `rapid pinches before the window starts send one request and keep the latest selection`() {
        pinch(orderId = 3)
        nowMs += 300
        pinch(orderId = 5)
        assertEquals(listOf(RECEIPTS_WINDOW_ID), navigator.openedWindows)

        window.onStarted()
        assertEquals("S5", session.inspection?.order?.trader)
    }

    @Test
    fun `a visible receipt is never raised and a closed one reopens even for the selected ticket`() {
        pinch(orderId = 6)
        window.onStarted()
        pinch(orderId = 3)
        pinch(orderId = 3)
        assertEquals(1, navigator.openedWindows.size)

        window.onStopped()
        pinch(orderId = 3)
        assertEquals(2, navigator.openedWindows.size)
    }

    @Test
    fun `the receipt counts as opening from the request until its window starts`() {
        assertFalse(window.isOpening())
        pinch(orderId = 6)
        assertTrue(window.isOpening())
        nowMs += 9_000
        assertTrue(window.isOpening())

        window.onStarted()
        assertFalse(window.isOpening())
        assertNull(window.openingTimeLeftMs())
    }

    @Test
    fun `a request that never starts stops counting as opening when it times out`() {
        pinch(orderId = 6)
        nowMs += RECEIPT_OPEN_TIMEOUT_MS - 1
        assertTrue(window.isOpening())
        assertEquals(1L, window.openingTimeLeftMs())

        nowMs += 1
        assertFalse(window.isOpening())
        assertEquals(0L, window.openingTimeLeftMs())
    }

    @Test
    fun `the card line beside Show receipt says when a receipt is opening`() {
        assertEquals("Or pinch any ticket to see its receipt.", receiptHint(opening = false))
        assertEquals("Opening the receipt window...", receiptHint(opening = true))
    }

    @Test
    fun `an open that never starts is requested again once it times out`() {
        pinch(orderId = 6)
        nowMs += RECEIPT_OPEN_TIMEOUT_MS - 1
        pinch(orderId = 6)
        assertEquals(1, navigator.openedWindows.size)

        nowMs += 1
        pinch(orderId = 6)
        assertEquals(2, navigator.openedWindows.size)
    }

    /** What a pinch on a ticket does in the volume once the wave has ended. */
    private fun pinch(orderId: Int) {
        session.select(orderId)
        window.show(navigator)
    }

    /** A session whose sell wave has played to the end, so its tickets can be inspected. */
    private fun finishedSession(): LessonSession {
        val session = LessonSession()
        session.predict(PriceMove.Higher)
        session.startSellWave()
        val generation = checkNotNull(session.playbackGenerationFor(LessonSurface.HOME_VOLUME))
        val clock = BroadcastFrameClock()
        runBlocking {
            launch(clock, start = CoroutineStart.UNDISPATCHED) { session.play(generation, onReopen = {}) }
            clock.sendFrame(0L)
            yield()
            clock.sendFrame(LESSON_END_MS * 1_000_000)
        }
        return session
    }
}

/** Records window open requests and fails on anything else, which the receipt window never asks for. */
private class RecordingNavigator : SpatialNavigator {
    val openedWindows = mutableListOf<String>()

    override fun openWindowContainer(id: String, tag: String?, bundle: Bundle?) {
        openedWindows += id
    }

    override fun closeWindowContainer(): Unit = unexpected()

    override fun closeWindowContainer(id: String, tag: String?): Unit = unexpected()

    override fun minimizeWindowContainer(): Boolean = unexpected()

    override fun minimizeWindowContainer(id: String, tag: String?): Boolean = unexpected()

    override fun restoreWindowContainer(): Boolean = unexpected()

    override fun restoreWindowContainer(id: String, tag: String?): Boolean = unexpected()

    override suspend fun openStage(
        id: String,
        style: StageStyle?,
        bundle: Bundle?,
        upperLimbRenderMode: UpperLimbRenderMode,
    ): OpenStageResult = unexpected()

    override suspend fun closeStage(): Unit = unexpected()

    private fun unexpected(): Nothing = throw AssertionError("The receipt window only opens windows")
}
