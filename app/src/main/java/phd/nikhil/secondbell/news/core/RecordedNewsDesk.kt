package phd.nikhil.secondbell.news.core

import phd.nikhil.secondbell.market.OrderIntent
import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskDecode
import phd.nikhil.secondbell.news.NewsCard
import phd.nikhil.secondbell.news.NewsDesk

private const val CARDS_ASSET = "desks/cards.json"

internal fun recordedDeskAsset(cardId: String) = "desks/$cardId.json"

/**
 * The news desk this build ships: the curated cards and their reviewed recorded desks, read once
 * from the bundled assets and checked by the same decoder as Live replies. Nothing is fetched or
 * generated. [readAsset] returns the bytes of a path in the assets folder, for example
 * `{ path -> context.assets.open(path).use { it.readBytes() } }`.
 */
fun createNewsDesk(readAsset: (path: String) -> ByteArray): NewsDesk {
    val cards = parseCards(readAsset(CARDS_ASSET))
    val decoder = DeskDecoder(cards.mapTo(mutableSetOf()) { it.id })
    val recorded = cards.associate { card ->
        card.id to decoder.decodeRecorded(card.id, readAsset(recordedDeskAsset(card.id)))
    }
    return RecordedNewsDesk(cards, recorded, decoder)
}

private class RecordedNewsDesk(
    private val cards: List<NewsCard>,
    private val recordedDesks: Map<String, Desk>,
    private val decoder: DeskDecoder,
) : NewsDesk {

    override fun cards(): List<NewsCard> = cards

    override fun recorded(cardId: String): Desk =
        requireNotNull(recordedDesks[cardId]) { "$cardId is not a curated card" }

    override fun decodeDesk(cardId: String, bytes: ByteArray): DeskDecode = decoder.decode(cardId, bytes)

    /** Refuses a desk outside the Desk v1 limits whole, before building any order. */
    override fun ordersFor(desk: Desk): List<OrderIntent> {
        require(desk.cardId in recordedDesks) { "${desk.cardId} is not a curated card" }
        require(desk.keepsToLimits()) { "The desk for ${desk.cardId} breaks the Desk v1 limits" }
        return deskLessonOrders(desk)
    }
}

private fun DeskDecoder.decodeRecorded(cardId: String, bytes: ByteArray): Desk =
    when (val decoded = decode(cardId, bytes)) {
        is DeskDecode.Valid -> decoded.desk
        is DeskDecode.Invalid -> error("The recorded desk for $cardId is invalid: ${decoded.reason}")
    }
