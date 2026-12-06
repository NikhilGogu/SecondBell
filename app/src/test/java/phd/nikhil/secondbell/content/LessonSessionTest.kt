package phd.nikhil.secondbell.content

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.stage.LessonSurface
import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.market.runMarket

/**
 * Plays the session against frame clocks the test advances by hand, so a test can land a lesson
 * switch, a retry or a surface handoff after a frame arrives but before playback handles it.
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

    @Test
    fun `switching lessons mid-pause rings no bell and starts the next lesson from zero`() = runBlocking {
        var reopenings = 0
        startSellWave()
        val playback = startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 0)
        playFrameAt(ms = 5_000) // S6 now waits on the paused exchange for the reopening at 8.0 s.

        sendFrameAt(ms = 9_000)
        session.chooseLesson(Lesson.NobodyComesBack)
        yield()
        assertTrue(playback.isCompleted)
        assertEquals(0L, session.elapsedMs)
        assertEquals(0, reopenings)

        startSellWave()
        startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 20_000)
        assertEquals(0L, session.elapsedMs)
        playFrameAt(ms = 28_000)
        assertEquals(LessonPhase.Finished, session.phase)
        assertEquals(1, reopenings)
    }

    @Test
    fun `a stop mid-wave keeps the lesson time and the resumed wave skips the time away`() = runBlocking {
        var reopenings = 0
        startSellWave()
        val beforeStop = startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 0)
        playFrameAt(ms = 4_000)
        beforeStop.cancel()

        // Back 30 s later, long after the bell would have rung had the wave kept playing.
        startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 34_000)
        assertEquals(4_000L, session.elapsedMs)
        assertEquals(0, reopenings)

        playFrameAt(ms = 37_999)
        assertEquals(0, reopenings)
        playFrameAt(ms = 38_000)
        assertEquals(LESSON_END_MS, session.elapsedMs)
        assertEquals(1, reopenings)
    }

    @Test
    fun `a handoff to the stage and back keeps one clock and rings once`() = runBlocking {
        val stageClock = BroadcastFrameClock()
        var volumeBells = 0
        var stageBells = 0
        startSellWave()
        val volume = startPlayback(onReopen = { volumeBells++ })
        playFrameAt(ms = 0)
        playFrameAt(ms = 2_000)

        // The volume stays composed while the Stage opens, with one of its frames already on the way.
        sendFrameAt(ms = 2_500)
        session.activeSurface = LessonSurface.STAGE
        val stage = startPlayback(stageClock, LessonSurface.STAGE, onReopen = { stageBells++ })
        yield()
        assertTrue("the volume stops driving", volume.isCompleted)
        assertEquals(2_000L, session.elapsedMs)

        playFrameAt(ms = 500_000, frames = stageClock)
        assertEquals("the Stage starts from its own first frame", 2_000L, session.elapsedMs)
        playFrameAt(ms = 503_000, frames = stageClock)
        assertEquals(5_000L, session.elapsedMs)

        sendFrameAt(ms = 504_000, frames = stageClock)
        session.activeSurface = LessonSurface.HOME_VOLUME
        startPlayback(onReopen = { volumeBells++ })
        yield()
        assertTrue("the Stage stops driving", stage.isCompleted)
        assertEquals(5_000L, session.elapsedMs)

        playFrameAt(ms = 60_000)
        playFrameAt(ms = 63_000)
        assertEquals(LessonPhase.Finished, session.phase)
        assertEquals(1, volumeBells)
        assertEquals(0, stageBells)
    }

    @Test
    fun `a remounted driver takes the clock over from the old one`() = runBlocking {
        var reopenings = 0
        startSellWave()
        val old = startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 0)
        playFrameAt(ms = 1_000)

        startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 1_500)
        assertTrue("only the newest driver moves the clock", old.isCompleted)
        assertEquals(1_000L, session.elapsedMs)

        playFrameAt(ms = 8_500)
        assertEquals(LESSON_END_MS, session.elapsedMs)
        assertEquals(1, reopenings)
    }

    @Test
    fun `trying the same lesson again ignores frames meant for the earlier wave`() = runBlocking {
        var reopenings = 0
        startSellWave()
        val earlier = startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 0)
        playFrameAt(ms = 3_000)

        sendFrameAt(ms = 9_000)
        session.restart()
        startSellWave()
        yield()
        assertTrue(earlier.isCompleted)
        assertEquals(0L, session.elapsedMs)
        assertEquals(0, reopenings)

        startPlayback(onReopen = { reopenings++ })
        playFrameAt(ms = 10_000)
        playFrameAt(ms = 18_000)
        assertEquals(LessonPhase.Finished, session.phase)
        assertEquals(1, reopenings)
    }

    @Test
    fun `only the active surface drives the wave and a late driver cannot take it over`() = runBlocking {
        assertNull(session.playbackGenerationFor(LessonSurface.HOME_VOLUME))
        startSellWave()
        val volumeGeneration = checkNotNull(session.playbackGenerationFor(LessonSurface.HOME_VOLUME))
        assertNull(session.playbackGenerationFor(LessonSurface.STAGE))

        session.activeSurface = LessonSurface.STAGE
        assertNull(session.playbackGenerationFor(LessonSurface.HOME_VOLUME))
        assertNotNull(session.playbackGenerationFor(LessonSurface.STAGE))
        var bells = 0
        startPlayback(surface = LessonSurface.STAGE, onReopen = { bells++ })
        playFrameAt(ms = 0)

        val late = launch(clock, start = CoroutineStart.UNDISPATCHED) { session.play(volumeGeneration) { bells++ } }
        assertTrue("a driver of an older generation ends before touching the clock", late.isCompleted)

        playFrameAt(ms = 8_000)
        assertEquals(1, bells)
        session.activeSurface = LessonSurface.HOME_VOLUME
        assertNull("a finished wave never plays again", session.playbackGenerationFor(LessonSurface.HOME_VOLUME))
    }

    @Test
    fun `try again and a lesson switch clear an open receipt until the next wave ends`() = runBlocking {
        finishSellWave(startMs = 0)
        session.select(3)
        assertEquals("S3", session.inspection?.order?.trader)

        session.restart()
        assertNull("Try again shows the neutral receipt at once", session.inspection)

        finishSellWave(startMs = 100_000)
        assertEquals("S6", session.inspection?.order?.trader)
        session.chooseLesson(Lesson.NobodyComesBack)
        assertNull("a lesson switch shows the neutral receipt at once", session.inspection)
    }

    @Test
    fun `a handoff to the Stage and back keeps the lesson choice and the prediction`() {
        session.chooseLesson(Lesson.NobodyComesBack)
        session.predict(PriceMove.Lower)

        session.activeSurface = LessonSurface.STAGE
        session.activeSurface = LessonSurface.HOME_VOLUME

        assertEquals(Lesson.NobodyComesBack, session.runs.lesson)
        assertEquals(PriceMove.Lower, session.guess)
        assertEquals(LessonPhase.Predicting, session.phase)
    }

    @Test
    fun `a wave finished on the Stage comes back with its selection and receipts`() = runBlocking {
        val stageClock = BroadcastFrameClock()
        startSellWave()
        session.activeSurface = LessonSurface.STAGE
        startPlayback(stageClock, LessonSurface.STAGE)
        playFrameAt(ms = 0, frames = stageClock)
        playFrameAt(ms = LESSON_END_MS, frames = stageClock)
        session.select(3)

        session.activeSurface = LessonSurface.HOME_VOLUME

        assertEquals(LessonPhase.Finished, session.phase)
        assertEquals("S3", session.inspection?.order?.trader)
        assertEquals(PriceMove.Higher, session.verdict?.guess)
        assertNull("nothing is left for Home to play", session.playbackGenerationFor(LessonSurface.HOME_VOLUME))
    }

    @Test
    fun `only a sell wave that starts is counted and a retry keeps the count`() {
        session.startSellWave()
        assertEquals("no prediction, no wave", 0, session.wavesStarted)

        startSellWave()
        session.restart()

        assertEquals(1, session.wavesStarted)
        assertEquals(LessonPhase.Predicting, session.phase)
    }

    private fun startSellWave() {
        session.predict(PriceMove.Higher)
        session.startSellWave()
    }

    private suspend fun CoroutineScope.finishSellWave(startMs: Long) {
        startSellWave()
        startPlayback()
        playFrameAt(startMs)
        playFrameAt(startMs + LESSON_END_MS)
    }

    /** Starts a driver for [surface], which at once waits for the frame it takes as its time origin. */
    private fun CoroutineScope.startPlayback(
        frames: BroadcastFrameClock = clock,
        surface: LessonSurface = LessonSurface.HOME_VOLUME,
        onReopen: () -> Unit = {},
    ): Job {
        val generation = checkNotNull(session.playbackGenerationFor(surface)) { "$surface should not drive now" }
        return launch(frames, start = CoroutineStart.UNDISPATCHED) { session.play(generation, onReopen) }
    }

    /** Delivers a frame [ms] after the clock's zero. Playback handles it only when the test next yields. */
    private fun sendFrameAt(ms: Long, frames: BroadcastFrameClock = clock) = frames.sendFrame(ms * 1_000_000)

    /** Delivers a frame and lets playback handle it. */
    private suspend fun playFrameAt(ms: Long, frames: BroadcastFrameClock = clock) {
        sendFrameAt(ms, frames)
        yield()
    }
}
