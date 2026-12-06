package phd.nikhil.secondbell.news.client

import kotlinx.coroutines.withTimeoutOrNull
import phd.nikhil.secondbell.news.Desk
import phd.nikhil.secondbell.news.DeskDecode
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Desk v1 replies are at most 4 KiB, so the client never reads more than one byte past that. */
const val MAX_REPLY_BYTES = 4 * 1024

private val DEFAULT_TOTAL_WAIT = 10.seconds

/** A relay reply: its HTTP status and the start of its body, never longer than the read limit. */
class RelayResponse(val status: Int, val body: ByteArray)

/** The app's only network hop, behind an interface so tests can script and count every request. */
fun interface DeskTransport {
    /** Posts [body] to the relay's desk endpoint and returns the status with at most [readLimit] bytes of the reply. */
    suspend fun post(body: ByteArray, readLimit: Int): RelayResponse
}

/**
 * Why a Live request produced no desk. A relay status names only what is certain: a 502 or a 503 has
 * more than one cause, so those and every other refusal read as [UNAVAILABLE].
 */
enum class LiveFailure { UNAVAILABLE, TIMED_OUT, RATE_LIMITED, UNREACHABLE, INVALID_REPLY }

sealed interface LiveResult {
    data class Answered(val desk: Desk) : LiveResult

    data class Failed(val failure: LiveFailure) : LiveResult
}

/**
 * Asks the relay for one card's desk. A request sends only the format version and the card ID, waits
 * at most [totalWait] in all and reads at most one byte past [MAX_REPLY_BYTES]. A reply becomes a desk
 * only once [decode], the validator every recorded desk passes too, accepts it. Cancelling the caller
 * cancels the request, and nothing is retried.
 */
class RelayClient(
    private val transport: DeskTransport,
    private val decode: (cardId: String, bytes: ByteArray) -> DeskDecode,
    private val totalWait: Duration = DEFAULT_TOTAL_WAIT,
) {
    suspend fun requestDesk(cardId: String): LiveResult {
        val response = try {
            withTimeoutOrNull(totalWait) { transport.post(requestBody(cardId), readLimit = MAX_REPLY_BYTES + 1) }
        } catch (e: SocketTimeoutException) {
            return LiveResult.Failed(LiveFailure.TIMED_OUT)
        } catch (e: IOException) {
            return LiveResult.Failed(LiveFailure.UNREACHABLE)
        }
        return response?.toResult(cardId) ?: LiveResult.Failed(LiveFailure.TIMED_OUT)
    }

    private fun RelayResponse.toResult(cardId: String): LiveResult = when (status) {
        200 -> decodeBody(cardId)
        429 -> LiveResult.Failed(LiveFailure.RATE_LIMITED)
        504 -> LiveResult.Failed(LiveFailure.TIMED_OUT)
        else -> LiveResult.Failed(LiveFailure.UNAVAILABLE)
    }

    private fun RelayResponse.decodeBody(cardId: String): LiveResult {
        if (body.size > MAX_REPLY_BYTES) return LiveResult.Failed(LiveFailure.INVALID_REPLY)
        return when (val decoded = decode(cardId, body)) {
            is DeskDecode.Valid -> LiveResult.Answered(decoded.desk)
            is DeskDecode.Invalid -> LiveResult.Failed(LiveFailure.INVALID_REPLY)
        }
    }
}

/** The whole Desk v1 request: `{"v":1,"cardId":"<id>"}`. */
private fun requestBody(cardId: String): ByteArray = """{"v":1,"cardId":${jsonString(cardId)}}""".encodeToByteArray()

private fun jsonString(value: String): String = buildString {
    append('"')
    for (char in value) {
        when {
            char == '"' || char == '\\' -> append('\\').append(char)
            char < ' ' -> append("\\u%04x".format(char.code))
            else -> append(char)
        }
    }
    append('"')
}
