package phd.nikhil.secondbell.news.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import phd.nikhil.secondbell.content.Body
import phd.nikhil.secondbell.content.ChoiceButton
import phd.nikhil.secondbell.content.LessonActionButton
import phd.nikhil.secondbell.news.DeskSource
import phd.nikhil.secondbell.news.NewsCard
import phd.nikhil.secondbell.news.client.LiveFailure

private const val LIVE_OFFER =
    "Live asks the relay for a new desk for this card. It sends only the card ID and the format " +
        "version, and each tap sends one request."
private const val LIVE_AGAIN =
    "This desk came from Live. Ask again for another, or tap the card for its recorded desk."

/**
 * The Home card's one News control. It reads chosen while a news card runs, like the lesson buttons
 * beside it, and opens or closes the [NewsDeskPanel].
 */
@Composable
fun NewsToggle(state: NewsDeskState, modifier: Modifier = Modifier) {
    ChoiceButton(
        label = "News",
        chosen = state.currentRun != null,
        onChoose = state::togglePicker,
        modifier = modifier,
        actionName = if (state.pickerOpen) "Hide the news cards" else "Show the news cards",
    )
}

/**
 * What the News control opens: every card with its whole headline, where choosing one runs its
 * recorded desk at once, the chosen card's story and, in a build with a relay, the Live request for
 * that card. Closed, it shows only a Live request that needs the learner's tap.
 */
@Composable
fun NewsDeskPanel(state: NewsDeskState, modifier: Modifier = Modifier) {
    if (!state.pickerOpen && !state.showsLiveRow) return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.pickerOpen) {
            val run = state.currentRun
            CardList(cards = state.cards, chosen = run?.card, onChoose = state::chooseCard)
            if (run != null) Body(run.card.context)
        }
        if (state.showsLiveRow) LiveRequestRow(state)
    }
}

@Composable
private fun CardList(cards: List<NewsCard>, chosen: NewsCard?, onChoose: (NewsCard) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.forEach { card ->
            ChoiceButton(
                label = card.headline,
                chosen = card == chosen,
                onChoose = { onChoose(card) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LiveRequestRow(state: NewsDeskState) {
    when (val live = state.live) {
        LiveRequest.None -> LiveNote(
            text = if (state.currentRun?.source == DeskSource.LIVE) LIVE_AGAIN else LIVE_OFFER,
            actionLabel = "Ask Live",
            onAction = state::askLive,
        )
        is LiveRequest.Waiting -> LiveNote(
            text = "Waiting for the Live desk. The current desk keeps running until a valid reply arrives.",
            actionLabel = "Stop waiting",
            onAction = state::cancelLive,
        )
        is LiveRequest.Held -> LiveNote(
            text = "The Live desk is ready. It waited so it would not replace your sell wave.",
            actionLabel = "Run the Live desk",
            onAction = state::runHeldDesk,
        )
        is LiveRequest.Failed -> LiveNote(
            text = "${live.failure.explanation()} Nothing in the lesson has changed.",
            actionLabel = "Use the recorded desk",
            onAction = state::runRecorded,
        )
    }
}

@Composable
private fun LiveNote(text: String, actionLabel: String, onAction: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Body(text = text, modifier = Modifier.weight(1f))
        LessonActionButton(label = actionLabel, onClick = onAction)
    }
}

/** Says that Live is unavailable, with a reason only where the client knows it, and promises no time to retry. */
internal fun LiveFailure.explanation(): String = when (this) {
    LiveFailure.UNAVAILABLE -> "Live is unavailable."
    LiveFailure.TIMED_OUT -> "Live is unavailable: the relay took too long to answer."
    LiveFailure.RATE_LIMITED -> "Live is unavailable: the relay has reached its request limit."
    LiveFailure.UNREACHABLE -> "Live is unavailable: the relay could not be reached."
    LiveFailure.INVALID_REPLY -> "Live is unavailable: its reply was not a valid desk for this card, so it was not used."
}
