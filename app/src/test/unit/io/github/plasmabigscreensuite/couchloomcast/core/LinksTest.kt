package io.github.plasmabigscreensuite.couchloomcast.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartTimeTest {
    @Test fun plainSeconds() = assertEquals(734.0, StartTime.fromUrl("https://youtu.be/abc?t=734")!!, 0.0)
    @Test fun secondsSuffix() = assertEquals(734.0, StartTime.fromUrl("https://youtu.be/abc?t=734s")!!, 0.0)
    @Test fun minutesSeconds() = assertEquals(734.0, StartTime.fromUrl("https://www.youtube.com/watch?v=abc&t=12m14s")!!, 0.0)
    @Test fun hoursMinutesSeconds() = assertEquals(3723.0, StartTime.parse("1h2m3s")!!, 0.0)
    @Test fun startParam() = assertEquals(734.0, StartTime.fromUrl("https://www.youtube.com/embed/abc?start=734")!!, 0.0)
    @Test fun fragmentClock() = assertEquals(734.0, StartTime.fromUrl("https://example.com/video.mp4#t=12:14")!!, 0.0)
    @Test fun fragmentSeconds() = assertEquals(734.0, StartTime.fromUrl("https://example.com/video.mp4#t=734")!!, 0.0)
    @Test fun longClock() = assertEquals(3723.0, StartTime.parse("1:02:03")!!, 0.0)
    @Test fun upperCase() = assertEquals(734.0, StartTime.parse("12M14S")!!, 0.0)

    @Test fun rejectsGarbage() {
        listOf("abc", "-5", "0", "", "12:75", "1:60:00", "9999999999", "12m14x", "s").forEach { assertNull(it, StartTime.parse(it)) }
        assertNull(StartTime.fromUrl("https://youtu.be/abc"))
        assertNull(StartTime.fromUrl("https://youtu.be/abc?t=javascript:alert(1)"))
    }

    @Test fun queryWinsOverFragment() = assertEquals(10.0, StartTime.fromUrl("https://x.example/v?t=10#t=20")!!, 0.0)

    @Test fun formats() {
        assertEquals("12:14", StartTime.format(734.0))
        assertEquals("45:07", StartTime.format(2707.0))
        assertEquals("3:47", StartTime.format(227.0))
        assertEquals("1:02:03", StartTime.format(3723.0))
        assertEquals("0:24", StartTime.format(24.0))
        assertEquals("--:--", StartTime.format(null))
    }
}

class LinkValidatorTest {
    @Test fun extractsLinkFromSharedText() {
        val l = LinkValidator.extract("Watch this: https://youtu.be/ALPINELIGHT?t=734.")
        assertEquals(1, l.size)
        assertEquals("https://youtu.be/ALPINELIGHT?t=734", l[0].url)
        assertEquals("youtu.be", l[0].host)
        assertEquals(734.0, l[0].startTime!!, 0.0)
    }

    @Test fun keepsBalancedParens() {
        assertEquals("https://en.wikipedia.org/wiki/Film_(genre)", LinkValidator.extract("(see https://en.wikipedia.org/wiki/Film_(genre))")[0].url)
    }

    @Test fun multipleLinksInOrderDeduplicated() {
        val l = LinkValidator.extract("a https://a.example/1 b https://b.example/2 and again https://a.example/1")
        assertEquals(listOf("https://a.example/1", "https://b.example/2"), l.map { it.url })
    }

    @Test fun rejectsUnsafe() {
        assertNull(LinkValidator.validate("javascript:alert(1)"))
        assertNull(LinkValidator.validate("file:///sdcard/x.mp4"))
        assertNull(LinkValidator.validate("content://media/external/1"))
        assertNull(LinkValidator.validate("https://user:pass@example.com/x"))
        assertNull(LinkValidator.validate("https://"))
        assertNull(LinkValidator.validate("https://example.com/" + "a".repeat(LinkValidator.MAX_URL_LENGTH)))
        assertTrue(LinkValidator.extract("no links here").isEmpty())
    }
}
