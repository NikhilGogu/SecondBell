package phd.nikhil.secondbell.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import phd.nikhil.secondbell.content.stage.LessonSurface
import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Receipt
import phd.nikhil.secondbell.market.Reopened
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.RunResult
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.market.runMarket
import phd.nikhil.secondbell.news.DeskSource
import phd.nikhil.secondbell.news.NewsCard
import kotlin.math.roundToLong

/** The lesson clock stops here, at the reopening auction. */
internal const val LESSON_END_MS = 8_000L

/** S6, the seller whose price the learner predicts. */
private const val DEMO_ORDER_ID = 6

/** A controlled lesson: both exchanges receive the same fixed orders, so only the rule differs. */
enum class Lesson(val title: String, val summary: String, val buyersReturn: Boolean) {
    BuyersComeBack("Buyers come back", "Eight sellers arrive, then five buyers return.", buyersReturn = true),
    NobodyComesBack("Nobody comes back", "Eight sellers arrive and no buyers return.", buyersReturn = false),
}

/** How S6's price with the pause compares with its price under continuous trading. */
enum class PriceMove(val label: String) {
    Higher("Higher"),
    Same("The same"),
    Lower("Lower"),
}

enum class LessonPhase { Predicting, Playing, Finished }

/** One order and what it got on each exchange. */
data class Inspection(val order: OrderIntent, val keep: Receipt, val pause: Receipt)

/** S6's two outcomes set against the learner's prediction. */
data class Verdict(val guess: PriceMove, val keep: Receipt, val pause: Receipt) {
    /** Null when S6 did not trade on one of the exchanges, because then no price comparison is honest. */
    val actual: PriceMove? =
        if (keep.avgPrice != null && pause.avgPrice != null) priceMove(keep.avgPrice, pause.avgPrice) else null
}

/** Compares whole cents, so the verdict always agrees with the prices on show. */
private fun priceMove(keepCents: Double, pauseCents: Double): PriceMove {
    val difference = pauseCents.roundToLong() - keepCents.roundToLong()
    return when {
        difference > 0 -> PriceMove.Higher
        difference < 0 -> PriceMove.Lower
        else -> PriceMove.Same
    }
}

/** A news card's validated desk as the orders both books receive, and where that desk came from. */
data class NewsRun(val card: NewsCard, val source: DeskSource, val orders: List<OrderIntent>)

/**
 * Both rules run once over the same list of orders: the [lesson]'s own, or a news card's while [news]
 * is set. A card keeps the lesson chosen before it, so every run still names a lesson.
 */
class LessonRuns private constructor(val lesson: Lesson, val news: NewsRun?, val orders: List<OrderIntent>) {
    constructor(lesson: Lesson) : this(lesson, news = null, orders = lessonOrders(lesson.buyersReturn))

    constructor(lesson: Lesson, news: NewsRun) : this(lesson, news, news.orders)

    val keep: RunResult = runMarket(Rule.KEEP_TRADING, orders, LESSON_REFERENCE_PRICE)
    val pause: RunResult = runMarket(Rule.PAUSE_AND_REOPEN, orders, LESSON_REFERENCE_PRICE)
    val reopenAtMs: Long? = pause.events.filterIsInstance<Reopened>().firstOrNull()?.atMs

    fun inspect(orderId: Int): Inspection? {
        val order = orders.find { it.id == orderId } ?: return null
        val keepReceipt = keep.receipts[orderId] ?: return null
        val pauseReceipt = pause.receipts[orderId] ?: return null
        return Inspection(order, keepReceipt, pauseReceipt)
    }
}

/**
 * The lesson that every window shows. It is plain snapshot state, so a pinch in the volume or a
 * reset from its controls reaches an open receipt window on the next frame without any polling.
 */
class LessonSession {
    var runs by mutableStateOf(LessonRuns(Lesson.BuyersComeBack))
        private set
    var phase by mutableStateOf(LessonPhase.Predicting)
        private set
    var guess by mutableStateOf<PriceMove?>(null)
        private set

    /** One clock for both exchanges. */
    var elapsedMs by mutableLongStateOf(0L)
        private set
    var selectedId by mutableIntStateOf(DEMO_ORDER_ID)
        private set

    /** How many sell waves have started. "Try again" returns to predicting but never lowers it. */
    var wavesStarted = 0
        private set

    /**
     * The surface whose driver moves the clock and whose card takes the learner's input. The host
     * hands it over on Stage entry and exit, and a handoff keeps every choice the learner made.
     */
    var activeSurface: LessonSurface
        get() = drivingSurface
        set(value) {
            if (value == drivingSurface) return
            drivingSurface = value
            currentGeneration++
        }

    private var drivingSurface by mutableStateOf(LessonSurface.HOME_VOLUME)

    /**
     * Advances with every sell wave and every surface handoff. A driver plays one generation, so a
     * frame it was already waiting for when either happened can never move the clock.
     */
    private var currentGeneration by mutableIntStateOf(0)

    /** The newest driver of the current generation, the only one allowed to move the clock. */
    private var clockOwner: Any? = null

    /** Receipts only exist once the whole sell wave has played. */
    val canInspect: Boolean get() = phase == LessonPhase.Finished

    val inspection: Inspection? get() = if (canInspect) runs.inspect(selectedId) else null

    val verdict: Verdict?
        get() {
            val guess = guess
            val demo = if (canInspect) runs.inspect(DEMO_ORDER_ID) else null
            return if (guess != null && demo != null) Verdict(guess, demo.keep, demo.pause) else null
        }

    fun chooseLesson(lesson: Lesson) {
        if (runs.news == null && lesson == runs.lesson) return
        runs = LessonRuns(lesson)
        restart()
    }

    /**
     * The one way a news desk reaches the books: both exchanges take [run]'s orders and the learner
     * starts again from the prediction. Callers pass only validated desks, and a desk that arrives by
     * itself after a wave has started waits for the learner's tap instead.
     */
    fun installDesk(run: NewsRun) {
        runs = LessonRuns(runs.lesson, run)
        restart()
    }

    fun predict(move: PriceMove) {
        if (phase == LessonPhase.Predicting) guess = move
    }

    fun startSellWave() {
        if (phase != LessonPhase.Predicting || guess == null) return
        phase = LessonPhase.Playing
        wavesStarted++
        currentGeneration++
    }

    fun select(orderId: Int) {
        if (canInspect) selectedId = orderId
    }

    /** Clears the clock, the prediction and the selection, and with them any receipt on show. */
    fun restart() {
        phase = LessonPhase.Predicting
        guess = null
        elapsedMs = 0
        selectedId = DEMO_ORDER_ID
    }

    /** The generation [surface] should play now, or null while it must leave the clock alone. */
    internal fun playbackGenerationFor(surface: LessonSurface): Int? =
        if (phase == LessonPhase.Playing && surface == activeSurface) currentGeneration else null

    /**
     * Advances the clock with the monotonic frame clock while [generation] is current and no newer
     * driver has started, calling [onReopen] once as the clock passes the reopening. The first frame
     * is the time origin, so a driver started after a stop or a handoff skips the time away. However
     * the call ends, the clock stays where it is.
     */
    suspend fun play(generation: Int, onReopen: () -> Unit) {
        if (!isCurrent(generation)) return
        val driver = Any()
        clockOwner = driver
        val resumedFromMs = elapsedMs
        val originNanos = withFrameNanos { it }
        while (drives(driver, generation)) {
            val nowMs = withFrameNanos { frameNanos -> resumedFromMs + (frameNanos - originNanos) / 1_000_000 }
            // A retry, a lesson switch, a handoff or a newer driver can land while the frame is pending.
            if (!drives(driver, generation)) return
            advanceTo(nowMs, onReopen)
        }
    }

    private fun isCurrent(generation: Int) = generation == currentGeneration && phase == LessonPhase.Playing

    private fun drives(driver: Any, generation: Int) = clockOwner === driver && isCurrent(generation)

    private fun advanceTo(nowMs: Long, onReopen: () -> Unit) {
        val previousMs = elapsedMs
        elapsedMs = nowMs.coerceAtMost(LESSON_END_MS)
        val reopenAtMs = runs.reopenAtMs
        if (reopenAtMs != null && reopenAtMs > previousMs && reopenAtMs <= elapsedMs) onReopen()
        if (elapsedMs == LESSON_END_MS) phase = LessonPhase.Finished
    }
}

/**
 * Plays the sell wave from [surface] while it is the session's active surface and its window is
 * started. A handoff, a stop or a new wave cancels this driver and keeps the lesson time, and the
 * next driver resumes from a fresh frame. [onReopen] runs once per wave, at the live reopening.
 */
@Composable
fun LessonPlaybackDriver(session: LessonSession, surface: LessonSurface, onReopen: () -> Unit) {
    val generation = session.playbackGenerationFor(surface) ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnReopen by rememberUpdatedState(onReopen)
    LaunchedEffect(session, generation, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            session.play(generation, onReopen = { currentOnReopen() })
        }
    }
}

/** Provided once in mainApp to every window, so all windows share one session. */
val LocalLessonSession = staticCompositionLocalOf<LessonSession> { error("No LessonSession provided") }
