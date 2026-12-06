package phd.nikhil.secondbell.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import phd.nikhil.secondbell.content.pair.CanvasHeight
import phd.nikhil.secondbell.content.pair.CanvasWidth
import phd.nikhil.secondbell.content.pair.PairRigView
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.RunResult

/**
 * Shares that fill a whole depth bar: Bid9's 2,000, the deepest level in either lesson. Both books
 * share this scale, so bars compare across exchanges and none is clipped.
 */
internal const val DEPTH_FULL_SCALE_SHARES = 2_000

/**
 * Two miniature exchanges fed the same orders, side by side: one keeps trading, the other pauses
 * and reopens with an auction. Each shows only what has happened by [elapsedMs]. Orders waiting for
 * the auction stand on a shelf in front of the resting depth, and at a live reopening the selected
 * ticket travels from that shelf to its fill. While [canInspect] is true, each of the ten tickets in
 * front is an "Inspect" button: pinching it calls [onSelect] with its order ID, whether or not it is
 * already selected, and both exchanges then follow that trader.
 *
 * The scene is laid out for 920 x 632 dp and scales down to fit the size [modifier] gives it.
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
    val density = LocalDensity.current
    var fitScale by remember { mutableFloatStateOf(1f) }
    PairRigView(
        orders = orders,
        keep = keep,
        pause = pause,
        elapsedMs = elapsedMs,
        selectedId = selectedId,
        canInspect = canInspect,
        onSelect = onSelect,
        place = { rig -> rig.centerInView(fitScale) },
        modifier = modifier.onSizeChanged { size ->
            if (size.width > 0 && size.height > 0) {
                fitScale = with(density) {
                    minOf(size.width.toDp() / CanvasWidth, size.height.toDp() / CanvasHeight)
                }
            }
        },
    )
}
