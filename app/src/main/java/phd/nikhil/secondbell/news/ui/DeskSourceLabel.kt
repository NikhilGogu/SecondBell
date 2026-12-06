package phd.nikhil.secondbell.news.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import phd.nikhil.secondbell.news.DeskSource

private val LabelShape = RoundedCornerShape(50)
private val LabelInk = Color(0xFF1C1B1F)

// Grey for a reviewed recording and mint for Live, both far from the amber of a chosen button. The label
// sits beside the run title and is sized to stay legible with it in the 864 px demo capture.
private val RecordedFill = Color(0xFFC5CED6)
private val LiveFill = Color(0xFF6FE3B4)

/** Names where the desk on show came from. A recorded desk always reads Recorded, never Live. */
@Composable
fun DeskSourceLabel(source: DeskSource, modifier: Modifier = Modifier) {
    val (label, fill) = when (source) {
        DeskSource.RECORDED -> "Recorded" to RecordedFill
        DeskSource.LIVE -> "Live" to LiveFill
    }
    Text(
        text = label,
        modifier = modifier
            .semantics { contentDescription = "$label desk" }
            .background(fill, LabelShape)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        color = LabelInk,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
    )
}
