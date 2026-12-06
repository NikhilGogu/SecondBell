package phd.nikhil.secondbell.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.LocalAudioEffectPlayer
import com.pico.spatial.ui.platform.SpatialSoundEffect
import phd.nikhil.secondbell.market.Rule

private const val TIME_SCALE_NOTE = "Time is compressed: the five second pause stands for minutes in a real market."

/** The two exchanges and the lesson controls. [onShowReceipt] asks for the receipt window. */
@Composable
fun HomeVolume(onShowReceipt: () -> Unit) {
    val session = LocalLessonSession.current
    SellWavePlayback(session)
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val runs = session.runs
        ExchangePair(
            orders = runs.orders,
            keep = runs.keep,
            pause = runs.pause,
            elapsedMs = session.elapsedMs,
            selectedId = session.selectedId,
            onSelect = { orderId ->
                if (session.canInspect) {
                    session.select(orderId)
                    onShowReceipt()
                }
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
            canInspect = session.canInspect,
        )
        LessonControls(
            session = session,
            onShowReceipt = onShowReceipt,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Runs the shared clock while the sell wave plays and marks the reopening with a success sound. */
@Composable
private fun SellWavePlayback(session: LessonSession) {
    if (session.phase != LessonPhase.Playing) return
    val audio = LocalAudioEffectPlayer.current
    LaunchedEffect(session.runs) {
        session.play(onReopen = { audio.playSystem(SpatialSoundEffect.StateSuccess) })
    }
}

@Composable
private fun LessonControls(session: LessonSession, onShowReceipt: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .backgroundMaterial()
            .clip(RoundedCornerShape(32.dp))
            .padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text = "Does pausing trading protect the next seller?", style = PicoTheme.typography.headlineSmall)
        LessonPicker(selected = session.runs.lesson, onChoose = session::chooseLesson)
        when (session.phase) {
            LessonPhase.Predicting -> PredictionStep(
                guess = session.guess,
                onPredict = session::predict,
                onStart = session::startSellWave,
            )
            LessonPhase.Playing -> PlaybackStatus(elapsedMs = session.elapsedMs)
            LessonPhase.Finished -> ResultStep(
                verdict = session.verdict,
                onShowReceipt = onShowReceipt,
                onRetry = session::restart,
            )
        }
    }
}

@Composable
private fun LessonPicker(selected: Lesson, onChoose: (Lesson) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Lesson.entries.forEach { lesson ->
                ToggleButton(checked = lesson == selected, onCheckedChange = { onChoose(lesson) }) {
                    Text(lesson.title)
                }
            }
        }
        Text(
            text = "Controlled lesson: both exchanges get the same fixed orders, so only the rule differs. " +
                selected.summary,
            style = PicoTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun PredictionStep(guess: PriceMove?, onPredict: (PriceMove) -> Unit, onStart: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Predict: with Pause and reopen, will S6, the highlighted seller, sell higher, " +
                "the same or lower than with Keep trading?",
            style = PicoTheme.typography.bodyLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PriceMove.entries.forEach { move ->
                ToggleButton(checked = move == guess, onCheckedChange = { onPredict(move) }) {
                    Text(move.label)
                }
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onStart, enabled = guess != null) {
                Text("Start the sell wave")
            }
        }
    }
}

@Composable
private fun PlaybackStatus(elapsedMs: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Sell wave: ${millisToSecondsText(elapsedMs)} of ${millisToSecondsText(LESSON_END_MS)}",
            style = PicoTheme.typography.titleMedium,
        )
        Text(text = TIME_SCALE_NOTE, style = PicoTheme.typography.bodyLarge)
    }
}

@Composable
private fun ResultStep(verdict: Verdict?, onShowReceipt: () -> Unit, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (verdict != null) {
            Text(text = verdict.headline(), style = PicoTheme.typography.titleMedium)
            Text(text = outcomeLine(Rule.KEEP_TRADING, verdict.keep), style = PicoTheme.typography.bodyLarge)
            Text(text = outcomeLine(Rule.PAUSE_AND_REOPEN, verdict.pause), style = PicoTheme.typography.bodyLarge)
            Text(text = verdict.predictionCheck(), style = PicoTheme.typography.bodyLarge)
        }
        Text(text = TIME_SCALE_NOTE, style = PicoTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onShowReceipt) {
                Text("Show receipt")
            }
            Button(onClick = onRetry) {
                Text("Try again")
            }
            Text(text = "Or pinch any ticket to see its receipt.", style = PicoTheme.typography.bodyMedium)
        }
    }
}

private fun Verdict.headline(): String = when (actual) {
    PriceMove.Higher -> "With the pause, S6 sold for a higher price."
    PriceMove.Same -> "With the pause, S6 sold for the same price."
    PriceMove.Lower -> "With the pause, S6 sold for a lower price."
    null -> "S6 went unfilled on at least one exchange, so the prices cannot be compared."
}

private fun Verdict.predictionCheck(): String {
    val predicted = "You predicted ${guess.label.lowercase()}"
    return when (val result = actual) {
        null -> "$predicted."
        guess -> "$predicted, and you were right."
        else -> "$predicted, but it was ${result.label.lowercase()}."
    }
}
