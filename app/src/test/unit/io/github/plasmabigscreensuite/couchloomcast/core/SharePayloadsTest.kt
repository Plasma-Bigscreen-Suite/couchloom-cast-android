package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Share intake against the contract's table of what phone apps really send (`share/payloads.json`). */
class SharePayloadsTest {
    private val table = WireJson.parseToJsonElement(Fixtures.text("share/payloads.json")).jsonObject
    private val cases = listOf("share/payloads.json", "next/share/payloads.json")
        .flatMap { WireJson.parseToJsonElement(Fixtures.text(it)).jsonObject["cases"]!!.jsonArray }.map { it.jsonObject }

    private fun JsonObject.str(key: String): String? = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    @Test fun everyPayloadGivesTheContractsLink() {
        assertTrue("the table has cases", cases.size > 40)
        for (c in cases) {
            val id = c.str("id")
            val out = ShareIntake.evaluate(ShareInput(ShareIntake.ACTION_SEND, "text/plain", c.str("text"), c.str("subject"), emptyList(), c.str("title")))
            val url = c.str("url")
            if (url == null) {
                assertEquals(id, ShareOutcome.Rejected(ShareOutcome.Reason.NO_LINK), out)
                assertEquals(id, 0, c["links"]!!.jsonPrimitive.int)
                continue
            }
            val links = (out as ShareOutcome.Accepted).share as PendingShare.Links
            assertEquals(id, url, links.chosen.url)
            assertEquals(id, c["links"]!!.jsonPrimitive.int, links.links.size)
        }
    }

    @Test fun theTrackingListIsTheContracts() =
        assertEquals(table["tracking_parameters"]!!.jsonArray.map { it.jsonPrimitive.content }, LinkCleaner.tracking)

    @Test fun cleaningKeepsTheRestAsItWas() {
        assertEquals("https://a.example/v", LinkCleaner.clean("https://a.example/v"))
        assertEquals("https://a.example/v", LinkCleaner.clean("https://a.example/v?utm_source=x&UTM_MEDIUM=y"))
        assertEquals("https://a.example/v?q=a%20b&t=1", LinkCleaner.clean("https://a.example/v?q=a%20b&&fbclid=1&t=1"))
        assertEquals("https://a.example/v?t=1#t=10", LinkCleaner.clean("https://a.example/v?si=1&t=1#t=10"))
        assertEquals("https://a.example/v#x", LinkCleaner.clean("https://a.example/v?si=1#x"))
        // A question mark inside the fragment is not a query.
        assertEquals("https://a.example/#a?si=1", LinkCleaner.clean("https://a.example/#a?si=1"))
        assertTrue(LinkCleaner.isTracking("utm_campaign"))
        assertFalse(LinkCleaner.isTracking("utm"))
        assertFalse(LinkCleaner.isTracking("ref"))
    }

    @Test fun spotifyUrisBecomePages() {
        assertEquals(listOf("https://open.spotify.com/album/1A2GTWGtFfWp7KSQTwWOyo", "https://open.spotify.com/playlist/37i9dQ"),
            LinkValidator.extract("Play spotify:album:1A2GTWGtFfWp7KSQTwWOyo then SPOTIFY:PLAYLIST:37i9dQ").map { it.url })
        // Only whole URIs of a known kind.
        assertTrue(LinkValidator.extract("xspotify:track:abc spotify:user:abc spotify:track:").isEmpty())
    }

    @Test fun theTitleExtraIsReadLast() {
        val o = ShareIntake.evaluate(ShareInput(ShareIntake.ACTION_SEND, "text/plain", "https://a.example/1", null, emptyList(), "https://b.example/2"))
        assertEquals(listOf("https://a.example/1", "https://b.example/2"), ((o as ShareOutcome.Accepted).share as PendingShare.Links).links.map { it.url })
    }

    @Test fun everyRefusalExplainsItself() {
        val texts = ShareOutcome.Reason.entries.map { it.message() }
        assertEquals(ShareOutcome.Reason.entries.size, texts.toSet().size)
        assertEquals("There’s no web link in what you shared.", ShareOutcome.Reason.NO_LINK.message())
        assertEquals("That’s too many items at once. Share up to 50.", ShareOutcome.Reason.TOO_MANY.message())
    }
}
