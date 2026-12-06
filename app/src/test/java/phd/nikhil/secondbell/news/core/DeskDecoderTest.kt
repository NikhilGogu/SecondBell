package phd.nikhil.secondbell.news.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskDecode
import phd.nikhil.secondbell.news.DeskIntent
import phd.nikhil.secondbell.news.DeskSide

class DeskDecoderTest {

    private val decoder = DeskDecoder(curatedIds = setOf(CARD, OTHER_CARD))

    @Test
    fun `accepts a desk in the wire format`() {
        val text = """{"v":1,"cardId":"$CARD","intents":[{"side":"buy","lots":3,"offsetTicks":1},""" +
            """{"side":"sell","lots":1,"offsetTicks":-2}]}"""
        val expected = Desk(
            CARD,
            listOf(DeskIntent(DeskSide.BUY, lots = 3, offsetTicks = 1), DeskIntent(DeskSide.SELL, lots = 1, offsetTicks = -2)),
        )
        assertEquals(DeskDecode.Valid(expected), decode(text))
    }

    @Test
    fun `accepts any field order and insignificant whitespace`() {
        val text = """
            {
              "intents" : [ { "offsetTicks" : 0, "lots" : 2, "side" : "sell" } ],
              "cardId" : "$CARD",
              "v" : 1
            }
        """
        assertEquals(DeskDecode.Valid(Desk(CARD, listOf(DeskIntent(DeskSide.SELL, 2, 0)))), decode(text))
    }

    @Test
    fun `reads escaped text by its meaning`() {
        assertTrue(decode(desk().replace("buy", "b\\u0075y")) is DeskDecode.Valid)
    }

    @Test
    fun `refuses anything over 4 KiB before reading it`() {
        val oversized = ByteArray(DESK_MAX_BYTES + 1) { '{'.code.toByte() }
        assertEquals(
            DeskDecode.Invalid("The desk is 4097 bytes, over the limit of 4096 bytes."),
            decoder.decode(CARD, oversized),
        )
    }

    @Test
    fun `accepts a valid desk of exactly 4 KiB`() {
        assertTrue(decode(desk().padEnd(DESK_MAX_BYTES, ' ')) is DeskDecode.Valid)
    }

    @Test
    fun `refuses bytes that are not UTF-8`() {
        val bytes = desk().toByteArray() + 0xFF.toByte()
        assertEquals(DeskDecode.Invalid("The desk is not UTF-8 text."), decoder.decode(CARD, bytes))
    }

    @Test
    fun `refuses text that is not strict JSON`() {
        val samples = listOf(
            "",
            "{",
            "﻿" + desk(),
            desk() + "{}",
            desk().replace("\"lots\":1", "\"lots\":01"),
            desk().replace("\"lots\":1", "\"lots\":NaN"),
            desk().replace("\"v\":1,", "\"v\":1,/* note */"),
            desk().replace("}]}", "},]}"),
            desk().replace('"', '\''),
            desk().replace("buy", "b\\qy"),
            desk().replace("buy", "b\u0001y"),
            desk().replace("buy", "b\\u00zzy"),
        )
        for (sample in samples) {
            val reason = reasonFor(sample)
            assertTrue("$sample gave $reason", reason.startsWith("The desk is not valid JSON: "))
        }
    }

    @Test
    fun `refuses repeated field names`() {
        val reason = reasonFor(desk().replace("\"lots\":1", "\"lots\":1,\"lots\":2"))
        assertTrue(reason, reason.startsWith("The desk is not valid JSON: repeated field name"))
    }

    @Test
    fun `refuses deep nesting without exhausting the stack`() {
        val nested = "[".repeat(1_900) + "]".repeat(1_900)
        val reason = reasonFor(desk().replace("{\"v\":1,", "{\"v\":1,\"extra\":$nested,"))
        assertTrue(reason, reason.startsWith("The desk is not valid JSON: values nested too deeply"))
    }

    @Test
    fun `refuses unknown and missing fields`() {
        assertEquals(
            "The desk may only have the fields v, cardId, intents.",
            reasonFor(desk().replace("{\"v\":1,", "{\"v\":1,\"note\":\"steady\",")),
        )
        assertEquals(
            "Intent 1 may only have the fields side, lots, offsetTicks.",
            reasonFor(desk(intents = """[{"side":"buy","lots":1,"offsetTicks":0,"price":10000}]""")),
        )
        assertEquals("The desk is missing the field intents.", reasonFor("""{"v":1,"cardId":"$CARD"}"""))
        assertEquals("Intent 1 is missing the field lots.", reasonFor(desk(intents = """[{"side":"buy","offsetTicks":0}]""")))
        assertEquals("The desk must be a JSON object.", reasonFor("[${desk()}]"))
        assertEquals("Intent 1 must be a JSON object.", reasonFor(desk(intents = """[["buy",1,0]]""")))
    }

    @Test
    fun `refuses any version but the number 1`() {
        for (version in listOf("2", "0", "\"1\"", "1.0", "true", "null")) {
            assertEquals(version, "The desk version must be 1.", reasonFor(desk().replace("\"v\":1", "\"v\":$version")))
        }
    }

    @Test
    fun `refuses a desk for another card or for a card that is not curated`() {
        assertEquals("The desk is for a different card.", reasonFor(desk(cardId = OTHER_CARD)))
        assertEquals("The desk is for a different card.", reasonFor(desk(cardId = CARD.uppercase())))
        assertEquals("The card ID must be text.", reasonFor(desk().replace("\"$CARD\"", "7")))
        assertEquals(
            DeskDecode.Invalid("nimbus-merger is not a curated card."),
            decoder.decode("nimbus-merger", desk(cardId = "nimbus-merger").toByteArray()),
        )
    }

    @Test
    fun `refuses an intent list that is empty, too long or not a list`() {
        val intent = """{"side":"buy","lots":1,"offsetTicks":0}"""
        fun intents(count: Int) = List(count) { intent }.joinToString(separator = ",", prefix = "[", postfix = "]")

        assertEquals("A desk needs 1 to 4 intents, not 0.", reasonFor(desk(intents = intents(0))))
        assertEquals("A desk needs 1 to 4 intents, not 5.", reasonFor(desk(intents = intents(5))))
        assertEquals("The intents must be a list.", reasonFor(desk(intents = intent)))
        assertTrue(decode(desk(intents = intents(4))) is DeskDecode.Valid)
    }

    @Test
    fun `refuses sides other than buy and sell`() {
        for (side in listOf("\"BUY\"", "\"Sell\"", "\"hold\"", "\"\"", "1", "null")) {
            val text = desk(intents = """[{"side":$side,"lots":1,"offsetTicks":0}]""")
            assertEquals(side, "Intent 1: side must be buy or sell.", reasonFor(text))
        }
    }

    @Test
    fun `refuses lots that are not whole numbers from 1 to 3`() {
        for (lots in listOf("0", "4", "-1", "\"2\"", "2.0", "2.5", "2e0", "true", "null", "99999999999999999999")) {
            val text = desk(intents = """[{"side":"buy","lots":$lots,"offsetTicks":0}]""")
            assertEquals(lots, "Intent 1: lots must be a whole number from 1 to 3.", reasonFor(text))
        }
    }

    @Test
    fun `refuses offsets that are not whole numbers from -2 to 2`() {
        for (offset in listOf("3", "-3", "\"1\"", "1.0", "1E0", "false", "[]")) {
            val text = desk(intents = """[{"side":"buy","lots":1,"offsetTicks":$offset}]""")
            assertEquals(offset, "Intent 1: offsetTicks must be a whole number from -2 to 2.", reasonFor(text))
        }
    }

    @Test
    fun `names the first bad intent by its position`() {
        val text = desk(intents = """[{"side":"buy","lots":1,"offsetTicks":0},{"side":"sell","lots":9,"offsetTicks":0}]""")
        assertEquals("Intent 2: lots must be a whole number from 1 to 3.", reasonFor(text))
    }

    private fun decode(text: String): DeskDecode = decoder.decode(CARD, text.toByteArray())

    private fun reasonFor(text: String): String {
        val result = decode(text)
        assertTrue("$text was accepted", result is DeskDecode.Invalid)
        return (result as DeskDecode.Invalid).reason
    }

    private fun desk(cardId: String = CARD, intents: String = """[{"side":"buy","lots":1,"offsetTicks":0}]""") =
        """{"v":1,"cardId":"$cardId","intents":$intents}"""

    private companion object {
        const val CARD = "harbour-fire"
        const val OTHER_CARD = "mill-strike"
    }
}
