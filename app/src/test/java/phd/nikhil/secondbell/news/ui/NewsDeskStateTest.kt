package phd.nikhil.secondbell.news.ui

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.content.LESSON_END_MS
import phd.nikhil.secondbell.content.Lesson
import phd.nikhil.secondbell.content.LessonPhase
import phd.nikhil.secondbell.content.LessonSession
import phd.nikhil.secondbell.content.NewsRun
import phd.nikhil.secondbell.content.PriceMove
import phd.nikhil.secondbell.content.stage.LessonSurface
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.news.DeskSource
import phd.nikhil.secondbell.news.NewsCard
import phd.nikhil.secondbell.news.client.DROUGHT
import phd.nikhil.secondbell.news.client.DeskTransport
import phd.nikhil.secondbell.news.client.FakeNewsDesk
import phd.nikhil.secondbell.news.client.FakeTransport
import phd.nikhil.secondbell.news.client.HARBOUR
import phd.nikhil.secondbell.news.client.LIVE_HARBOUR_BYTES
import phd.nikhil.secondbell.news.client.LIVE_HARBOUR_DESK
import phd.nikhil.secondbell.news.client.LiveFailure
import phd.nikhil.secondbell.news.client.MAX_REPLY_BYTES
import phd.nikhil.secondbell.news.client.RelayClient
import phd.nikhil.secondbell.news.client.RelayResponse
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Runs the news desk against a scripted relay on the test's own scope, so each reply lands when the test says. */
class NewsDeskStateTest {

    private val session = LessonSession()
    private val newsDesk = FakeNewsDesk()
    private val liveHarbour = NewsRun(HARBOUR, DeskSource.LIVE, newsDesk.ordersFor(LIVE_HARBOUR_DESK))

    @Test
    fun `cards, replays and lessons run without a single request`() = runBlocking {
        val transport = FakeTransport { error("the recorded path must never reach the relay") }
        val desk = deskState(transport)

        desk.chooseCard(HARBOUR)
        assertEquals(recorded(HARBOUR), session.runs.news)
        assertEquals(recorded(HARBOUR).orders, session.runs.orders)

        session.predict(PriceMove.Higher)
        session.startSellWave()
        session.restart()
        assertEquals("a replay keeps the card", recorded(HARBOUR), session.runs.news)

        desk.chooseCard(DROUGHT)
        desk.chooseLesson(Lesson.NobodyComesBack)
        assertNull(session.runs.news)
        assertTrue(transport.bodies.isEmpty())
    }

    @Test
    fun `a build without a relay never offers Live`() = runBlocking {
        val desk = deskState(transport = null)
        desk.chooseCard(HARBOUR)

        desk.askLive()
        desk.togglePicker()

        assertFalse(desk.liveAvailable)
        assertFalse(desk.showsLiveRow)
        assertEquals(LiveRequest.None, desk.live)
        assertEquals(recorded(HARBOUR), session.runs.news)
    }

    @Test
    fun `choosing a card or a lesson closes the card list`() = runBlocking {
        val desk = deskState(transport = null)
        desk.togglePicker()
        assertTrue(desk.pickerOpen)

        desk.chooseCard(HARBOUR)
        assertFalse(desk.pickerOpen)
        assertEquals(recorded(HARBOUR), session.runs.news)

        desk.togglePicker()
        desk.chooseCard(HARBOUR)
        assertFalse("the card already on show closes the list too", desk.pickerOpen)

        desk.togglePicker()
        desk.chooseLesson(Lesson.NobodyComesBack)
        assertFalse(desk.pickerOpen)
    }

    @Test
    fun `with the card list closed only a Live request that needs a tap stays in view`() = runBlocking {
        val reply = CompletableDeferred<RelayResponse>()
        val desk = deskState(FakeTransport { reply.await() })
        desk.chooseCard(HARBOUR)
        assertFalse(desk.showsLiveRow)
        desk.togglePicker()
        assertTrue("the open list offers Live", desk.showsLiveRow)

        desk.askLive()
        desk.togglePicker()
        assertTrue("a waiting request stays in view", desk.showsLiveRow)

        reply.complete(RelayResponse(503, ByteArray(0)))
        awaitRequests()
        assertEquals(LiveRequest.Failed(HARBOUR, LiveFailure.UNAVAILABLE), desk.live)
        assertTrue("a failure stays in view", desk.showsLiveRow)
    }

    @Test
    fun `the original lesson is one tap away after a card`() = runBlocking {
        val desk = deskState(transport = null)
        desk.chooseCard(HARBOUR)

        desk.chooseLesson(Lesson.BuyersComeBack) // the lesson that ran before the card

        assertNull(session.runs.news)
        assertEquals(lessonOrders(buyersReturn = true), session.runs.orders)
    }

    @Test
    fun `a valid Live reply runs on both books labelled Live`() = runBlocking {
        val transport = FakeTransport { RelayResponse(200, LIVE_HARBOUR_BYTES) }
        val desk = deskState(transport)
        desk.chooseCard(HARBOUR)

        desk.askLive()
        assertEquals(LiveRequest.Waiting(HARBOUR), desk.live)
        awaitRequests()

        assertEquals(liveHarbour, session.runs.news)
        assertEquals(liveHarbour.orders, session.runs.orders)
        assertEquals(LiveRequest.None, desk.live)
        assertEquals(1, transport.bodies.size)
    }

    @Test
    fun `a malformed reply leaves the lesson as it was`() =
        assertFailureKeepsLesson(LiveFailure.INVALID_REPLY) { RelayResponse(200, "{\"v\":1,".encodeToByteArray()) }

    @Test
    fun `an oversized reply leaves the lesson as it was`() =
        assertFailureKeepsLesson(LiveFailure.INVALID_REPLY) { RelayResponse(200, ByteArray(MAX_REPLY_BYTES + 1)) }

    @Test
    fun `a relay that never answers leaves the lesson as it was`() =
        assertFailureKeepsLesson(LiveFailure.TIMED_OUT) { awaitCancellation() }

    @Test
    fun `a rate limited request leaves the lesson as it was`() =
        assertFailureKeepsLesson(LiveFailure.RATE_LIMITED) { RelayResponse(429, ByteArray(0)) }

    @Test
    fun `a dropped connection leaves the lesson as it was`() =
        assertFailureKeepsLesson(LiveFailure.UNREACHABLE) { throw IOException("connection reset") }

    @Test
    fun `after a failure the same card's recorded desk is one tap away and never labelled Live`() = runBlocking {
        var status = 200
        val transport = FakeTransport { RelayResponse(status, LIVE_HARBOUR_BYTES) }
        val desk = deskState(transport)
        desk.chooseCard(HARBOUR)
        desk.askLive()
        awaitRequests()
        assertEquals(liveHarbour, session.runs.news)

        status = 503
        desk.askLive()
        awaitRequests()
        assertEquals(LiveRequest.Failed(HARBOUR, LiveFailure.UNAVAILABLE), desk.live)
        assertEquals("the earlier Live desk still runs", liveHarbour, session.runs.news)

        desk.runRecorded()
        assertEquals(recorded(HARBOUR), session.runs.news)
        assertEquals(LiveRequest.None, desk.live)
        assertEquals("each request took its own tap", 2, transport.bodies.size)
    }

    @Test
    fun `a Live reply during a sell wave waits for a tap`() = runBlocking {
        val desk = deskState(FakeTransport { RelayResponse(200, LIVE_HARBOUR_BYTES) })
        desk.chooseCard(HARBOUR)
        session.predict(PriceMove.Higher)
        session.startSellWave()
        val playing = session.runs

        desk.askLive()
        awaitRequests()
        assertSame(playing, session.runs)
        assertEquals(LessonPhase.Playing, session.phase)
        assertEquals(LiveRequest.Held(liveHarbour), desk.live)

        desk.runHeldDesk()
        assertEquals(liveHarbour, session.runs.news)
        assertEquals(LessonPhase.Predicting, session.phase)
    }

    @Test
    fun `a Live reply after a wave and a Try again waits for a tap`() = runBlocking {
        val reply = CompletableDeferred<RelayResponse>()
        val desk = deskState(FakeTransport { reply.await() })
        desk.chooseCard(HARBOUR)
        desk.askLive()
        yield()

        session.predict(PriceMove.Higher)
        session.startSellWave()
        session.restart() // "Try again" returns to predicting on the same books
        val replayed = session.runs
        reply.complete(RelayResponse(200, LIVE_HARBOUR_BYTES))
        awaitRequests()

        assertSame(replayed, session.runs)
        assertEquals(LessonPhase.Predicting, session.phase)
        assertEquals(LiveRequest.Held(liveHarbour), desk.live)
    }

    @Test
    fun `a Live request sent during a sell wave still waits for a tap after a Try again`() =
        assertTryAgainHoldsReplyToRequestSentIn(LessonPhase.Playing)

    @Test
    fun `a Live request sent on the result screen still waits for a tap after a Try again`() =
        assertTryAgainHoldsReplyToRequestSentIn(LessonPhase.Finished)

    @Test
    fun `a late failure from a stopped request leaves the next request waiting`() = runBlocking {
        var requests = 0
        val desk = deskState(
            FakeTransport { if (requests++ == 0) failWhenCancelled() else awaitCancellation() },
            totalWait = 10.seconds,
        )
        desk.chooseCard(HARBOUR)
        desk.askLive()
        val stopped = currentCoroutineContext().job.children.single()
        yield()

        desk.cancelLive()
        desk.askLive() // the same card on the same books
        stopped.join()

        assertEquals(LiveRequest.Waiting(HARBOUR), desk.live)
        assertEquals(recorded(HARBOUR), session.runs.news)
        desk.cancelLive()
    }

    @Test
    fun `a card change cancels the request and its late reply changes nothing`() = runBlocking {
        val reply = CompletableDeferred<RelayResponse>()
        val transport = FakeTransport { reply.await() }
        val desk = deskState(transport)
        desk.chooseCard(HARBOUR)
        desk.askLive()
        yield()

        desk.chooseCard(DROUGHT)
        reply.complete(RelayResponse(200, LIVE_HARBOUR_BYTES))
        awaitRequests()

        assertTrue(transport.cancelled)
        assertEquals(recorded(DROUGHT), session.runs.news)
        assertEquals(LiveRequest.None, desk.live)
    }

    @Test
    fun `a late success after the Stage card switched lessons is dropped`() =
        assertLateReplyAfterStageSwitchIsDropped { RelayResponse(200, LIVE_HARBOUR_BYTES) }

    @Test
    fun `a late failure after the Stage card switched lessons is dropped`() =
        assertLateReplyAfterStageSwitchIsDropped { throw IOException("connection reset") }

    private fun assertLateReplyAfterStageSwitchIsDropped(reply: suspend () -> RelayResponse) = runBlocking {
        val replied = CompletableDeferred<Unit>()
        val desk = deskState(FakeTransport { replied.await(); reply() })
        desk.chooseCard(HARBOUR)
        desk.askLive()
        yield()

        // The Stage card's lesson picker talks to the session directly, not through the news desk.
        session.chooseLesson(Lesson.NobodyComesBack)
        val switched = session.runs
        replied.complete(Unit)
        awaitRequests()

        assertSame(switched, session.runs)
        assertNull(session.runs.news)
        assertEquals(LiveRequest.None, desk.live)
    }

    /** "Try again" returns to predicting with no new wave, which must not let a reply asked for after the wave land. */
    private fun assertTryAgainHoldsReplyToRequestSentIn(phase: LessonPhase) = runBlocking {
        val reply = CompletableDeferred<RelayResponse>()
        val desk = deskState(FakeTransport { reply.await() })
        desk.chooseCard(HARBOUR)
        session.predict(PriceMove.Higher)
        session.startSellWave()
        if (phase == LessonPhase.Finished) finishSellWave()
        assertEquals(phase, session.phase)

        desk.askLive()
        yield()
        session.restart()
        val replayed = session.runs
        reply.complete(RelayResponse(200, LIVE_HARBOUR_BYTES))
        awaitRequests()

        assertSame(replayed, session.runs)
        assertEquals(LessonPhase.Predicting, session.phase)
        assertEquals(LiveRequest.Held(liveHarbour), desk.live)
    }

    private fun assertFailureKeepsLesson(expected: LiveFailure, reply: suspend () -> RelayResponse) = runBlocking {
        val desk = deskState(FakeTransport(reply))
        desk.chooseCard(HARBOUR)
        session.predict(PriceMove.Lower)
        val before = session.runs

        desk.askLive()
        awaitRequests()

        assertSame(before, session.runs)
        assertEquals(PriceMove.Lower, session.guess)
        assertEquals(LiveRequest.Failed(HARBOUR, expected), desk.live)
    }

    private fun CoroutineScope.deskState(transport: DeskTransport?, totalWait: Duration = 100.milliseconds) =
        NewsDeskState(
            session = session,
            newsDesk = newsDesk,
            relay = transport?.let { RelayClient(it, newsDesk::decodeDesk, totalWait) },
            scope = this,
        )

    private fun recorded(card: NewsCard) =
        NewsRun(card, DeskSource.RECORDED, newsDesk.ordersFor(newsDesk.recorded(card.id)))

    /** Plays the sell wave under way to its end on a frame clock the test drives. */
    private suspend fun CoroutineScope.finishSellWave() {
        val generation = checkNotNull(session.playbackGenerationFor(LessonSurface.HOME_VOLUME))
        val frames = BroadcastFrameClock()
        val playback = launch(frames, start = CoroutineStart.UNDISPATCHED) { session.play(generation, onReopen = {}) }
        frames.sendFrame(0L)
        yield()
        frames.sendFrame(LESSON_END_MS * 1_000_000)
        playback.join()
    }

    /** Lets every request the desk launched on the test's scope finish. */
    private suspend fun awaitRequests() = currentCoroutineContext().job.children.toList().joinAll()

    /** Like the real transport, whose cancelled request fails as the socket closes under its read. */
    private suspend fun failWhenCancelled(): Nothing =
        try {
            awaitCancellation()
        } catch (e: CancellationException) {
            throw IOException("Socket closed", e)
        }
}
