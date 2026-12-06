package phd.nikhil.secondbell.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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
import java.util.Locale

/** ID of the planar receipt window declared in mainApp. */
const val RECEIPTS_WINDOW_ID = "Receipts"

/** Opening with a fixed tag reuses the window, so pinches and reopens never pile up copies. */
private const val RECEIPTS_TAG = "linked"

/**
 * Whether the receipt window is on show, as its own lifecycle reports it. A visible receipt already
 * follows the shared selection, so it is opened only while hidden and never pulled forward again.
 */
class ReceiptWindow {
    private var isVisible = false

    /** Opens the receipt window, or leaves a visible one where the learner put it. */
    fun show(navigator: SpatialNavigator) {
        if (!isVisible) navigator.openWindowContainer(id = RECEIPTS_WINDOW_ID, tag = RECEIPTS_TAG)
    }

    /** Called from the receipt window's content: the window counts as visible from its start to its stop. */
    @Composable
    fun TrackVisibility() {
        LifecycleStartEffect(this) {
            isVisible = true
            onStopOrDispose { isVisible = false }
        }
    }
}

/** The selected order's receipts from both exchanges, side by side. */
@Composable
fun ReceiptPanel() {
    val inspection = LocalLessonSession.current.inspection
    Column(
        modifier = Modifier.fillMaxSize().padding(40.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        if (inspection == null) {
            Text(text = "Receipts", style = PicoTheme.typography.headlineSmall)
            Text(
                text = "When the sell wave ends, pinch a ticket to see what that order got on each exchange.",
                style = PicoTheme.typography.bodyLarge,
            )
        } else {
            OrderSummary(inspection.order)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                ExchangeReceipt(Rule.KEEP_TRADING, inspection.keep, Modifier.weight(1f))
                ExchangeReceipt(Rule.PAUSE_AND_REOPEN, inspection.pause, Modifier.weight(1f))
            }
            Text(text = "Pinch another ticket to inspect it.", style = PicoTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun OrderSummary(order: OrderIntent) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = "Receipt for ${order.trader}", style = PicoTheme.typography.headlineSmall)
        Text(text = order.description(), style = PicoTheme.typography.bodyLarge)
        Text(text = "The same order went to both exchanges.", style = PicoTheme.typography.bodyMedium)
    }
}

@Composable
private fun ExchangeReceipt(rule: Rule, receipt: Receipt, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = rule.receiptTitle, style = PicoTheme.typography.titleMedium)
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
