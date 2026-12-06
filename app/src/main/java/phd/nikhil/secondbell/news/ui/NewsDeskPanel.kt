package phd.nikhil.secondbell.news.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
 * The Home volume's news desk: one button per card, where choosing a card runs its recorded desk at
 * once, the chosen card's story and, in a build with a relay, the Live request for that card.
 */
@Composable
fun NewsDeskPanel(state: NewsDeskState, modifier: Modifier = Modifier) {
    val run = state.currentRun
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CardPicker(cards = state.cards, chosen = run?.card, onChoose = state::chooseCard)
        if (run != null) {
            Body(run.card.context)
            if (state.liveAvailable) LiveRequestRow(state = state, source = run.source)
        }
    }
}

@Composable
private fun CardPicker(cards: List<NewsCard>, chosen: NewsCard?, onChoose: (NewsCard) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Body("News")
        cards.forEach { card ->
            ChoiceButton(
                label = card.headline,
                chosen = card == chosen,
                onChoose = { onChoose(card) },
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun LiveRequestRow(state: NewsDeskState, source: DeskSource) {
    when (val live = state.live) {
        LiveRequest.None -> LiveNote(
            text = if (source == DeskSource.LIVE) LIVE_AGAIN else LIVE_OFFER,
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

private fun LiveFailure.explanation(): String = when (this) {
    LiveFailure.TIMED_OUT -> "The Live desk took too long to answer."
    LiveFailure.RATE_LIMITED -> "The Live desk is busy. Try again in a minute."
    LiveFailure.SWITCHED_OFF -> "Live is switched off on the relay."
    LiveFailure.UNREACHABLE -> "The relay could not be reached."
    LiveFailure.INVALID_REPLY -> "The Live reply was not a valid desk for this card, so it was not used."
    LiveFailure.RELAY_ERROR -> "The relay could not answer this request."
}
