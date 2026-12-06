package phd.nikhil.secondbell.news.core

import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskDecode
import phd.nikhil.secondbell.news.DeskIntent
import phd.nikhil.secondbell.news.DeskSide
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Desk v1 limits, shared by the decoder and the order builder. */
internal const val DESK_MAX_BYTES = 4 * 1024
internal val DESK_INTENT_COUNT = 1..4
internal val DESK_LOTS = 1..3
internal val DESK_OFFSET_TICKS = -2..2

private const val DESK_VERSION = 1L
private val DESK_FIELDS = setOf("v", "cardId", "intents")
private val INTENT_FIELDS = setOf("side", "lots", "offsetTicks")

/**
 * The one validator for Desk v1, used for recorded files and Live replies alike. It checks the size
 * before reading anything, then the text, the JSON and every field, and returns the whole desk or
 * the first problem, never part of a desk. Reasons never quote the input, so a hostile reply cannot
 * put its own words on screen.
 */
internal class DeskDecoder(private val curatedIds: Set<String>) {

    fun decode(requestedId: String, bytes: ByteArray): DeskDecode = try {
        DeskDecode.Valid(read(requestedId, bytes))
    } catch (rejection: DeskRejection) {
        DeskDecode.Invalid(rejection.reason)
    }

    private fun read(requestedId: String, bytes: ByteArray): Desk {
        if (bytes.size > DESK_MAX_BYTES) {
            reject("The desk is ${bytes.size} bytes, over the limit of $DESK_MAX_BYTES bytes.")
        }
        if (requestedId !in curatedIds) reject("$requestedId is not a curated card.")
        val fields = fieldsOf(parse(utf8(bytes)), subject = "The desk", expected = DESK_FIELDS)
        if ((fields.getValue("v") as? JsonNumber)?.wholeOrNull() != DESK_VERSION) reject("The desk version must be 1.")
        val cardId = (fields.getValue("cardId") as? JsonString)?.value ?: reject("The card ID must be text.")
        if (cardId != requestedId) reject("The desk is for a different card.")
        val intents = (fields.getValue("intents") as? JsonArray)?.items ?: reject("The intents must be a list.")
        if (intents.size !in DESK_INTENT_COUNT) {
            reject("A desk needs ${DESK_INTENT_COUNT.first} to ${DESK_INTENT_COUNT.last} intents, not ${intents.size}.")
        }
        return Desk(cardId, intents.mapIndexed { index, intent -> intentOf(intent, number = index + 1) })
    }

    private fun intentOf(value: JsonValue, number: Int): DeskIntent {
        val subject = "Intent $number"
        val fields = fieldsOf(value, subject, INTENT_FIELDS)
        val side = when ((fields.getValue("side") as? JsonString)?.value) {
            "buy" -> DeskSide.BUY
            "sell" -> DeskSide.SELL
            else -> reject("$subject: side must be buy or sell.")
        }
        val lots = fields.getValue("lots").wholeNumberIn(DESK_LOTS)
            ?: reject("$subject: lots must be a whole number from ${DESK_LOTS.first} to ${DESK_LOTS.last}.")
        val offsetTicks = fields.getValue("offsetTicks").wholeNumberIn(DESK_OFFSET_TICKS)
            ?: reject("$subject: offsetTicks must be a whole number from ${DESK_OFFSET_TICKS.first} to ${DESK_OFFSET_TICKS.last}.")
        return DeskIntent(side, lots, offsetTicks)
    }
}

/** The fields of [value], which must be an object with exactly the [expected] names. */
private fun fieldsOf(value: JsonValue, subject: String, expected: Set<String>): Map<String, JsonValue> {
    val fields = (value as? JsonObject)?.fields ?: reject("$subject must be a JSON object.")
    if (!expected.containsAll(fields.keys)) reject("$subject may only have the fields ${expected.joinToString()}.")
    expected.firstOrNull { it !in fields }?.let { reject("$subject is missing the field $it.") }
    return fields
}

private fun JsonValue.wholeNumberIn(range: IntRange): Int? =
    (this as? JsonNumber)?.wholeOrNull()?.takeIf { it in range.first.toLong()..range.last.toLong() }?.toInt()

private fun utf8(bytes: ByteArray): String = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (e: CharacterCodingException) {
    reject("The desk is not UTF-8 text.")
}

private fun parse(text: String): JsonValue = try {
    parseJson(text)
} catch (e: MalformedJsonException) {
    reject("The desk is not valid JSON: ${e.message}.")
}

/** Stops decoding at the first problem; [DeskDecoder.decode] turns it into [DeskDecode.Invalid]. */
private class DeskRejection(val reason: String) : Exception(reason)

private fun reject(reason: String): Nothing = throw DeskRejection(reason)
