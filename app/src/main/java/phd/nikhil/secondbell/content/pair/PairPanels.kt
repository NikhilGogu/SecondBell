package phd.nikhil.secondbell.content.pair

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import phd.nikhil.secondbell.content.BookSnapshot
import phd.nikhil.secondbell.content.DepthLevel
import phd.nikhil.secondbell.content.OrderProgress
import phd.nikhil.secondbell.content.QueuedShares
import phd.nikhil.secondbell.content.TradingPhase
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.Side
import phd.nikhil.secondbell.market.Traded
import kotlin.math.roundToInt

/** A 2D panel of the pair. Hosts register one attachment panel per key and bind its entity to the rig. */
internal sealed interface PairPanel {
    data class Header(val rule: Rule) : PairPanel

    data class Ladder(val rule: Rule) : PairPanel

    /** The selected trader's name, riding with its ticket or beside its resting depth. */
    data class Tag(val rule: Rule) : PairPanel

    data class Ticket(val orderId: Int) : PairPanel

    data object ShelfLabel : PairPanel
}

internal val PairPanels: List<PairPanel> =
    Rule.entries.flatMap { listOf(PairPanel.Header(it), PairPanel.Ladder(it), PairPanel.Tag(it)) } +
        PairPanel.ShelfLabel +
        TicketIds.map(PairPanel::Ticket)

internal val BuyColor = Color(0xFF35B6A5)
internal val SellColor = Color(0xFFEF7A63)
internal val SelectedColor = Color(0xFFFFC94A)
private val TradingColor = Color(0xFF8BD69B)
private val PausedColor = Color(0xFFFF8A65)
private val ReopenedColor = Color(0xFF7FB8F5)

/** Dark and nearly opaque, so the light text on the books keeps its contrast in any room. */
private val PanelSurface = Color(0xF2161D23)
private val PanelShape = RoundedCornerShape(20.dp)
private val DividerColor = Color(0x40FFFFFF)
private val TicketColor = Color(0xE6263238)
private val TicketEdge = Color(0x66FFFFFF)
private val TagColor = Color(0x33FFFFFF)
private val SubtleText = Color(0xFFD5DDE2)
private val Ink = Color(0xFF1C1B1F)

/**
 * The content of [panel] in [frame]. [elapsedMs] is read only by the pause countdown, and [onSelect]
 * receives the order ID of an inspected ticket.
 */
@Composable
internal fun PairPanelContent(panel: PairPanel, frame: PairFrame, elapsedMs: () -> Long, onSelect: (Int) -> Unit) {
    when (panel) {
        is PairPanel.Header -> StandHeader(panel.rule, frame.standFor(panel.rule).book, elapsedMs)
        is PairPanel.Ladder -> LadderPanel(frame.standFor(panel.rule).book, frame.orders, frame.selectedId)
        is PairPanel.Tag -> SelectedTag(frame.taggedTrader(panel.rule))
        is PairPanel.Ticket -> frame.orders[panel.orderId]?.let { order ->
            TicketCard(
                order = order,
                selected = order.id == frame.selectedId,
                enabled = frame.canInspect,
                onInspect = { onSelect(order.id) },
            )
        }
        PairPanel.ShelfLabel -> ShelfLabel(frame.pause.book.queued)
    }
}

/** The rule, its phase and why prices move the way they do. [elapsedMs] is read only for the countdown. */
@Composable
private fun StandHeader(rule: Rule, book: BookSnapshot, elapsedMs: () -> Long) {
    Column(
        modifier = Modifier
            .size(StandWidth, HeaderHeight)
            .background(PanelSurface, PanelShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = rule.title,
                color = Color.White,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            PhaseChip(book.phase)
        }
        for (line in phaseLines(rule, book.phase, elapsedMs)) Caption(line, Color.White)
        Caption(lastTradeLine(book.lastTrade), SubtleText)
    }
}

@Composable
private fun PhaseChip(phase: TradingPhase) {
    val (label, color) = when (phase) {
        TradingPhase.Continuous -> "Trading" to TradingColor
        is TradingPhase.Paused -> "Paused" to PausedColor
        is TradingPhase.Reopened -> "Reopened" to ReopenedColor
    }
    Text(
        text = label,
        color = Ink,
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .background(color, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 3.dp),
    )
}

/** Explanatory text: large enough to read at the fitted scale, and worded to fit in two lines. */
@Composable
private fun Caption(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = 18.sp,
        lineHeight = 22.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun TraderTag(name: String, selected: Boolean) {
    Text(
        text = name,
        color = if (selected) Ink else Color.White,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .background(if (selected) SelectedColor else TagColor, RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/**
 * Rows line up with the 3D bars in front: asks above the shelf row, bids below, best prices nearest
 * it. The follow row under the bids belongs to the selected trader.
 */
@Composable
private fun LadderPanel(book: BookSnapshot, orders: Map<Int, OrderIntent>, selectedId: Int) {
    Column(Modifier.width(StandWidth).background(PanelSurface, PanelShape)) {
        for (slot in AskRows - 1 downTo 0) LadderRow(Side.SELL, book.asks.getOrNull(slot), orders, selectedId)
        // The pause stand's waiting shelf and its label stand in front of this row.
        Spacer(Modifier.height(ShelfRowHeight))
        for (slot in 0 until BidRows) LadderRow(Side.BUY, book.bids.getOrNull(slot), orders, selectedId)
        FollowRow(orders[selectedId], book.progress[selectedId])
    }
}

@Composable
private fun LadderRow(side: Side, level: DepthLevel?, orders: Map<Int, OrderIntent>, selectedId: Int) {
    Row(
        modifier = Modifier.height(RowHeight).width(TextColumnWidth).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (level != null) {
            // As large as the columns allow. Measured on a 2160 px emulator capture, "100.00" at 15 sp took
            // about 47 of its 52 dp and "2000" about 31 of its 40 dp, so 16 sp still fits; the tag keeps the rest.
            Text(
                text = side.verb,
                color = side.color,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(32.dp),
            )
            Text(
                text = formatPrice(level.price),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(52.dp),
            )
            Text(
                text = "${level.qty}",
                color = SubtleText,
                fontSize = 16.sp,
                modifier = Modifier.width(40.dp),
            )
            val taggedId = selectedId.takeIf { it in level.orderIds }
                ?: level.orderIds.firstOrNull { it in TicketIds }
            taggedId?.let { id -> orders[id]?.let { TraderTag(it.trader, selected = id == selectedId) } }
        }
    }
}

/** What the followed trader has on this exchange. Its fill slot is on the right, in front. */
@Composable
private fun FollowRow(order: OrderIntent?, progress: OrderProgress?) {
    Row(
        modifier = Modifier
            .size(StandWidth, FollowRowHeight)
            .drawBehind { drawLine(DividerColor, Offset.Zero, Offset(size.width, 0f), strokeWidth = 1.dp.toPx()) }
            .padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (order == null) {
            Caption("Pinch a ticket to follow a trader", SubtleText)
        } else {
            TraderTag(order.trader, selected = true)
            Text(
                text = followStatus(order, progress),
                color = Color.White,
                fontSize = 18.sp,
                lineHeight = 22.sp,
                maxLines = 1,
            )
        }
    }
}

/**
 * One trader's order, which is an "Inspect" button while [enabled]. The selected ticket can be
 * inspected too, so selection is its state rather than a radio button that offers no action.
 */
@Composable
private fun TicketCard(order: OrderIntent, selected: Boolean, enabled: Boolean, onInspect: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val ink = if (selected) Ink else Color.White
    Column(
        modifier = Modifier
            .size(TicketWidth, TicketHeight)
            .clip(shape)
            .background(if (selected) SelectedColor else TicketColor)
            .border(if (selected) 3.dp else 1.dp, if (selected) Color.White else TicketEdge, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onInspect)
            // The button keeps its role, action and enabled state from clickable; the card's text below
            // would otherwise be read again after its one name.
            .clearAndSetSemantics {
                contentDescription = inspectLabel(order)
                stateDescription = if (selected) "Selected" else "Not selected"
            }
            .padding(horizontal = TicketPaddingX, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // The rail spans the whole canvas, so tickets cannot widen. The emulator's 6.3.1 cold run of 15 Dec showed
        // that a size picked by estimate can wrap: "at market" broke after "at" and the word was lost. So no line
        // may wrap, and the three short lines shrink in steps from 16 sp until they fit, measured with the real font.
        val (trader, size, limit, time) = ticketLines(order)
        Text(
            text = trader,
            color = ink,
            fontSize = 20.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
        for (line in listOf(size, limit, time)) {
            Text(
                text = line,
                color = ink,
                autoSize = TicketLineSize,
                lineHeight = 19.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** The ticket text's side padding, so its lines have [TicketWidth] less twice this to fit in. */
internal val TicketPaddingX = 8.dp

/** The largest size each short ticket line may take, and the smallest it may shrink to. */
internal const val TICKET_LINE_MAX_SP = 16f
internal const val TICKET_LINE_MIN_SP = 11f
private val TicketLineSize =
    TextAutoSize.StepBased(minFontSize = TICKET_LINE_MIN_SP.sp, maxFontSize = TICKET_LINE_MAX_SP.sp, stepSize = 0.5.sp)

/** A ticket's four lines: the trader, the side and size, the limit, and when the order is sent. */
internal fun ticketLines(order: OrderIntent): List<String> = listOf(
    order.trader,
    "${order.side.verb} ${order.qty}",
    order.limit?.let { "at ${formatPrice(it)}" } ?: "at market",
    formatSeconds(order.atMs),
)

/** Names the waiting shelf and totals what waits on it, so its blocks never read as resting depth. */
@Composable
private fun ShelfLabel(queued: List<QueuedShares>) {
    Column(
        modifier = Modifier
            .size(ShelfLabelWidth, ShelfLabelHeight)
            .background(PanelSurface, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "Waiting for auction",
            color = Color.White,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(text = waitingTotals(queued), color = SubtleText, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 1)
    }
}

/**
 * The selected trader's name on its 3D ticket or resting depth, or nothing when [trader] is null.
 * The follow row already says who is followed, so the tag stays out of the semantics tree.
 */
@Composable
private fun SelectedTag(trader: String?) {
    Box(
        modifier = Modifier.size(TagWidth, TagHeight).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (trader != null) {
            Text(
                text = trader,
                color = Ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier
                    .background(SelectedColor, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 1.dp),
            )
        }
    }
}

/** The one name a ticket's button announces. */
internal fun inspectLabel(order: OrderIntent) = "Inspect ${order.trader}"

private val Rule.title: String
    get() = when (this) {
        Rule.KEEP_TRADING -> "Keep trading"
        Rule.PAUSE_AND_REOPEN -> "Pause and reopen"
    }

private val Side.verb: String get() = if (this == Side.BUY) "Buy" else "Sell"

private val Side.color: Color get() = if (this == Side.BUY) BuyColor else SellColor

/** Prices are whole cents, so formatting stays exact: 9950 becomes "99.50". */
private fun formatPrice(cents: Int) = "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"

private fun formatSeconds(ms: Long) = "${ms / 1000}.${ms % 1000 / 100} s"

/** Rounds up, so the countdown never reads 0.0 s while trading is still paused. */
private fun formatCountdown(ms: Long) = formatSeconds((ms + 99) / 100 * 100)

/** Header captions, worded so that with the last trade they never need more than three lines. */
internal fun phaseLines(rule: Rule, phase: TradingPhase, elapsedMs: () -> Long): List<String> = when (phase) {
    TradingPhase.Continuous -> listOf(
        when (rule) {
            Rule.KEEP_TRADING -> "Orders match on arrival when prices cross"
            Rule.PAUSE_AND_REOPEN -> "Orders match when prices cross; a would-be trade outside the band starts the pause"
        },
    )
    is TradingPhase.Paused -> listOf(
        "Reopening auction in ${formatCountdown(phase.remainingMsAt(elapsedMs()))}",
        "Continuous-trading band: ${formatPrice(phase.bandLow)} to ${formatPrice(phase.bandHigh)}",
    )
    is TradingPhase.Reopened -> listOf(
        "Auction at ${formatSeconds(phase.atMs)}: ${phase.volume} traded at ${formatPrice(phase.price)}",
    )
}

private fun lastTradeLine(trade: Traded?): String {
    if (trade == null) return "No trades yet"
    val auction = if (trade.inAuction) " (auction)" else ""
    return "Last trade at ${formatSeconds(trade.atMs)}: ${trade.qty} at ${formatPrice(trade.price)}$auction"
}

internal fun followStatus(order: OrderIntent, progress: OrderProgress?): String {
    val pastTense = if (order.side == Side.BUY) "bought" else "sold"
    val avgPrice = progress?.avgPrice?.let { formatPrice(it.roundToInt()) }
    return when {
        progress == null -> "not sent yet"
        progress.queuedQty > 0 -> "${progress.queuedQty} waiting for the auction"
        progress.restingPrice != null -> buildString {
            append("${progress.restingQty} resting at ${formatPrice(progress.restingPrice)}")
            if (progress.filledQty > 0) append(", ${progress.filledQty} filled")
        }
        avgPrice != null -> "$pastTense ${progress.filledQty} of ${order.qty} at $avgPrice"
        progress.cancelledQty > 0 -> "found nobody to trade with"
        else -> "sent"
    }
}

/** What the shelf holds, by side. */
internal fun waitingTotals(queued: List<QueuedShares>): String {
    if (queued.isEmpty()) return "Nothing waiting"
    val selling = queued.filter { it.side == Side.SELL }.sumOf { it.qty }
    val buying = queued.filter { it.side == Side.BUY }.sumOf { it.qty }
    return "Sell $selling, buy $buying"
}
