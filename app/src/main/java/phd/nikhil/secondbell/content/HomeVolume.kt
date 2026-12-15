package phd.nikhil.secondbell.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.design.ToggleButtonDefaults
import com.pico.spatial.ui.platform.LocalAudioEffectPlayer
import com.pico.spatial.ui.platform.SpatialSoundEffect
import phd.nikhil.secondbell.content.stage.LessonSurface
import phd.nikhil.secondbell.market.Rule
import phd.nikhil.secondbell.news.ui.DeskSourceLabel
import phd.nikhil.secondbell.news.ui.NewsDeskPanel
import phd.nikhil.secondbell.news.ui.NewsDeskState
import phd.nikhil.secondbell.news.ui.NewsToggle
import phd.nikhil.secondbell.news.ui.rememberNewsDeskState

private const val TIME_SCALE_NOTE = "Time is compressed: the five second pause stands for minutes in a real market."

/**
 * Air between the exchanges and the lesson card. SpatialView raises the exchanges half the volume's
 * depth in front of the card, and the ticket rail stands further forward still at the bottom of the
 * canvas, so the default view, which looks down on the rail, sees the tickets over a band of the card's
 * plane below the canvas. This much keeps the card's top row and its tap targets clear of them.
 */
private val RailClearance = 96.dp

// The card matches the dark exchange panels, so light text and the amber of the highlighted
// ticket keep their contrast whatever room is behind the volume.
private val CardSurface = Color(0xF2161D23)
private val CardShape = RoundedCornerShape(24.dp)
private val BodyInk = Color(0xFFE3E9EE)
private val Ink = Color(0xFF1C1B1F)
private val ChosenFill = Color(0xFFFFC94A)
private val UnchosenFill = Color(0x33FFFFFF)

/**
 * The two exchanges above the lesson card, which on Home also carries the news desk. [onShowReceipt]
 * asks for the receipt window and [onEnterStage] moves the lesson onto a table in the room. While the
 * Stage holds the lesson, Home only says where it went and offers nothing to press, so every lesson
 * tap lands on the Stage card.
 */
@Composable
fun HomeVolume(onShowReceipt: () -> Unit, onEnterStage: () -> Unit) {
    val session = LocalLessonSession.current
    val audio = LocalAudioEffectPlayer.current
    // Remembered above the Stage switch, so a Live request in flight outlasts a trip to the table.
    val newsDesk = rememberNewsDeskState(session)
    LessonPlaybackDriver(
        session = session,
        surface = LessonSurface.HOME_VOLUME,
        onReopen = { audio.playSystem(SpatialSoundEffect.StateSuccess) },
    )
    if (session.activeSurface == LessonSurface.STAGE) {
        LessonOnStageNotice()
    } else {
        HomeLesson(session = session, newsDesk = newsDesk, onShowReceipt = onShowReceipt, onEnterStage = onEnterStage)
    }
}

@Composable
private fun HomeLesson(
    session: LessonSession,
    newsDesk: NewsDeskState,
    onShowReceipt: () -> Unit,
    onEnterStage: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(RailClearance),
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
            onChooseLesson = newsDesk::chooseLesson,
            newsToggle = { NewsToggle(newsDesk) },
            newsPanel = { NewsDeskPanel(newsDesk) },
        ) {
            LessonActionButton(label = "Place on the table", onClick = onEnterStage)
        }
    }
}

/** Home while the Stage holds the lesson: where the lesson went and how it comes back, with nothing to press. */
@Composable
private fun LessonOnStageNotice() {
    // At the top of the window: in the bedroom the lesson stands in front of Home, and a centred card showed
    // between the two books and covered the ends of their header lines.
    Box(modifier = Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .background(CardSurface, CardShape)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Heading("The lesson is in your room")
            Body(
                "Carry on with the card there. Back to the window, on that card, brings the lesson " +
                    "back here just as you left it.",
            )
        }
    }
}

/**
 * The lesson card: the lesson choices beside the host's [newsToggle] and [navigation] actions, the
 * title of what both books run, the host's [newsPanel], then the step the learner is on. Every surface
 * that shows the lesson uses this card, so every surface names the news card on show and whether its
 * desk is Recorded or Live.
 */
@Composable
fun LessonControls(
    session: LessonSession,
    onShowReceipt: () -> Unit,
    modifier: Modifier = Modifier,
    onChooseLesson: (Lesson) -> Unit = session::chooseLesson,
    newsToggle: @Composable () -> Unit = {},
    newsPanel: @Composable () -> Unit = {},
    navigation: @Composable RowScope.() -> Unit = {},
) {
    // On Home the exchanges get whatever height the card leaves, so its spacing stays tight.
    Column(
        modifier = modifier
            .background(CardSurface, CardShape)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val runs = session.runs
            Lesson.entries.forEach { lesson ->
                ChoiceButton(
                    label = lesson.title,
                    chosen = runs.news == null && lesson == runs.lesson,
                    onChoose = { onChooseLesson(lesson) },
                )
            }
            newsToggle()
            Spacer(Modifier.weight(1f))
            navigation()
        }
        RunTitle(runs = session.runs)
        newsPanel()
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

/**
 * A white action on the dark lesson card, also there for a host's navigation actions.
 * [disabledReason] tells assistive technology why a disabled action is unavailable.
 */
@Composable
internal fun LessonActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    disabledReason: String? = null,
) {
    Button(
        onClick = onClick,
        modifier = modifier.semantics { if (!enabled && disabledReason != null) stateDescription = disabledReason },
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Ink),
    ) {
        ButtonLabel(label)
    }
}

/**
 * What both books run, on a line of its own so it stays legible: an original lesson's summary, or the
 * news card in heading type with where its desk came from, so a recorded desk never passes for Live.
 */
@Composable
private fun RunTitle(runs: LessonRuns) {
    val news = runs.news
    if (news == null) {
        Body(runs.lesson.summary)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            DeskSourceLabel(source = news.source)
            Heading(news.card.headline)
        }
    }
}

@Composable
private fun PredictionStep(guess: PriceMove?, onPredict: (PriceMove) -> Unit, onStart: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Heading("Does pausing trading protect the next seller?")
        Body(
            "Both exchanges get the same orders, so only the rule differs. With Pause and reopen, will S6, " +
                "the highlighted seller, sell higher, the same or lower than with Keep trading?",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PriceMove.entries.forEach { move ->
                ChoiceButton(
                    label = move.label,
                    chosen = move == guess,
                    onChoose = { onPredict(move) },
                    actionName = "Predict ${move.label.lowercase()}",
                )
            }
            // The next step, in the room the row already has, so the card grows no taller.
            Body(text = predictionHint(guess), modifier = Modifier.weight(1f))
            LessonActionButton(
                label = "Start the sell wave",
                onClick = onStart,
                enabled = guess != null,
                disabledReason = "Choose a prediction first",
            )
        }
    }
}

@Composable
private fun PlaybackStatus(elapsedMs: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Heading("Sell wave playing: ${millisToSecondsText(elapsedMs)} of ${millisToSecondsText(LESSON_END_MS)}")
        Emphasis(TIME_SCALE_NOTE)
    }
}

@Composable
private fun ResultStep(verdict: Verdict?, onShowReceipt: () -> Unit, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (verdict != null) {
            Heading(verdict.headline())
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Emphasis(text = outcomeLine(Rule.KEEP_TRADING, verdict.keep), modifier = Modifier.weight(1f))
                Emphasis(text = outcomeLine(Rule.PAUSE_AND_REOPEN, verdict.pause), modifier = Modifier.weight(1f))
            }
            Emphasis(verdict.predictionCheck())
            Emphasis(TIME_SCALE_NOTE)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            LessonActionButton(label = "Show receipt", onClick = onShowReceipt)
            LessonActionButton(label = "Try again", onClick = onRetry)
            // The button keeps its name for assistive technology; the line beside it says a receipt is on its way.
            val opening = LocalReceiptWindow.current?.isOpeningNow() ?: false
            Body(text = receiptHint(opening), modifier = Modifier.weight(1f))
        }
    }
}

/** A peer choice that turns the amber of the highlighted ticket once chosen. */
@Composable
internal fun ChoiceButton(
    label: String,
    chosen: Boolean,
    onChoose: () -> Unit,
    modifier: Modifier = Modifier,
    actionName: String? = null,
) {
    ToggleButton(
        checked = chosen,
        onCheckedChange = { onChoose() },
        modifier = modifier.semantics {
            actionName?.let { contentDescription = it }
            stateDescription = if (chosen) "Chosen" else "Not chosen"
        },
        colors = ToggleButtonDefaults.toggleButtonColors(
            checkedContainerColor = ChosenFill,
            checkedContentColor = Ink,
            uncheckedContainerColor = UnchosenFill,
            uncheckedContentColor = Color.White,
        ),
    ) {
        ButtonLabel(label)
    }
}

@Composable
private fun ButtonLabel(text: String) {
    Text(
        text = text,
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// Sized for the 864 px demo capture of the whole room. Headings and emphasised lines carry the title,
// the question, the verdict and what the pause stands for; body text and button labels carry the hints
// and the controls to use next.
@Composable
private fun Heading(text: String) {
    Text(text = text, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
}

@Composable
private fun Emphasis(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = Color.White,
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 28.sp,
    )
}

@Composable
internal fun Body(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = BodyInk,
        fontSize = 20.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 26.sp,
    )
}

/** The next step while predicting: choose first, then start the wave. */
internal fun predictionHint(guess: PriceMove?): String =
    if (guess == null) "Pick a prediction first." else "Then start the sell wave."

/** The line beside Show receipt: how to see a receipt, or that a requested one is opening. */
internal fun receiptHint(opening: Boolean): String =
    if (opening) "Opening the receipt window..." else "Or pinch any ticket to see its receipt."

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
