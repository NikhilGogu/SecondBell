package phd.nikhil.secondbell.news.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import phd.nikhil.secondbell.BuildConfig
import phd.nikhil.secondbell.content.Lesson
import phd.nikhil.secondbell.content.LessonPhase
import phd.nikhil.secondbell.content.LessonSession
import phd.nikhil.secondbell.content.NewsRun
import phd.nikhil.secondbell.news.DeskSource
import phd.nikhil.secondbell.news.NewsCard
import phd.nikhil.secondbell.news.NewsDesk
import phd.nikhil.secondbell.news.client.HttpsDeskTransport
import phd.nikhil.secondbell.news.client.LiveFailure
import phd.nikhil.secondbell.news.client.LiveResult
import phd.nikhil.secondbell.news.client.RelayClient
import phd.nikhil.secondbell.news.core.createNewsDesk

/** The Live request for the card on show. */
sealed interface LiveRequest {
    data object None : LiveRequest

    data class Waiting(val card: NewsCard) : LiveRequest

    /** A valid Live desk that arrived once a wave had started, waiting for the learner to run it. */
    data class Held(val run: NewsRun) : LiveRequest

    data class Failed(val card: NewsCard, val failure: LiveFailure) : LiveRequest
}

/**
 * The news desk behind the Home card picker. Choosing a card runs its recorded desk at once, with no
 * network; Live is a separate request that each tap sends once. A reply counts only while the books
 * still run what they ran when it was asked for, lands at once only before a wave starts and otherwise
 * waits for the learner's tap.
 */
@Stable
class NewsDeskState(
    private val session: LessonSession,
    private val newsDesk: NewsDesk,
    private val relay: RelayClient?,
    private val scope: CoroutineScope,
) {
    val cards: List<NewsCard> = newsDesk.cards()

    /** False in a build without a relay address, which never offers Live. */
    val liveAvailable: Boolean = relay != null

    /** The news card both books run, or null during an original lesson. */
    val currentRun: NewsRun? get() = session.runs.news

    /** The Live request for the card on show. One left over from a card no longer on show reads as none. */
    val live: LiveRequest get() = request.takeIf { it.forCard == currentRun?.card } ?: LiveRequest.None

    private var request by mutableStateOf<LiveRequest>(LiveRequest.None)
    private var requestJob: Job? = null

    fun chooseLesson(lesson: Lesson) {
        dropRequest()
        session.chooseLesson(lesson)
    }

    /** Runs [card]'s recorded desk at once. Choosing the card whose recorded desk already runs changes nothing. */
    fun chooseCard(card: NewsCard) {
        val run = currentRun
        if (run?.card == card && run.source == DeskSource.RECORDED) return
        dropRequest()
        session.installDesk(NewsRun(card, DeskSource.RECORDED, newsDesk.ordersFor(newsDesk.recorded(card.id))))
    }

    /** After a failed Live request, carries on with the same card's recorded desk, which never reads Live. */
    fun runRecorded() {
        val card = currentRun?.card ?: return
        dropRequest()
        chooseCard(card)
    }

    /** Sends one Live request for the card on show. Nothing retries by itself. */
    fun askLive() {
        val relay = relay ?: return
        val card = currentRun?.card ?: return
        if (live is LiveRequest.Waiting) return
        dropRequest()
        val askedFor = session.runs
        request = LiveRequest.Waiting(card)
        requestJob = scope.launch {
            val result = relay.requestDesk(card.id)
            request = if (session.runs === askedFor) settle(card, result) else LiveRequest.None
        }
    }

    fun cancelLive() = dropRequest()

    /** Runs the Live desk held back during a wave, now that the learner asks for it. */
    fun runHeldDesk() {
        val held = live as? LiveRequest.Held ?: return
        request = LiveRequest.None
        session.installDesk(held.run)
    }

    private fun settle(card: NewsCard, result: LiveResult): LiveRequest = when (result) {
        is LiveResult.Failed -> LiveRequest.Failed(card, result.failure)
        is LiveResult.Answered -> {
            val run = NewsRun(card, DeskSource.LIVE, newsDesk.ordersFor(result.desk))
            if (session.phase == LessonPhase.Predicting) {
                session.installDesk(run)
                LiveRequest.None
            } else {
                LiveRequest.Held(run)
            }
        }
    }

    private fun dropRequest() {
        requestJob?.cancel()
        requestJob = null
        request = LiveRequest.None
    }
}

private val LiveRequest.forCard: NewsCard?
    get() = when (this) {
        LiveRequest.None -> null
        is LiveRequest.Waiting -> card
        is LiveRequest.Held -> run.card
        is LiveRequest.Failed -> card
    }

/** The news desk for [session], read once from the bundled recorded desks. */
@Composable
fun rememberNewsDeskState(session: LessonSession): NewsDeskState {
    val assets = LocalContext.current.assets
    val scope = rememberCoroutineScope()
    return remember(session) {
        val newsDesk = createNewsDesk { path -> assets.open(path).use { it.readBytes() } }
        NewsDeskState(session, newsDesk, relayFor(newsDesk), scope)
    }
}

/** Live exists only in a build given the entrant's approved relay address; without one no network code runs. */
private fun relayFor(newsDesk: NewsDesk): RelayClient? =
    BuildConfig.RELAY_BASE_URL.takeIf { it.isNotEmpty() }
        ?.let { RelayClient(HttpsDeskTransport(it), newsDesk::decodeDesk) }
