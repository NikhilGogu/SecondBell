package phd.nikhil.secondbell.news.core

import phd.nikhil.secondbell.news.NewsCard

private val CARD_LIST_FIELDS = setOf("v", "cards")
private val CARD_FIELDS = setOf("id", "headline", "context")

/** Card IDs name asset files and travel to the relay, so they stay lowercase words joined by hyphens. */
private val CARD_ID = Regex("[a-z0-9]+(-[a-z0-9]+)*")

/**
 * Reads the bundled card list, `{"v":1,"cards":[{"id":..,"headline":..,"context":..}]}`. It ships
 * inside the app, so a malformed list is a build defect and fails loudly.
 */
internal fun parseCards(bytes: ByteArray): List<NewsCard> {
    val list = exactFields(parseJson(bytes.decodeToString()), CARD_LIST_FIELDS)
    check(list != null && (list.getValue("v") as? JsonNumber)?.wholeOrNull() == 1L) {
        "The card list must be a version 1 object"
    }
    val cards = (list.getValue("cards") as? JsonArray)?.items.orEmpty().map(::parseCard)
    check(cards.isNotEmpty()) { "The card list is empty" }
    check(cards.distinctBy { it.id }.size == cards.size) { "Card IDs must be unique" }
    return cards
}

private fun parseCard(value: JsonValue): NewsCard {
    val fields = checkNotNull(exactFields(value, CARD_FIELDS)) { "A card has exactly an id, a headline and a context" }
    fun text(name: String): String =
        checkNotNull((fields.getValue(name) as? JsonString)?.value?.takeIf { it.isNotBlank() }) { "Card $name must be text" }
    val id = text("id")
    check(CARD_ID.matches(id)) { "Card ID $id must be lowercase words joined by hyphens" }
    return NewsCard(id, headline = text("headline"), context = text("context"))
}

private fun exactFields(value: JsonValue, names: Set<String>): Map<String, JsonValue>? =
    (value as? JsonObject)?.fields?.takeIf { it.keys == names }
