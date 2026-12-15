package phd.nikhil.secondbell

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.PlacementContext
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import kotlinx.coroutines.launch
import phd.nikhil.secondbell.content.HomeVolume
import phd.nikhil.secondbell.content.LessonSession
import phd.nikhil.secondbell.content.LocalLessonSession
import phd.nikhil.secondbell.content.LocalReceiptWindow
import phd.nikhil.secondbell.content.RECEIPTS_WINDOW_ID
import phd.nikhil.secondbell.content.ReceiptPanel
import phd.nikhil.secondbell.content.ReceiptWindow
import phd.nikhil.secondbell.content.stage.EXCHANGE_STAGE_ID
import phd.nikhil.secondbell.content.stage.StageEntry
import phd.nikhil.secondbell.content.stage.StageHost

private const val TAG = "SecondBell"

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // mainApp runs once per process, so every container shares this one session, receipt window and Stage entry.
        val session = LessonSession()
        val receiptWindow = ReceiptWindow()
        val stageEntry = StageEntry()
        DefaultWindowContainer {
            val navigator = LocalSpatialNavigator.current
            val coroutineScope = rememberCoroutineScope()
            LessonTheme(session, receiptWindow) {
                HomeVolume(
                    onShowReceipt = { receiptWindow.show(navigator) },
                    onEnterStage = { coroutineScope.launch { stageEntry.enter { navigator.openExchangeStage() } } },
                )
            }
        }
        Stage(EXCHANGE_STAGE_ID) {
            val navigator = LocalSpatialNavigator.current
            stageEntry.TrackOpen()
            LessonTheme(session, receiptWindow) { StageHost(onShowReceipt = { receiptWindow.show(navigator) }) }
        }
        WindowContainer(
            id = RECEIPTS_WINDOW_ID,
            form = Form.Planar,
            // Narrow enough that, to the right of the volume, both edges stay in the default field of view.
            defaultSize = WindowContainerSize(width = 480.dp, height = 640.dp),
            placement = { besideVolume() },
        ) {
            receiptWindow.TrackVisibility()
            LessonTheme(session, receiptWindow) { ReceiptPanel() }
        }
    }

/**
 * Mixed keeps the real room, and the table the lesson stands on, in view, and lights the models with
 * image-based lighting taken from that room, so the Stage needs no skybox of its own.
 */
private suspend fun SpatialNavigator.openExchangeStage(): Boolean =
    when (val result = openStage(EXCHANGE_STAGE_ID, StageStyle.Mixed)) {
        OpenStageResult.Allowed -> true
        OpenStageResult.NotAllowed -> false.also { Log.w(TAG, "The system did not allow the Stage to open") }
        is OpenStageResult.Error -> false.also { Log.e(TAG, "The Stage failed to open: ${result.code} ${result.reason}") }
    }

/** Opens receipts to the right of the volume, so they never cover the exchanges. */
private fun PlacementContext.besideVolume(): Placement {
    val volume = containers.firstOrNull { it.id != RECEIPTS_WINDOW_ID && it.id != EXCHANGE_STAGE_ID }
        ?: return Placement.none()
    return Placement.right(volume)
}

@Composable
private fun LessonTheme(session: LessonSession, receiptWindow: ReceiptWindow, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLessonSession provides session, LocalReceiptWindow provides receiptWindow) {
        PicoTheme { content() }
    }
}
