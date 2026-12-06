package phd.nikhil.secondbell.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import phd.nikhil.secondbell.market.LESSON_REFERENCE_PRICE
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Receipt
import phd.nikhil.secondbell.market.Reopened
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.RunResult
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.market.runMarket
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

/** Both rules run once over the same list of orders. */
class LessonRuns(val lesson: Lesson) {
    val orders: List<OrderIntent> = lessonOrders(lesson.buyersReturn)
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
        if (lesson == runs.lesson) return
        runs = LessonRuns(lesson)
        restart()
    }

    fun predict(move: PriceMove) {
        if (phase == LessonPhase.Predicting) guess = move
    }

    fun startSellWave() {
        if (phase == LessonPhase.Predicting && guess != null) phase = LessonPhase.Playing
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

    /**
     * Advances the clock with the monotonic frame clock until the lesson ends, calling [onReopen]
     * once as the clock passes the reopening. A cancelled call resumes from where it stopped.
     * A restart or a lesson switch ends the call without touching the clock.
     */
    suspend fun play(onReopen: () -> Unit) {
        val playedRuns = runs
        val resumedFromMs = elapsedMs
        val startNanos = withFrameNanos { it }
        while (isPlaying(playedRuns)) {
            val nowMs = withFrameNanos { frameNanos -> resumedFromMs + (frameNanos - startNanos) / 1_000_000 }
            // A restart or a lesson switch can land while the frame is pending, before this call is cancelled.
            if (!isPlaying(playedRuns)) return
            advanceTo(nowMs, onReopen)
        }
    }

    private fun isPlaying(playedRuns: LessonRuns) = runs === playedRuns && phase == LessonPhase.Playing

    private fun advanceTo(nowMs: Long, onReopen: () -> Unit) {
        val previousMs = elapsedMs
        elapsedMs = nowMs.coerceAtMost(LESSON_END_MS)
        val reopenAtMs = runs.reopenAtMs
        if (reopenAtMs != null && reopenAtMs > previousMs && reopenAtMs <= elapsedMs) onReopen()
        if (elapsedMs == LESSON_END_MS) phase = LessonPhase.Finished
    }
}

/** Provided once in mainApp to every window, so all windows share one session. */
val LocalLessonSession = staticCompositionLocalOf<LessonSession> { error("No LessonSession provided") }
