package phd.nikhil.secondbell.content

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.market.runMarket

/**
 * Plays the session against a frame clock the test advances by hand, so a test can land a lesson
 * switch after a frame arrives but before playback handles it.
 */
class LessonSessionTest {

    private val clock = BroadcastFrameClock()
    private val session = LessonSession()

    @Test
    fun `the sell wave runs to the reopening and rings it once`() = runBlocking {
        var reopenings = 0
        startSellWave()
        val playback = startPlayback(onReopen = { reopenings++ })

        playFrameAt(ms = 0)
        playFrameAt(ms = 4_000)
        assertEquals(4_000L, session.elapsedMs)
        assertEquals(0, reopenings)

        playFrameAt(ms = 9_000)
        assertEquals(LESSON_END_MS, session.elapsedMs)
        assertEquals(LessonPhase.Finished, session.phase)
        assertEquals(1, reopenings)
        assertTrue(playback.isCompleted)
    }

    @Test
    fun `a lesson switch with a frame pending leaves the new lesson unplayed`() = runBlocking {
        startSellWave()
        val playback = startPlayback()
        playFrameAt(ms = 0)

        sendFrameAt(ms = 9_000)
        session.chooseLesson(Lesson.NobodyComesBack)
        yield()

        assertEquals(LessonPhase.Predicting, session.phase)
        assertEquals(0L, session.elapsedMs)
        assertTrue(playback.isCompleted)
    }

    @Test
    fun `a frame pending from the old lesson cannot move the clock of the next wave`() = runBlocking {
        startSellWave()
        val playback = startPlayback()
        playFrameAt(ms = 0)

        sendFrameAt(ms = 3_000)
        session.chooseLesson(Lesson.NobodyComesBack)
        startSellWave()
        yield()

        assertEquals(LessonPhase.Playing, session.phase)
        assertEquals(0L, session.elapsedMs)
        assertTrue(playback.isCompleted)
    }

    @Test
    fun `pinching another ticket after the wave shows the receipt of that order`() = runBlocking {
        startSellWave()
        session.select(3)
        assertNull("no receipts while the wave plays", session.inspection)

        startPlayback()
        playFrameAt(ms = 0)
        playFrameAt(ms = LESSON_END_MS)
        assertEquals("S6", session.inspection?.order?.trader)

        session.select(3)
        val inspection = checkNotNull(session.inspection)
        assertEquals("S3", inspection.order.trader)
        assertEquals(session.runs.keep.receipts[3], inspection.keep)
        assertEquals(session.runs.pause.receipts[3], inspection.pause)
    }

    @Test
    fun `each lesson replays the market the golden tests check`() {
        for (lesson in Lesson.entries) {
            val orders = lessonOrders(lesson.buyersReturn)
            val runs = LessonRuns(lesson)
            assertEquals(runMarket(Rule.KEEP_TRADING, orders, LESSON_REFERENCE_PRICE), runs.keep)
            assertEquals(runMarket(Rule.PAUSE_AND_REOPEN, orders, LESSON_REFERENCE_PRICE), runs.pause)
        }
    }

    private fun startSellWave() {
        session.predict(PriceMove.Higher)
        session.startSellWave()
    }

    /** Starts playback, which at once waits for the frame it takes as time zero. */
    private fun CoroutineScope.startPlayback(onReopen: () -> Unit = {}): Job =
        launch(clock, start = CoroutineStart.UNDISPATCHED) { session.play(onReopen) }

    /** Delivers a frame [ms] after time zero. Playback handles it only when the test next yields. */
    private fun sendFrameAt(ms: Long) = clock.sendFrame(ms * 1_000_000)

    /** Delivers a frame and lets playback handle it. */
    private suspend fun playFrameAt(ms: Long) {
        sendFrameAt(ms)
        yield()
    }
}
