package phd.nikhil.secondbell.content.pair

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.pico.spatial.core.ecs.Entity
import phd.nikhil.secondbell.content.stage.Footprint
import phd.nikhil.secondbell.content.stage.PlacementPose
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.RunResult

/**
 * On a table one layout dp is 0.70 mm long, so the 920 dp pair stands 0.64 m wide: with its margins it
 * fits the emulator living room's 0.79 m and 0.85 m tables.
 */
private const val TABLE_METERS_PER_DP = 0.0007f

/** The table area the pair stands on, bottom-centred: the canvas width by the plinth-to-ticket depth. */
val EXCHANGE_PAIR_FOOTPRINT: Footprint = Footprint(
    widthM = CanvasWidth.value * TABLE_METERS_PER_DP,
    depthM = LayoutDepth.value * TABLE_METERS_PER_DP,
)

/**
 * The same pair as the window's, with the same layout and projection, standing in the Stage at
 * [placement] at table size. While [placement] is null the pair is parked out of view and its tickets
 * cannot be inspected. [onBellAnchor] receives the pause stand's bell anchor once, when the pair
 * enters the scene.
 */
@Composable
fun StageExchangePair(
    orders: List<OrderIntent>,
    keep: RunResult,
    pause: RunResult,
    elapsedMs: Long,
    selectedId: Int,
    canInspect: Boolean,
    onSelect: (Int) -> Unit,
    placement: PlacementPose?,
    onBellAnchor: (Entity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnBellAnchor by rememberUpdatedState(onBellAnchor)
    PairRigView(
        orders = orders,
        keep = keep,
        pause = pause,
        elapsedMs = elapsedMs,
        selectedId = selectedId,
        canInspect = canInspectOnStage(canInspect, placement),
        onSelect = onSelect,
        place = { rig -> rig.standAt(placement, TABLE_METERS_PER_DP) },
        modifier = modifier,
        onAttached = { rig -> currentOnBellAnchor(rig.bellAnchor) },
    )
}

/** A parked pair is out of sight, yet its ticket buttons would still answer accessibility actions. */
internal fun canInspectOnStage(canInspect: Boolean, placement: PlacementPose?): Boolean =
    canInspect && placement != null
