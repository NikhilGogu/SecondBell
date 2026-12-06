package phd.nikhil.secondbell.news.client

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import kotlin.time.Duration.Companion.milliseconds

class RelayClientTest {

    private val newsDesk = FakeNewsDesk()

    @Test
    fun `a request sends only the format version and the card ID and a valid reply becomes a desk`() = runBlocking {
        val transport = FakeTransport { RelayResponse(200, LIVE_HARBOUR_BYTES) }

        assertEquals(LiveResult.Answered(LIVE_HARBOUR_DESK), client(transport).requestDesk(HARBOUR.id))
        assertEquals(listOf("""{"v":1,"cardId":"harbour-strike"}"""), transport.bodies)
    }

    @Test
    fun `only a rate limit or a timeout names its reason and every other status reads as unavailable`() = runBlocking {
        // A 502 is a provider failure or a rejected desk and a 503 is Live switched off or no quota ledger.
        val failures = mapOf(
            204 to LiveFailure.UNAVAILABLE,
            302 to LiveFailure.UNAVAILABLE,
            400 to LiveFailure.UNAVAILABLE,
            404 to LiveFailure.UNAVAILABLE,
            429 to LiveFailure.RATE_LIMITED,
            500 to LiveFailure.UNAVAILABLE,
            502 to LiveFailure.UNAVAILABLE,
            503 to LiveFailure.UNAVAILABLE,
            504 to LiveFailure.TIMED_OUT,
        )
        for ((status, failure) in failures) {
            val result = client(FakeTransport { RelayResponse(status, LIVE_HARBOUR_BYTES) }).requestDesk(HARBOUR.id)
            assertEquals("status $status", LiveResult.Failed(failure), result)
        }
        assertEquals(0, newsDesk.decodes)
    }

    @Test
    fun `a malformed reply fails the shared decoder`() = runBlocking {
        val truncated = """{"v":1,"cardId":"harbour-strike","intents":[""".encodeToByteArray()

        val result = client(FakeTransport { RelayResponse(200, truncated) }).requestDesk(HARBOUR.id)

        assertEquals(LiveResult.Failed(LiveFailure.INVALID_REPLY), result)
        assertEquals(1, newsDesk.decodes)
    }

    @Test
    fun `an oversized reply is cut off and rejected before decoding`() = runBlocking {
        val oversized = LIVE_HARBOUR_BYTES + ByteArray(MAX_REPLY_BYTES)

        val result = client(FakeTransport { RelayResponse(200, oversized) }).requestDesk(HARBOUR.id)

        assertEquals(LiveResult.Failed(LiveFailure.INVALID_REPLY), result)
        assertEquals(0, newsDesk.decodes)
    }

    @Test
    fun `a relay that never answers times out within the total wait`() = runBlocking {
        val transport = FakeTransport { awaitCancellation() }

        assertEquals(LiveResult.Failed(LiveFailure.TIMED_OUT), client(transport).requestDesk(HARBOUR.id))
        assertTrue(transport.cancelled)
    }

    @Test
    fun `a socket timeout reads as a timeout and a refused connection as an unreachable relay`() = runBlocking {
        val slow = client(FakeTransport { throw SocketTimeoutException() })
        val refused = client(FakeTransport { throw ConnectException() })

        assertEquals(LiveResult.Failed(LiveFailure.TIMED_OUT), slow.requestDesk(HARBOUR.id))
        assertEquals(LiveResult.Failed(LiveFailure.UNREACHABLE), refused.requestDesk(HARBOUR.id))
    }

    @Test
    fun `cancelling the caller cancels the request in flight`() = runBlocking {
        val transport = FakeTransport { awaitCancellation() }
        val request = launch { RelayClient(transport, newsDesk::decodeDesk).requestDesk(HARBOUR.id) }
        yield()

        request.cancelAndJoin()

        assertTrue(transport.cancelled)
    }

    private fun client(transport: DeskTransport) =
        RelayClient(transport, newsDesk::decodeDesk, totalWait = 100.milliseconds)
}
