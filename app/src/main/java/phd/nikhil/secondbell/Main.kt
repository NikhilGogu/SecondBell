package phd.nikhil.secondbell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.PlacementContext
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import phd.nikhil.secondbell.content.HomeVolume
import phd.nikhil.secondbell.content.LessonSession
import phd.nikhil.secondbell.content.LocalLessonSession
import phd.nikhil.secondbell.content.RECEIPTS_WINDOW_ID
import phd.nikhil.secondbell.content.ReceiptPanel
import phd.nikhil.secondbell.content.ReceiptWindow

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // mainApp runs once per process, so both windows share this one session and receipt window.
        val session = LessonSession()
        val receiptWindow = ReceiptWindow()
        DefaultWindowContainer {
            val navigator = LocalSpatialNavigator.current
            LessonTheme(session) { HomeVolume(onShowReceipt = { receiptWindow.show(navigator) }) }
        }
        WindowContainer(
            id = RECEIPTS_WINDOW_ID,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 760.dp, height = 640.dp),
            placement = { besideVolume() },
        ) {
            receiptWindow.TrackVisibility()
            LessonTheme(session) { ReceiptPanel() }
        }
    }

/** Opens receipts to the right of the volume, the app's only other window, so they never cover the exchanges. */
private fun PlacementContext.besideVolume(): Placement {
    val volume = containers.firstOrNull { it.id != RECEIPTS_WINDOW_ID } ?: return Placement.none()
    return Placement.right(volume)
}

@Composable
private fun LessonTheme(session: LessonSession, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLessonSession provides session) {
        PicoTheme { content() }
    }
}
