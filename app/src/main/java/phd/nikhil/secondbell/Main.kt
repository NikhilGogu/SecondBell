package phd.nikhil.secondbell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import phd.nikhil.secondbell.content.HomeVolume
import phd.nikhil.secondbell.content.LessonSession
import phd.nikhil.secondbell.content.LocalLessonSession
import phd.nikhil.secondbell.content.RECEIPTS_WINDOW_ID
import phd.nikhil.secondbell.content.ReceiptPanel

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // mainApp runs once per process, so both windows share this one session.
        val session = LessonSession()
        DefaultWindowContainer {
            LessonTheme(session) { HomeVolume() }
        }
        WindowContainer(
            id = RECEIPTS_WINDOW_ID,
            form = Form.Planar,
            defaultSize = WindowContainerSize(width = 760.dp, height = 640.dp),
        ) {
            LessonTheme(session) { ReceiptPanel() }
        }
    }

@Composable
private fun LessonTheme(session: LessonSession, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLessonSession provides session) {
        PicoTheme { content() }
    }
}
