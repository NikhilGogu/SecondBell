package phd.nikhil.secondbell.news.client

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Connecting, and each read, gives up inside the client's total wait. */
private const val SOCKET_TIMEOUT_MS = 8_000

/** The one path the relay serves. Nothing strips a prefix in front of it, so the build gives only an origin. */
private const val DESK_PATH = "/v1/desk"

/**
 * Posts desk requests to `/v1/desk` on [relayOrigin], an `https://host` or `https://host:port` with no
 * path. Only a build given the entrant's approved relay creates one, so every other build never opens
 * a socket.
 */
class HttpsDeskTransport(relayOrigin: String) : DeskTransport {
    init {
        require(isHttpsOrigin(relayOrigin)) {
            "The relay must be an https:// origin with a host and no path, query, fragment or user name"
        }
    }

    private val endpoint = URL("$relayOrigin$DESK_PATH")

    override suspend fun post(body: ByteArray, readLimit: Int): RelayResponse = withContext(Dispatchers.IO) {
        val connection = endpoint.openConnection() as HttpsURLConnection
        // A blocking socket read ignores cancellation, so a cancelled request closes the socket under it.
        val disconnectOnCancel = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                connection.disconnect()
            }
        }
        try {
            runInterruptible { connection.exchange(body, readLimit) }
        } finally {
            disconnectOnCancel.cancel()
        }
    }
}

/**
 * True for `https://host` or `https://host:port` and nothing more, checked before the desk path is
 * appended so that no path, query or fragment of the caller's can take the appended path over.
 */
private fun isHttpsOrigin(address: String): Boolean {
    val uri = try {
        URI(address)
    } catch (e: URISyntaxException) {
        return false
    }
    return uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null &&
        uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null
}

private fun HttpsURLConnection.exchange(body: ByteArray, readLimit: Int): RelayResponse {
    requestMethod = "POST"
    connectTimeout = SOCKET_TIMEOUT_MS
    readTimeout = SOCKET_TIMEOUT_MS
    instanceFollowRedirects = false
    useCaches = false
    doOutput = true
    setRequestProperty("Content-Type", "application/json")
    setFixedLengthStreamingMode(body.size)
    outputStream.use { it.write(body) }
    val status = responseCode
    val reply = if (status < 400) inputStream else errorStream
    return RelayResponse(status, reply?.use { it.readNBytes(readLimit) } ?: ByteArray(0))
}
