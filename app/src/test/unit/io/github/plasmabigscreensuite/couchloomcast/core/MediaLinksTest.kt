package io.github.plasmabigscreensuite.couchloomcast.core

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which links name something to play, and which addresses are the same thing. */
class MediaLinksTest {
    private fun link(url: String) = LinkValidator.validate(url)!!
    private fun names(url: String) = MediaLinks.namesMedia(link(url))

    @Test fun everyServiceTheTvOpensInAnAppIsKnown() {
        // The contract's table: what a dedicated resolver opens names something; the web resolver's links don't.
        val cases = listOf("share/payloads.json", "next/share/payloads.json")
            .flatMap { WireJson.parseToJsonElement(Fixtures.text(it)).jsonObject["cases"]!!.jsonArray }.map { it.jsonObject }
        for (c in cases) {
            val resolver = c["resolver"]?.jsonPrimitive?.content ?: continue
            val id = c["id"]!!.jsonPrimitive.content
            assertEquals(id, resolver != "web" && c["outcome"]!!.jsonPrimitive.content != "invalid_url", names(c["url"]!!.jsonPrimitive.content))
        }
    }

    @Test fun pagesThatNameNothing() {
        for (url in listOf("https://www.imdb.com/", "https://www.imdb.com/name/nm0000151/", "https://www.imdb.com/title/", "https://www.themoviedb.org/movie",
            "https://trakt.tv/users/alex", "https://www.netflix.com/browse", "https://www.hulu.com/welcome", "https://www.amazon.com/dp/B0ALPINE01",
            "https://www.youtube.com/@alpine", "https://www.youtube.com/watch", "https://www.youtube.com/playlist", "https://youtu.be/", "https://music.youtube.com/browse",
            "https://open.spotify.com/", "https://spotify.link/", "https://link.deezer.com/", "https://music.apple.com/us/browse", "https://podcasts.apple.com/us/charts",
            "https://vimeo.com/features")) {
            assertFalse(url, names(url))
            assertTrue(url, MediaLinks.match(link(url)) != null)
        }
        assertNull(MediaLinks.match(link("https://imdb.com.example.org/title/tt0111161/")))
    }

    @Test fun otherWaysToNameThings() {
        for (url in listOf("https://www.youtube.com/shorts/ALPINELIGHT", "https://www.youtube.com/playlist?list=PL1234567890", "https://music.youtube.com/browse/MPREb_1",
            "https://music.youtube.com/playlist?list=OL1", "https://music.apple.com/us/album/violet-hour/1440000000")) assertTrue(url, names(url))
    }

    @Test fun theSameThingOnce() {
        fun distinct(vararg urls: String) = MediaLinks.distinct(urls.map(::link)).map { it.url }
        assertEquals(listOf("https://a.example/v"), distinct("https://a.example/v", "http://www.a.example/v/"))
        assertEquals(listOf("https://a.example"), distinct("https://a.example", "https://a.example/"))
        assertEquals(2, distinct("https://a.example/v?a=1", "https://a.example/v?a=2").size)
        assertEquals(2, distinct("https://youtu.be/ALPINELIGHT", "https://music.youtube.com/watch?v=ALPINELIGHT").size)
        assertEquals(2, distinct("https://podcasts.apple.com/us/podcast/x/id15?i=1", "https://podcasts.apple.com/us/podcast/x/id15?i=2").size)
    }

    @Test fun addressesWithoutASchemeAndBareIds() {
        fun extract(s: String) = LinkValidator.extract(s).map { it.url }
        assertEquals(listOf("https://www.imdb.com/title/tt0111161/"), extract("The Shawshank Redemption (www.imdb.com/title/tt0111161/)."))
        assertEquals(listOf("https://youtu.be/ALPINELIGHT"), extract("watch youtu.be/ALPINELIGHT!"))
        assertEquals(listOf("https://www.imdb.com/title/tt0111161/"), extract("imdb:///title/tt0111161?ref=app"))
        assertEquals(listOf("https://www.imdb.com/title/tt0111161/"), extract("Alpine Light tt0111161"))
        // Never when there is a link, nor inside other words or addresses.
        assertEquals(listOf("https://a.example/tt0111161"), extract("https://a.example/tt0111161"))
        assertEquals(emptyList<String>(), extract("watt0111161 tt12 me@youtu.be/x a.example/x"))
    }

    @Test fun htmlGivesItsAnchorsThenItsText() {
        fun html(s: String?) = LinkValidator.extractHtml(s).map { it.url }
        assertEquals(listOf("https://a.example/v?a=1&b=2"), html("""<img src="https://a.example/logo.png"><a class=x HREF = 'https://a.example/v?a=1&amp;b=2'>Watch</a>"""))
        assertEquals(listOf("https://a.example/w"), html("<p>https://a.example/w</p>"))
        assertEquals(emptyList<String>(), html(null))
        assertEquals(emptyList<String>(), html(" "))
    }
}
