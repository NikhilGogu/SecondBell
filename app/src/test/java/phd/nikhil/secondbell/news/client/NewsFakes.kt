package phd.nikhil.secondbell.news.client

import kotlinx.coroutines.CancellationException
import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.market.lessonOrders
import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskDecode
import phd.nikhil.secondbell.news.DeskIntent
import phd.nikhil.secondbell.news.DeskSide
import phd.nikhil.secondbell.news.NewsCard
import phd.nikhil.secondbell.news.NewsDesk

internal val HARBOUR = NewsCard("harbour-strike", "Dock strike shuts the harbour", "A fictional port shuts for a week.")
internal val DROUGHT = NewsCard("long-drought", "Drought cuts the wheat crop", "A fictional dry summer halves it.")

/** The desk the scripted relay returns for [HARBOUR], and the exact bytes that encode it. */
internal val LIVE_HARBOUR_DESK = Desk(
    HARBOUR.id,
    listOf(DeskIntent(DeskSide.SELL, lots = 2, offsetTicks = -1), DeskIntent(DeskSide.BUY, lots = 1, offsetTicks = 1)),
)
internal val LIVE_HARBOUR_BYTES = (
    """{"v":1,"cardId":"harbour-strike","intents":[""" +
        """{"side":"sell","lots":2,"offsetTicks":-1},{"side":"buy","lots":1,"offsetTicks":1}]}"""
).encodeToByteArray()

/**
 * Stands in for the news desk: two cards with one-intent recorded desks, and a decoder that accepts
 * only [LIVE_HARBOUR_BYTES]. One-intent desks get the lesson without returning buyers and longer desks
 * the one with them, so a test can tell which desk reached the books.
 */
internal class FakeNewsDesk : NewsDesk {
    var decodes = 0
        private set

    override fun cards(): List<NewsCard> = listOf(HARBOUR, DROUGHT)

    override fun recorded(cardId: String): Desk =
        Desk(cardId, listOf(DeskIntent(DeskSide.BUY, lots = 1, offsetTicks = 0)))

    override fun decodeDesk(cardId: String, bytes: ByteArray): DeskDecode {
        decodes++
        val known = cardId == HARBOUR.id && bytes.contentEquals(LIVE_HARBOUR_BYTES)
        return if (known) DeskDecode.Valid(LIVE_HARBOUR_DESK) else DeskDecode.Invalid("not a Desk v1 reply")
    }

    override fun ordersFor(desk: Desk): List<OrderIntent> = lessonOrders(buyersReturn = desk.intents.size > 1)
}

/** A scripted relay that records every request body and, like the real transport, reads no more than asked. */
internal class FakeTransport(private val reply: suspend () -> RelayResponse) : DeskTransport {
    val bodies = mutableListOf<String>()
    var cancelled = false
        private set

    override suspend fun post(body: ByteArray, readLimit: Int): RelayResponse {
        bodies += body.decodeToString()
        val response = try {
            reply()
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        }
        return RelayResponse(response.status, response.body.copyOf(minOf(response.body.size, readLimit)))
    }
}
