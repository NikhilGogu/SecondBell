package phd.nikhil.secondbell.news.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskDecode
import phd.nikhil.secondbell.news.DeskIntent
import phd.nikhil.secondbell.news.DeskSide

/** The shared fixtures in spec/desks/fixtures, which the relay checks too, run through the app's decoder. */
class SharedFixturesTest {

    private val news = bundledNewsDesk
    private val cases = fixtureCases()

    @Test
    fun `fixtures cover every rule with good and bad cases`() {
        assertTrue(cases.count { it.valid } > news.cards().size)
        assertEquals(
            setOf("size", "encoding", "syntax", "fields", "version", "card", "intents", "side", "lots", "offsetTicks"),
            cases.mapNotNull { it.rule }.toSet(),
        )
    }

    @Test
    fun `every good fixture decodes to the desk it describes`() {
        for (case in cases.filter { it.valid }) {
            assertEquals(case.file, DeskDecode.Valid(checkNotNull(case.desk)), news.decodeDesk(case.cardId, case.bytes()))
        }
    }

    @Test
    fun `every bad fixture is refused so no order is built from it`() {
        for (case in cases.filterNot { it.valid }) {
            assertTrue(case.file, news.decodeDesk(case.cardId, case.bytes()) is DeskDecode.Invalid)
        }
    }

    @Test
    fun `every recorded desk is also a good fixture byte for byte`() {
        for (card in news.cards()) {
            assertArrayEquals(card.id, specFile("fixtures/good/${card.id}.json"), bundledAsset(recordedDeskAsset(card.id)))
        }
    }
}

/** One entry of fixtures/cases.json: a file, the card it is requested for and the expected outcome. */
private class FixtureCase(json: JsonObject) {
    val file = json.text("file")
    val cardId = json.text("cardId")
    val valid = (json.fields.getValue("valid") as JsonBoolean).value
    val rule = (json.fields["rule"] as? JsonString)?.value
    val desk = (json.fields["desk"] as? JsonObject)?.let(::deskOf)

    fun bytes(): ByteArray = specFile("fixtures/$file")
}

private fun fixtureCases(): List<FixtureCase> {
    val manifest = parseJson(specFile("fixtures/cases.json").decodeToString()) as JsonObject
    return (manifest.fields.getValue("cases") as JsonArray).items.map { FixtureCase(it as JsonObject) }
}

private fun deskOf(json: JsonObject) = Desk(
    cardId = json.text("cardId"),
    intents = (json.fields.getValue("intents") as JsonArray).items.map { item ->
        val intent = item as JsonObject
        DeskIntent(
            side = DeskSide.valueOf(intent.text("side").uppercase()),
            lots = intent.whole("lots"),
            offsetTicks = intent.whole("offsetTicks"),
        )
    },
)

private fun JsonObject.text(name: String) = (fields.getValue(name) as JsonString).value

private fun JsonObject.whole(name: String) = (fields.getValue(name) as JsonNumber).literal.toInt()
