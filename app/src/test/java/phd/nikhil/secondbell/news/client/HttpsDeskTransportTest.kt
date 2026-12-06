package phd.nikhil.secondbell.news.client

import org.junit.Assert.assertThrows
import org.junit.Test

/** Builds transports only; none of these tests opens a socket. */
class HttpsDeskTransportTest {

    @Test
    fun `an https origin with or without a port is accepted`() {
        HttpsDeskTransport("https://relay.example.com")
        HttpsDeskTransport("https://relay.example.com:8443")
    }

    @Test
    fun `an address the relay's one path cannot follow is refused`() {
        listOf(
            "https://relay.example.com/prefix",
            "https://relay.example.com/",
            "https://relay.example.com?key=1",
            "https://user@relay.example.com",
            "http://relay.example.com",
        ).forEach { address ->
            assertThrows(address, IllegalArgumentException::class.java) { HttpsDeskTransport(address) }
        }
    }

    @Test
    fun `the origin is checked before the desk path is appended`() {
        listOf(
            "https://relay.example.com/v1/desk#", // the fragment would swallow the appended path
            "https://relay.example.com#",
            "https://relay.example.com?",
            "https://",
            "https://:8443",
            "https:relay.example.com",
        ).forEach { address ->
            assertThrows(address, IllegalArgumentException::class.java) { HttpsDeskTransport(address) }
        }
    }
}
