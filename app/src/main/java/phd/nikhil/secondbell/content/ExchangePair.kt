package phd.nikhil.secondbell.content

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.RunResult
import phd.nikhil.secondbell.market.Side
import phd.nikhil.secondbell.market.Traded
import kotlin.math.roundToInt

/** The ten tickets a viewer can follow: sellers S1 to S8, then the resting bids Bid6 and Bid8. */
private val TicketIds = (1..8).toList() + listOf(106, 108)

/**
 * Shares that fill a whole depth bar: Bid9's 2,000, the deepest level in either lesson. Both books
 * share this scale, so bars compare across exchanges and none is clipped.
 */
internal const val DEPTH_FULL_SCALE_SHARES = 2_000

/**
 * Two miniature exchanges fed the same orders, side by side: one keeps trading, the other pauses
 * and reopens with an auction. Each shows only what has happened by [elapsedMs]. While [canInspect]
 * is true, each of the ten tickets in front is an "Inspect" button: pinching it calls [onSelect] with
 * its order ID, whether or not it is already selected, and both exchanges then follow that trader.
 *
 * The scene is laid out for 920 x 616 dp and scales down to fit the size [modifier] gives it.
 */
@Composable
fun ExchangePair(
    orders: List<OrderIntent>,
    keep: RunResult,
    pause: RunResult,
    elapsedMs: Long,
    selectedId: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    canInspect: Boolean = true,
) {
    val ordersById = remember(orders) { orders.associateBy { it.id } }
    val keepBook = rememberBookAt(orders, keep, elapsedMs)
    val pauseBook = rememberBookAt(orders, pause, elapsedMs)
    // Panels and entities read the frame through this state, so a recomposition never leaves them
    // stale. It stays equal between market events, so the frames in between cost nothing.
    val frame by rememberUpdatedState(PairFrame(keepBook, pauseBook, ordersById, selectedId, canInspect))
    // Only the pause countdown reads the clock on every frame.
    val clock by rememberUpdatedState(elapsedMs)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val metersPerDp = LocalPhysicalLengthConverter.current.dpToLength(1.dp, LengthUnit.Meters)
    val scene = remember(metersPerDp) { PairScene(metersPerDp) }
    DisposableEffect(scene) { onDispose { scene.destroy() } }

    val density = LocalDensity.current
    var fitScale by remember { mutableFloatStateOf(1f) }

    SpatialView(
        modifier = modifier.onSizeChanged { size ->
            if (size.width > 0 && size.height > 0) {
                fitScale = with(density) {
                    minOf(size.width.toDp() / CanvasWidth, size.height.toDp() / CanvasHeight)
                }
            }
        },
        attachments = {
            for (rule in Rule.entries) {
                AttachmentPanel(PanelId.Header(rule)) {
                    StandHeader(rule, frame.bookFor(rule), elapsedMs = { clock })
                }
                AttachmentPanel(PanelId.Ladder(rule)) {
                    LadderPanel(frame.bookFor(rule), frame.orders, frame.selectedId)
                }
            }
            for (id in TicketIds) {
                AttachmentPanel(PanelId.Ticket(id)) {
                    frame.orders[id]?.let { order ->
                        TicketCard(
                            order = order,
                            selected = id == frame.selectedId,
                            enabled = frame.canInspect,
                            onInspect = { currentOnSelect(id) },
                        )
                    }
                }
            }
        },
        update = { content, attachments ->
            scene.attach(content, attachments)
            scene.show(frame, fitScale)
        },
        initial = { content, attachments -> scene.attach(content, attachments) },
    )
}

/** Folds [run] again only when [elapsedMs] reaches another of its events, not on every frame. */
@Composable
private fun rememberBookAt(orders: List<OrderIntent>, run: RunResult, elapsedMs: Long): BookSnapshot {
    val eventCount = run.eventCountAt(elapsedMs)
    return remember(orders, run, eventCount) { projectBook(orders, run, elapsedMs) }
}

/** Everything both exchanges show at one moment, and whether their tickets can be inspected yet. */
private data class PairFrame(
    val keep: BookSnapshot,
    val pause: BookSnapshot,
    val orders: Map<Int, OrderIntent>,
    val selectedId: Int,
    val canInspect: Boolean,
) {
    fun bookFor(rule: Rule): BookSnapshot = when (rule) {
        Rule.KEEP_TRADING -> keep
        Rule.PAUSE_AND_REOPEN -> pause
    }
}

private sealed interface PanelId {
    data class Header(val rule: Rule) : PanelId
    data class Ladder(val rule: Rule) : PanelId
    data class Ticket(val orderId: Int) : PanelId
}

/** A point or a size in the dp layout. It becomes meters only when it reaches the scene. */
private data class Dp3(val x: Dp, val y: Dp, val z: Dp)

// Scene layout in dp around the centre of the SpatialView: +x right, +y up, +z towards the viewer.
// From the top: each stand's header, then its ladder (asks, auction gap, bids, follow row), then the
// shared ticket rail in front.
private val CanvasWidth = 920.dp
private val CanvasHeight = 616.dp
private val StandWidth = 440.dp
private val StandCenterX = 232.dp
private val HeaderHeight = 136.dp
private val PanelGap = 6.dp
private val RowHeight = 24.dp
private val MidGap = 40.dp
private val FollowRowHeight = 32.dp
private const val AskRows = 3
private const val BidRows = 9
private val LadderHeight = RowHeight * (AskRows + BidRows) + MidGap + FollowRowHeight
private val HeaderY = CanvasHeight / 2 - HeaderHeight / 2
private val LadderTop = CanvasHeight / 2 - HeaderHeight - PanelGap
private val LadderBottom = LadderTop - LadderHeight
private val LadderPanelY = LadderTop - LadderHeight / 2
private val LadderMidY = LadderTop - RowHeight * AskRows - MidGap / 2
private val FollowRowY = LadderBottom + FollowRowHeight / 2
private val TextColumnWidth = 186.dp
private val BarStartX = -StandWidth / 2 + TextColumnWidth + 6.dp
private val MaxBarLength = 220.dp
private val MinBarLength = 4.dp
private val BarHeight = 18.dp
private val BarDepth = 18.dp
private val BarZ = 11.dp
private val QueueZ = 40.dp
private val QueueBlockHeight = 20.dp
private val QueueBlockDepth = 20.dp
private val QueueGap = 4.dp
private const val QueueSlots = 8
private val MarkerSize = Dp3(14.dp, 14.dp, 14.dp)
private val MarkerGap = 14.dp

/** Where the follow row keeps a filled order's outcome: right of its status text, apart from live depth. */
private val OutcomeX = 130.dp
private val OutcomeSize = Dp3(28.dp, BarHeight, BarDepth)
private val OutcomeCenter = Dp3(OutcomeX + OutcomeSize.x / 2, FollowRowY, BarZ)
private val OutcomeMarkerAt = Dp3(OutcomeX + OutcomeSize.x + MarkerGap, FollowRowY, BarZ)
private val PlinthSize = Dp3(StandWidth, 8.dp, 120.dp)
private val PlinthCenter = Dp3(0.dp, LadderBottom - 6.dp, 40.dp)
private val TicketWidth = 86.dp
private val TicketHeight = 104.dp
private val TicketGap = 6.dp
private val TicketRailY = -CanvasHeight / 2 + TicketHeight / 2
private val TicketRailZ = 110.dp

private fun standX(rule: Rule): Dp = when (rule) {
    Rule.KEEP_TRADING -> -StandCenterX
    Rule.PAUSE_AND_REOPEN -> StandCenterX
}

/** Slot 0 is the best price on each side, next to the gap where the auction queue sits. */
private fun askRowY(slot: Int): Dp = LadderMidY + MidGap / 2 + RowHeight * (slot + 0.5f)

private fun bidRowY(slot: Int): Dp = LadderMidY - MidGap / 2 - RowHeight * (slot + 0.5f)

private fun ticketX(index: Int): Dp = (TicketWidth + TicketGap) * (index - (TicketIds.size - 1) / 2f)

/** Depth bars and queue blocks share one length per share. */
private fun sharesLength(qty: Int): Dp = MaxBarLength * (qty.toFloat() / DEPTH_FULL_SCALE_SHARES)

private fun barLength(qty: Int): Dp = sharesLength(qty).coerceAtLeast(MinBarLength)

private val PanelLayout: Map<PanelId, Dp3> = buildMap {
    for (rule in Rule.entries) {
        put(PanelId.Header(rule), Dp3(standX(rule), HeaderY, 0.dp))
        put(PanelId.Ladder(rule), Dp3(standX(rule), LadderPanelY, 0.dp))
    }
    TicketIds.forEachIndexed { index, id ->
        put(PanelId.Ticket(id), Dp3(ticketX(index), TicketRailY, TicketRailZ))
    }
}

private val BuyColor = Color(0xFF35B6A5)
private val SellColor = Color(0xFFEF7A63)
private val SelectedColor = Color(0xFFFFC94A)
private val TradingColor = Color(0xFF8BD69B)
private val PausedColor = Color(0xFFFF8A65)
private val ReopenedColor = Color(0xFF7FB8F5)
private val PlinthColor = Color(0xFF3A4350)

/** Dark and nearly opaque, so the light text on the books keeps its contrast in any room. */
private val PanelSurface = Color(0xF2161D23)
private val PanelShape = RoundedCornerShape(20.dp)
private val DividerColor = Color(0x40FFFFFF)
private val TicketColor = Color(0xE6263238)
private val TicketEdge = Color(0x66FFFFFF)
private val TagColor = Color(0x33FFFFFF)
private val SubtleText = Color(0xFFD5DDE2)
private val Ink = Color(0xFF1C1B1F)

/** The 3D half of the pair. It is built once; time and selection only move, hide and recolour it. */
private class PairScene(private val metersPerDp: Float) {
    private val root = Entity()
    private val unitBox = MeshResource.createBox(Vector3(1f, 1f, 1f))
    private val unitSphere = MeshResource.createSphere(0.5f)
    private val buyMaterial = litMaterial(BuyColor)
    private val sellMaterial = litMaterial(SellColor)
    private val selectedMaterial = litMaterial(SelectedColor)
    private val markerMaterial = litMaterial(Color.White)
    private val plinthMaterial = litMaterial(PlinthColor)
    private val stands = Rule.entries.associateWith { Stand(standX(it)) }
    private val panels = mutableMapOf<PanelId, Entity>()
    private var attached = false

    /** The fit scale the scene and panels were last laid out at, or null before the first layout. */
    private var layoutScale: Float? = null

    /** Adds the scene and whichever attachment panels are ready. Safe to call on every update. */
    fun attach(content: SpatialViewContent, attachments: SpatialViewAttachments) {
        if (!attached) {
            content.addEntity(root)
            attached = true
        }
        if (panels.size == PanelLayout.size) return
        for (id in PanelLayout.keys - panels.keys) {
            val panel = attachments.entity(id) ?: continue
            content.addEntity(panel)
            panels[id] = panel
            layoutScale?.let { place(id, panel, it) }
        }
    }

    /** Rescales only after a resize; the stands then move only the parts whose place or colour changed. */
    fun show(frame: PairFrame, fitScale: Float) {
        if (fitScale != layoutScale) scaleTo(fitScale)
        for ((rule, stand) in stands) stand.show(frame.bookFor(rule), frame.selectedId)
    }

    fun destroy() {
        root.destroy()
    }

    private fun scaleTo(fitScale: Float) {
        layoutScale = fitScale
        root.transform.setScaleVector(Vector3(fitScale, fitScale, fitScale))
        for ((id, panel) in panels) place(id, panel, fitScale)
    }

    private fun place(id: PanelId, panel: Entity, fitScale: Float) {
        panel.transform
            .setPosition(PanelLayout.getValue(id).toMeters(fitScale))
            .setScaleVector(Vector3(fitScale, fitScale, fitScale))
    }

    private fun Dp3.toMeters(scale: Float = 1f): Vector3 {
        val perDp = metersPerDp * scale
        return Vector3(x.value * perDp, y.value * perDp, z.value * perDp)
    }

    private fun materialFor(side: Side) = if (side == Side.BUY) buyMaterial else sellMaterial

    /**
     * One exchange: depth bars over a plinth, a queue shelf in the gap, an outcome slot in the follow
     * row, and a marker for the selected order.
     */
    private inner class Stand(centerX: Dp) {
        private val origin = Entity()
        private val askBars = List(AskRows) { Block(unitBox, sellMaterial) }
        private val bidBars = List(BidRows) { Block(unitBox, buyMaterial) }
        private val queueBlocks = List(QueueSlots) { Block(unitBox, sellMaterial) }
        private val outcomeBlock = Block(unitBox, selectedMaterial)
        private val marker = Block(unitSphere, markerMaterial)

        init {
            root.addChild(origin)
            origin.transform.setPosition(Dp3(centerX, 0.dp, 0.dp).toMeters())
            val plinth = Block(unitBox, plinthMaterial)
            plinth.show(PlinthCenter, PlinthSize, plinthMaterial)
            for (block in askBars + bidBars + queueBlocks + outcomeBlock + marker + plinth) {
                origin.addChild(block.entity)
            }
        }

        fun show(book: BookSnapshot, selectedId: Int) {
            // Every part is laid out each time; only then is one of them chosen for the marker.
            val onAsks = showLevels(book.asks, Side.SELL, askBars, ::askRowY, selectedId)
            val onBids = showLevels(book.bids, Side.BUY, bidBars, ::bidRowY, selectedId)
            val inQueue = showQueue(book.queued, selectedId)
            val inOutcome = showOutcome(book.progress[selectedId])
            val selectedAt = onAsks ?: onBids ?: inQueue ?: inOutcome
            if (selectedAt == null) marker.hide() else marker.show(selectedAt, MarkerSize, markerMaterial)
        }

        /** Lays one side of the book on its bars and returns where the selected order rests, if it does. */
        private fun showLevels(
            levels: List<DepthLevel>,
            side: Side,
            bars: List<Block>,
            rowY: (Int) -> Dp,
            selectedId: Int,
        ): Dp3? {
            var selectedAt: Dp3? = null
            for ((slot, bar) in bars.withIndex()) {
                val level = levels.getOrNull(slot)
                if (level == null) {
                    bar.hide()
                    continue
                }
                val length = barLength(level.qty)
                val isSelected = selectedId in level.orderIds
                bar.show(
                    center = Dp3(BarStartX + length / 2, rowY(slot), BarZ),
                    size = Dp3(length, BarHeight, BarDepth),
                    material = if (isSelected) selectedMaterial else materialFor(side),
                )
                if (isSelected) selectedAt = Dp3(BarStartX + length + MarkerGap, rowY(slot), BarZ)
            }
            return selectedAt
        }

        /** Queued orders wait in the gap between bids and asks, each block as wide as its shares. */
        private fun showQueue(queued: List<QueuedShares>, selectedId: Int): Dp3? {
            var selectedAt: Dp3? = null
            var left = BarStartX
            for ((slot, block) in queueBlocks.withIndex()) {
                val shares = queued.getOrNull(slot)
                if (shares == null) {
                    block.hide()
                    continue
                }
                val width = sharesLength(shares.qty)
                val centerX = left + width / 2
                val isSelected = shares.orderId == selectedId
                block.show(
                    center = Dp3(centerX, LadderMidY, QueueZ),
                    size = Dp3(width, QueueBlockHeight, QueueBlockDepth),
                    material = if (isSelected) selectedMaterial else materialFor(shares.side),
                )
                if (isSelected) selectedAt = Dp3(centerX, LadderMidY + QueueBlockHeight / 2 + MarkerGap, QueueZ)
                left += width + QueueGap
            }
            return selectedAt
        }

        /** Once the selected order has filled and left the book, its fill stays marked in the outcome slot. */
        private fun showOutcome(progress: OrderProgress?): Dp3? {
            if (progress == null || !progress.hasFilledAndLeft) {
                outcomeBlock.hide()
                return null
            }
            outcomeBlock.show(OutcomeCenter, OutcomeSize, selectedMaterial)
            return OutcomeMarkerAt
        }
    }

    /** One reusable shape. It starts hidden and touches the engine only when something changes. */
    private inner class Block(mesh: MeshResource, private var currentMaterial: PhysicallyBasedMaterial) {
        val entity = Entity().apply {
            components.set(ModelComponent(mesh, currentMaterial))
            enabled = false
        }
        private var visible = false
        private var shownCenter: Dp3? = null
        private var shownSize: Dp3? = null

        fun show(center: Dp3, size: Dp3, material: PhysicallyBasedMaterial) {
            setVisible(true)
            if (center != shownCenter || size != shownSize) {
                entity.transform.setPosition(center.toMeters()).setScaleVector(size.toMeters())
                shownCenter = center
                shownSize = size
            }
            if (material !== currentMaterial) {
                checkNotNull(entity.components[ModelComponent::class.java]).materials[0] = material
                currentMaterial = material
            }
        }

        fun hide() = setVisible(false)

        private fun setVisible(value: Boolean) {
            if (visible != value) {
                entity.enabled = value
                visible = value
            }
        }
    }
}

private val Entity.transform: TransformComponent
    get() = checkNotNull(components[TransformComponent::class.java])

private fun litMaterial(color: Color): PhysicallyBasedMaterial =
    PhysicallyBasedMaterial.create().apply {
        setBaseColor(Color4(color.red, color.green, color.blue, color.alpha))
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
 * Rows line up with the 3D bars in front: asks above the gap, bids below, best prices nearest it.
 * The follow row under the bids belongs to the selected trader.
 */
@Composable
private fun LadderPanel(book: BookSnapshot, orders: Map<Int, OrderIntent>, selectedId: Int) {
    Column(Modifier.width(StandWidth).background(PanelSurface, PanelShape)) {
        for (slot in AskRows - 1 downTo 0) LadderRow(Side.SELL, book.asks.getOrNull(slot), orders, selectedId)
        QueueRow(book.queued)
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
            Text(
                text = side.verb,
                color = side.color,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(32.dp),
            )
            Text(
                text = formatPrice(level.price),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(52.dp),
            )
            Text(
                text = "${level.qty}",
                color = SubtleText,
                fontSize = 15.sp,
                modifier = Modifier.width(40.dp),
            )
            val taggedId = selectedId.takeIf { it in level.orderIds }
                ?: level.orderIds.firstOrNull { it in TicketIds }
            taggedId?.let { id -> orders[id]?.let { TraderTag(it.trader, selected = id == selectedId) } }
        }
    }
}

@Composable
private fun QueueRow(queued: List<QueuedShares>) {
    Box(
        modifier = Modifier.height(MidGap).width(TextColumnWidth).padding(start = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (queued.isNotEmpty()) {
            val selling = queued.filter { it.side == Side.SELL }.sumOf { it.qty }
            val buying = queued.filter { it.side == Side.BUY }.sumOf { it.qty }
            Text(
                text = "Auction queue\nSell $selling, buy $buying",
                color = Color.White,
                fontSize = 15.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

/** What the followed trader has on this exchange. Its outcome slot is on the right, in front. */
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
            .semantics {
                contentDescription = "Inspect ${order.trader}"
                stateDescription = if (selected) "Selected" else "Not selected"
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = order.trader, color = ink, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(text = "${order.side.verb} ${order.qty}", color = ink, fontSize = 14.sp, maxLines = 1)
        val limit = order.limit?.let { "at ${formatPrice(it)}" } ?: "at market"
        Text(text = limit, color = ink, fontSize = 13.sp, maxLines = 1)
        Text(text = formatSeconds(order.atMs), color = ink, fontSize = 13.sp, maxLines = 1)
    }
}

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
private fun phaseLines(rule: Rule, phase: TradingPhase, elapsedMs: () -> Long): List<String> = when (phase) {
    TradingPhase.Continuous -> listOf(
        when (rule) {
            Rule.KEEP_TRADING -> "Orders match on arrival if an opposite order is available"
            Rule.PAUSE_AND_REOPEN -> "Orders match on arrival until a big price jump pauses trading"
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

private fun followStatus(order: OrderIntent, progress: OrderProgress?): String {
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
