package phd.nikhil.secondbell.news

import phd.nikhil.secondbell.market.OrderIntent

/** A fictional, curated news card. Desks react only to these; nothing is fetched. */
data class NewsCard(val id: String, val headline: String, val context: String)

enum class DeskSide { BUY, SELL }

/** One desk instruction: a side, 1 to 3 lots, and a price offset of -2 to 2 ticks. */
data class DeskIntent(val side: DeskSide, val lots: Int, val offsetTicks: Int)

/**
 * Desk v1, the only shape a recorded file or a Live reply may take:
 * `{"v":1,"cardId":"<curated id>","intents":[{"side":"buy"|"sell","lots":1..3,"offsetTicks":-2..2}]}`
 * with 1 to 4 intents and no other fields, at most 4 KiB.
 */
data class Desk(val cardId: String, val intents: List<DeskIntent>)

sealed interface DeskDecode {
    data class Valid(val desk: Desk) : DeskDecode

    data class Invalid(val reason: String) : DeskDecode
}

/** Where the desk shown to the learner came from. A recorded desk is never labelled Live. */
enum class DeskSource { RECORDED, LIVE }

/**
 * The news desk: curated cards, their reviewed recorded desks, the one validator used for both
 * recorded files and Live replies, and the deterministic orders a desk produces for both books.
 * The relay speaks the same format: `POST /v1/desk` with `{"v":1,"cardId":"<id>"}` returns a Desk v1
 * body with 200, or an error status (400 bad request, 404 unknown card, 429 rate limited,
 * 503 Live unavailable (switched off or not configured), 502 provider or validation failure, 504 timeout).
 */
interface NewsDesk {
    fun cards(): List<NewsCard>

    fun recorded(cardId: String): Desk

    fun decodeDesk(cardId: String, bytes: ByteArray): DeskDecode

    /** The complete order list for both exchanges: the seed book, the desk's intents and the lesson's fixed timing. */
    fun ordersFor(desk: Desk): List<OrderIntent>
}
