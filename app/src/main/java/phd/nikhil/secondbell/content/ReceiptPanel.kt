package phd.nikhil.secondbell.content

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import phd.nikhil.secondbell.market.FillStatus
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Receipt
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.Side
import kotlinx.coroutines.delay
import java.util.Locale

/** ID of the planar receipt window declared in mainApp. */
const val RECEIPTS_WINDOW_ID = "Receipts"

/** Opening with a fixed tag reuses the window, so pinches and reopens never pile up copies. */
private const val RECEIPTS_TAG = "linked"

/**
 * How long a requested receipt window may take to start before the request counts as failed or
 * cancelled. The navigator reports neither, and a cold open took about 9 s on the emulator.
 */
internal const val RECEIPT_OPEN_TIMEOUT_MS = 15_000L

/** Below this width the two exchange receipts stack instead of sitting side by side. */
private val SideBySideMinWidth = 560.dp

/**
 * The receipt window as taps in the volume and the window's own lifecycle report it. Only one open
 * request is in flight: while it is pending, more taps just change the shared selection, which the
 * receipt shows once it starts. A visible receipt follows the selection by itself, so it is never
 * pulled forward again.
 */
class ReceiptWindow(private val uptimeMs: () -> Long = SystemClock::uptimeMillis) {
    private sealed interface State {
        data object Closed : State
        data class Opening(val requestedAtMs: Long) : State
        data object Visible : State
    }

    // Compose state, so a card that says the receipt is on its way changes as soon as the window starts.
    private var state: State by mutableStateOf(State.Closed)

    /** True from an open request until the window starts, stops or the request times out. */
    fun isOpening(): Boolean = openingTimeLeftMs()?.let { it > 0 } ?: false

    /** How long a pending open request has left before it counts as failed, or null when none is pending. */
    internal fun openingTimeLeftMs(): Long? =
        (state as? State.Opening)?.let { (it.requestedAtMs + RECEIPT_OPEN_TIMEOUT_MS - uptimeMs()).coerceAtLeast(0) }

    /** Opens the receipt window unless it is visible or a recent request is still opening it. */
    fun show(navigator: SpatialNavigator) {
        if (!needsOpenRequest()) return
        state = State.Opening(requestedAtMs = uptimeMs())
        navigator.openWindowContainer(id = RECEIPTS_WINDOW_ID, tag = RECEIPTS_TAG)
    }

    /** Called from the receipt window's content: the window counts as visible from its start to its stop. */
    @Composable
    fun TrackVisibility() {
        LifecycleStartEffect(this) {
            onStarted()
            onStopOrDispose { onStopped() }
        }
    }

    internal fun onStarted() {
        state = State.Visible
    }

    internal fun onStopped() {
        state = State.Closed
    }

    private fun needsOpenRequest(): Boolean = when (val current = state) {
        State.Closed -> true
        is State.Opening -> uptimeMs() - current.requestedAtMs >= RECEIPT_OPEN_TIMEOUT_MS
        State.Visible -> false
    }
}

/** The app's one receipt window, for cards that say a requested receipt is still opening. */
val LocalReceiptWindow = staticCompositionLocalOf<ReceiptWindow?> { null }

/**
 * Whether [ReceiptWindow.isOpening], read so the caller recomposes when the window starts and again when a
 * request that never started times out. A cold open took about 9 s on the emulator, so the card says so at once.
 */
@Composable
fun ReceiptWindow.isOpeningNow(): Boolean {
    var checks by remember { mutableIntStateOf(0) }
    val opening = checks >= 0 && isOpening()
    LaunchedEffect(opening, checks) {
        // Nothing to wait for once the request has started, stopped or already timed out.
        val left = openingTimeLeftMs()?.takeIf { it > 0 } ?: return@LaunchedEffect
        delay(left + 1)
        checks++
    }
    return opening
}

/** The selected order's receipts from both exchanges, or a neutral prompt until the sell wave ends. */
@Composable
fun ReceiptPanel() {
    val session = LocalLessonSession.current
    val inspection = session.inspection
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (inspection == null) {
            AwaitingInspection(title = session.runs.news?.card?.headline ?: session.runs.lesson.title)
        } else {
            OrderSummary(inspection.order)
            ExchangeReceipts(inspection)
            Text(text = "Pinch another ticket to inspect it.", style = PicoTheme.typography.bodyLarge)
        }
    }
}

/** Shown before the wave ends, so Try again or a lesson switch clears an open receipt at once. */
@Composable
private fun AwaitingInspection(title: String) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text = "Receipts", style = PicoTheme.typography.headlineMedium)
        Text(
            text = "$title: when the sell wave ends, pinch a ticket to see what that order got on " +
                "each exchange.",
            style = PicoTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun OrderSummary(order: OrderIntent) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = "Receipt for ${order.trader}", style = PicoTheme.typography.headlineMedium)
        Text(text = order.description(), style = PicoTheme.typography.bodyLarge)
        Text(text = "The same order went to both exchanges.", style = PicoTheme.typography.bodyLarge)
    }
}

/** Side by side when there is room, otherwise stacked, so a compact window reflows instead of clipping. */
@Composable
private fun ExchangeReceipts(inspection: Inspection) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= SideBySideMinWidth) {
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                ExchangeReceipt(Rule.KEEP_TRADING, inspection.keep, Modifier.weight(1f))
                ExchangeReceipt(Rule.PAUSE_AND_REOPEN, inspection.pause, Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                ExchangeReceipt(Rule.KEEP_TRADING, inspection.keep)
                ExchangeReceipt(Rule.PAUSE_AND_REOPEN, inspection.pause)
            }
        }
    }
}

@Composable
private fun ExchangeReceipt(rule: Rule, receipt: Receipt, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = rule.receiptTitle, style = PicoTheme.typography.titleLarge)
        receiptLines(receipt).forEach { line -> Text(text = line, style = PicoTheme.typography.bodyLarge) }
    }
}

/** States a price and a wait only for shares that actually traded. */
private fun receiptLines(receipt: Receipt): List<String> {
    val shares = "${receipt.filled} of ${receipt.qty} shares"
    val price = receipt.avgPrice?.let { "Average price ${centsToDollarText(it)}" }
    val wait = receipt.waitMs?.let(::millisToSecondsText)
    return when (receipt.status) {
        FillStatus.FILLED -> listOfNotNull("Filled $shares", price, wait?.let { "Wait $it" })
        FillStatus.PARTLY_FILLED -> listOfNotNull("Partly filled: $shares", price, wait?.let { "Time to last fill $it" })
        FillStatus.NOT_FILLED ->
            listOf("Not filled: $shares", "Not filled by lesson end; no execution price or time to fill.")
    }
}

/** A one line outcome such as "Keep trading: $96.00 after 0.0 s". */
internal fun outcomeLine(rule: Rule, receipt: Receipt): String {
    val price = receipt.avgPrice
    val wait = receipt.waitMs
    val outcome = when {
        price == null || wait == null -> "not filled"
        receipt.status == FillStatus.PARTLY_FILLED ->
            "${centsToDollarText(price)} for ${receipt.filled} of ${receipt.qty} shares, " +
                "last fill after ${millisToSecondsText(wait)}"
        else -> "${centsToDollarText(price)} after ${millisToSecondsText(wait)}"
    }
    return "${rule.receiptTitle}: $outcome"
}

private fun centsToDollarText(cents: Double): String = "\$%,.2f".format(Locale.US, cents / 100)

internal fun millisToSecondsText(ms: Long): String = "%.1f s".format(Locale.US, ms / 1000.0)

private val Rule.receiptTitle: String
    get() = when (this) {
        Rule.KEEP_TRADING -> "Keep trading"
        Rule.PAUSE_AND_REOPEN -> "Pause and reopen"
    }

private fun OrderIntent.description(): String {
    val action = if (side == Side.SELL) "Sell" else "Buy"
    val terms = limit?.let { "with a limit of ${centsToDollarText(it.toDouble())}" } ?: "at the market price"
    return "$action $qty shares $terms, sent at ${millisToSecondsText(atMs)}."
}
