package phd.nikhil.secondbell.content.pair

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import phd.nikhil.secondbell.content.DepthLevel
import phd.nikhil.secondbell.content.QueuedShares
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.market.Side

private val PlinthColor = Color(0xFF3A4350)
private val ShelfColor = Color(0xFF59636F)

/** Light, so the shelf's front edge reads against the dark panels behind it even from straight on. */
private val LipColor = Color(0xFFE6EBEF)

/**
 * The two miniature exchanges as entities, laid out in dp and shown in meters. The rig is built once;
 * frames only move, hide and recolour its parts. Hosts register the panels, bind their entities with
 * [bindPanel], place the pair with [centerInView] or [standAt], and [dispose] of it with their view.
 */
internal class PairRig(private val metersPerDp: Float) {
    /**
     * The bottom centre of the footprint, +y up and +z towards the viewer. It is never disabled, since
     * attachment panels bound under a disabled parent never appear in the emulator: until a host places
     * the rig, and whenever a Stage host has no place for it, the root waits at [RootPose.Parked].
     */
    val root = Entity()

    /** The canvas centre, where the layout is measured from. The parts and every bound panel hang from it. */
    private val canvas = Entity()
    private val unitBox = MeshResource.createBox(Vector3(1f, 1f, 1f))
    private val buyMaterial = litMaterial(BuyColor)
    private val sellMaterial = litMaterial(SellColor)
    private val selectedMaterial = litMaterial(SelectedColor)
    private val plinthMaterial = litMaterial(PlinthColor)
    private val shelfMaterial = litMaterial(ShelfColor)
    private val lipMaterial = litMaterial(LipColor)
    private val stands = Rule.entries.associateWith { Stand(it) }
    private val shelf = Shelf(stands.getValue(Rule.PAUSE_AND_REOPEN).origin)
    private val panels = mutableMapOf<PairPanel, Entity>()
    private var attached = false
    private var shownPose = RootPose.Parked

    /** Where the pause stand's bell rings from: the middle of its waiting shelf, where the auction happens. */
    val bellAnchor: Entity get() = shelf.bellAnchor

    init {
        root.addChild(canvas)
        canvas.transform.setPosition(CanvasCenterFromBase.toMeters())
        moveRoot(shownPose)
    }

    /** Adds the rig to [content] the first time it is called and reports whether it did. */
    fun attachTo(content: SpatialViewContent): Boolean {
        if (attached) return false
        content.addEntity(root)
        attached = true
        return true
    }

    /** The registered panels whose entities are not bound yet; empty once all are. */
    fun unboundPanels(): List<PairPanel> =
        if (panels.size == PairPanels.size) emptyList() else PairPanels.filterNot(panels::containsKey)

    /** Hangs a registered panel's entity on the canvas at its home, so it moves and scales with the pair. */
    fun bindPanel(panel: PairPanel, entity: Entity) {
        canvas.addChild(entity)
        homeOf(panel)?.let { entity.transform.setPosition(it.toMeters()) }
        panels[panel] = entity
    }

    /** For a window: the canvas centre at the view's origin, every part [fitScale] times its laid-out size. */
    fun centerInView(fitScale: Float) {
        val centerFromBase = CanvasCenterFromBase.toMeters(fitScale)
        place(RootPose(-centerFromBase.x, -centerFromBase.y, -centerFromBase.z, yawDegrees = 0f, scale = fitScale))
    }

    /**
     * For the Stage: the footprint's bottom centre on [pose], turned to face the viewer, with one layout
     * dp shown [metersPerLayoutDp] long. While [pose] is null the rig is parked out of view.
     */
    fun standAt(pose: PlacementPose?, metersPerLayoutDp: Float) {
        place(RootPose.onStage(pose, scale = metersPerLayoutDp / metersPerDp))
    }

    /** Shows [frame], with any trip of the selected ticket [tripProgress] of the way to its fill. */
    fun update(frame: PairFrame, tripProgress: Float) {
        for ((rule, stand) in stands) stand.show(frame.standFor(rule), frame.selectedId, tripProgress)
        shelf.show(frame.pause.book.queued, frame.selectedId)
    }

    fun dispose() {
        for (stand in stands.values) stand.origin.destroy()
        // The panels belong to the view that registered them, so they are only detached here.
        canvas.destroy(recursively = false)
        root.destroy()
    }

    /** Moves the root to [pose] unless it already stands there, so an unchanged placement costs nothing. */
    private fun place(pose: RootPose) {
        if (pose == shownPose) return
        moveRoot(pose)
        shownPose = pose
    }

    private fun moveRoot(pose: RootPose) {
        root.transform
            .setPosition(Vector3(pose.x, pose.y, pose.z))
            .setEulerAngles(EulerAngles(yaw = pose.yawDegrees))
            .setScaleVector(Vector3(pose.scale, pose.scale, pose.scale))
    }

    private fun Dp3.toMeters(scale: Float = 1f): Vector3 {
        val perDp = metersPerDp * scale
        return Vector3(x.value * perDp, y.value * perDp, z.value * perDp)
    }

    /** One exchange: depth bars over a plinth, the selected order's ticket and its name tag. */
    private inner class Stand(private val rule: Rule) {
        val origin = Entity()
        private val offset = Dp3(standX(rule), 0.dp, 0.dp)
        private val askBars = List(AskRows) { Block(sellMaterial) }
        private val bidBars = List(BidRows) { Block(buyMaterial) }
        private val ticket = Block(selectedMaterial)
        private var shownTagAt: Dp3? = null

        init {
            canvas.addChild(origin)
            origin.transform.setPosition(offset.toMeters())
            val plinth = Block(plinthMaterial).apply { show(PlinthCenter, PlinthSize) }
            for (block in askBars + bidBars + ticket + plinth) origin.addChild(block.entity)
        }

        fun show(stand: StandFrame, selectedId: Int, tripProgress: Float) {
            showLevels(stand.book.asks, askBars, ::askRowY, sellMaterial, selectedId)
            showLevels(stand.book.bids, bidBars, ::bidRowY, buyMaterial, selectedId)
            val pose = ticketPose(stand.book, selectedId, stand.trip, tripProgress)
            if (pose == null) ticket.hide() else ticket.show(pose.center, Dp3(pose.width, BlockHeight, BlockDepth))
            placeTag(pose?.tagAt ?: restingTagAt(stand.book, selectedId))
        }

        /** Lays one side of the book on its bars and picks out the level the selected order rests in. */
        private fun showLevels(
            levels: List<DepthLevel>,
            bars: List<Block>,
            rowY: (Int) -> Dp,
            sideMaterial: PhysicallyBasedMaterial,
            selectedId: Int,
        ) {
            for ((slot, bar) in bars.withIndex()) {
                val level = levels.getOrNull(slot)
                if (level == null) {
                    bar.hide()
                    continue
                }
                val length = barLength(level.qty)
                bar.show(
                    center = Dp3(BarStartX + length / 2, rowY(slot), BarZ),
                    size = Dp3(length, BlockHeight, BlockDepth),
                    material = if (selectedId in level.orderIds) selectedMaterial else sideMaterial,
                )
            }
        }

        /** A hidden tag shows no text, so it can stay wherever it was last. */
        private fun placeTag(at: Dp3?) {
            val tag = panels[PairPanel.Tag(rule)] ?: return
            if (at == null || at == shownTagAt) return
            tag.transform.setPosition((offset + at).toMeters())
            shownTagAt = at
        }
    }

    /**
     * The pause stand's waiting shelf: a plate in front of the bars with a raised front lip, the orders
     * waiting for the reopening auction, and the bell's anchor. Only that exchange ever queues orders.
     */
    private inner class Shelf(standOrigin: Entity) {
        private val waitingBlocks = List(WaitingSlots) { Block(sellMaterial) }
        val bellAnchor = Entity()

        init {
            val plate = Block(shelfMaterial).apply { show(ShelfPlateCenter, ShelfPlateSize) }
            val lip = Block(lipMaterial).apply { show(LipCenter, LipSize) }
            for (block in waitingBlocks + plate + lip) standOrigin.addChild(block.entity)
            standOrigin.addChild(bellAnchor)
            bellAnchor.transform.setPosition(BellAnchorAt.toMeters())
        }

        /** Shows every waiting order but the selected one, whose ticket its stand draws so that it can travel. */
        fun show(queued: List<QueuedShares>, selectedId: Int) {
            val centers = waitingCenters(queued)
            for ((slot, block) in waitingBlocks.withIndex()) {
                val shares = queued.getOrNull(slot)
                if (shares == null || shares.orderId == selectedId) {
                    block.hide()
                    continue
                }
                block.show(
                    center = Dp3(centers[slot], WaitingBlockY, ShelfZ),
                    size = Dp3(sharesLength(shares.qty), BlockHeight, BlockDepth),
                    material = if (shares.side == Side.BUY) buyMaterial else sellMaterial,
                )
            }
        }
    }

    /** One reusable box. It starts hidden and touches the engine only when something changes. */
    private inner class Block(private val baseMaterial: PhysicallyBasedMaterial) {
        val entity = Entity().apply {
            components.set(ModelComponent(unitBox, baseMaterial))
            enabled = false
        }
        private var shownMaterial = baseMaterial
        private var visible = false
        private var shownCenter: Dp3? = null
        private var shownSize: Dp3? = null

        fun show(center: Dp3, size: Dp3, material: PhysicallyBasedMaterial = baseMaterial) {
            setVisible(true)
            if (center != shownCenter || size != shownSize) {
                entity.transform.setPosition(center.toMeters()).setScaleVector(size.toMeters())
                shownCenter = center
                shownSize = size
            }
            if (material !== shownMaterial) {
                checkNotNull(entity.components[ModelComponent::class.java]).materials[0] = material
                shownMaterial = material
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

/** Where the rig's root stands, as plain numbers, so that an unchanged placement compares equal. */
internal data class RootPose(val x: Float, val y: Float, val z: Float, val yawDegrees: Float, val scale: Float) {
    companion object {
        /** Out of view: a kilometre below the floor, where even a viewer looking straight down cannot make it out. */
        val Parked = RootPose(x = 0f, y = -1_000f, z = 0f, yawDegrees = 0f, scale = 1f)

        /**
         * On the Stage: the footprint's bottom centre on [pose], turned to face the viewer and shown
         * [scale] times its laid-out size, or [Parked] while there is no pose.
         */
        fun onStage(pose: PlacementPose?, scale: Float): RootPose = pose?.let {
            RootPose(
                x = it.position.x,
                y = it.position.y,
                z = it.position.z,
                yawDegrees = Math.toDegrees(it.yawRadians.toDouble()).toFloat(),
                scale = scale,
            )
        } ?: Parked
    }
}

private val Entity.transform: TransformComponent
    get() = checkNotNull(components[TransformComponent::class.java])

private fun litMaterial(color: Color): PhysicallyBasedMaterial =
    PhysicallyBasedMaterial.create().apply {
        setBaseColor(Color4(color.red, color.green, color.blue, color.alpha))
    }
