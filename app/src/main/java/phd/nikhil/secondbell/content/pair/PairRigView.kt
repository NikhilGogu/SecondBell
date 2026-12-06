package phd.nikhil.secondbell.content.pair

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.RunResult

/**
 * The pair rig in a SpatialView, with everything both hosts share: the projection, the panels, the
 * selected ticket's trip and the frame updates. Hosts differ only in [place], which positions the rig
 * on every update and may read state. [onAttached] runs once, when the rig enters the view.
 */
@Composable
internal fun PairRigView(
    orders: List<OrderIntent>,
    keep: RunResult,
    pause: RunResult,
    elapsedMs: Long,
    selectedId: Int,
    canInspect: Boolean,
    onSelect: (Int) -> Unit,
    place: (PairRig) -> Unit,
    modifier: Modifier = Modifier,
    onAttached: (PairRig) -> Unit = {},
) {
    // Panels and entities read the frame through this state, so a recomposition never leaves them
    // stale. It stays equal between market events, so the frames in between cost nothing.
    val frame by rememberUpdatedState(rememberPairFrame(orders, keep, pause, elapsedMs, selectedId, canInspect))
    val tripProgress = rememberTripProgress(frame.trips)
    // Only the pause countdown reads the clock on every frame.
    val clock by rememberUpdatedState(elapsedMs)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentPlace by rememberUpdatedState(place)
    val currentOnAttached by rememberUpdatedState(onAttached)

    val metersPerDp = LocalPhysicalLengthConverter.current.dpToLength(1.dp, LengthUnit.Meters)
    val rig = remember(metersPerDp) { PairRig(metersPerDp) }
    DisposableEffect(rig) { onDispose { rig.dispose() } }

    /** Safe on every update: the rig enters the view once and each panel is bound once it exists. */
    fun connect(content: SpatialViewContent, attachments: SpatialViewAttachments) {
        if (rig.attachTo(content)) currentOnAttached(rig)
        for (panel in rig.unboundPanels()) attachments.entity(panel)?.let { rig.bindPanel(panel, it) }
    }

    SpatialView(
        modifier = modifier,
        attachments = {
            for (panel in PairPanels) {
                AttachmentPanel(panel) {
                    PairPanelContent(panel, frame, elapsedMs = { clock }, onSelect = { currentOnSelect(it) })
                }
            }
        },
        update = { content, attachments ->
            connect(content, attachments)
            currentPlace(rig)
            rig.update(frame, tripProgress.value)
        },
        initial = { content, attachments -> connect(content, attachments) },
    )
}
