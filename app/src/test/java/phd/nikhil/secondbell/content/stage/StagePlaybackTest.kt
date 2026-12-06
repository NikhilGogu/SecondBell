package phd.nikhil.secondbell.content.stage

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.LessonSession
import phd.nikhil.secondbell.content.PriceMove

private val TablePose = PlacementPose(StagePoint(0.12f, 0.55f, -0.41f), yawRadians = -0.28f)

class StagePlaybackTest {
    @Test
    fun `the Stage leaves the lesson time alone while the search runs or the bell loads`() {
        assertFalse(canDriveLesson(rigPose = null, BellState.Ready))
        assertFalse(canDriveLesson(TablePose, BellState.Loading))
    }

    @Test
    fun `a placed lesson plays with a ready bell, and without one that failed to load`() {
        assertTrue(canDriveLesson(TablePose, BellState.Ready))
        assertTrue(canDriveLesson(TablePose, BellState.Silent))
    }

    @Test
    fun `a placed lesson stops waiting for a bell that never loads or never gets its stand`() = runBlocking {
        val bell = StageBell()
        val rigPose = MutableStateFlow<PlacementPose?>(null)
        val bellWait = launch { limitBellWait(rigPose, bell, waitMs = 20) }
        delay(100)
        assertEquals("the wait starts once the lesson is placed", BellState.Loading, bell.state)

        rigPose.value = TablePose
        assertFalse(canDriveLesson(rigPose.value, bell.state))
        bellWait.join()
        assertEquals(BellState.Silent, bell.state)
        assertTrue(canDriveLesson(rigPose.value, bell.state))
    }

    @Test
    fun `entering just before the reopening keeps it for the placed lesson and rings it live once`() = runBlocking {
        val session = LessonSession()
        val homeFrames = BroadcastFrameClock()
        val stageFrames = BroadcastFrameClock()
        val reopenAtMs = checkNotNull(session.runs.reopenAtMs)
        var stageBells = 0
        session.predict(PriceMove.Higher)
        session.startSellWave()
        val home = launch(homeFrames, start = CoroutineStart.UNDISPATCHED) {
            session.play(checkNotNull(session.playbackGenerationFor(LessonSurface.HOME_VOLUME))) {}
        }
        homeFrames.playFrameAt(ms = 0)
        homeFrames.playFrameAt(ms = reopenAtMs - 100)

        // The Stage takes the lesson, then searches and loads the bell with no driver composed.
        session.activeSurface = LessonSurface.STAGE
        homeFrames.playFrameAt(ms = reopenAtMs + 6_000)
        assertTrue(home.isCompleted)
        assertEquals(reopenAtMs - 100, session.elapsedMs)

        launch(stageFrames, start = CoroutineStart.UNDISPATCHED) {
            session.play(checkNotNull(session.playbackGenerationFor(LessonSurface.STAGE))) { stageBells++ }
        }
        stageFrames.playFrameAt(ms = 50_000)
        assertEquals("the placed lesson resumes where Home left it", reopenAtMs - 100, session.elapsedMs)
        stageFrames.playFrameAt(ms = 50_200)
        assertEquals(1, stageBells)
    }
}

private suspend fun BroadcastFrameClock.playFrameAt(ms: Long) {
    sendFrame(ms * 1_000_000)
    yield()
}
