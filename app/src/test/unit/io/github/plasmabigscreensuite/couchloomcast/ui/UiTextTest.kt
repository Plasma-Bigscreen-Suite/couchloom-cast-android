package io.github.plasmabigscreensuite.couchloomcast.ui

import io.github.plasmabigscreensuite.couchloomcast.core.Status
import io.github.plasmabigscreensuite.couchloomcast.ui.screens.statusLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UiTextTest {
    @Test fun statusLabelsAreDistinct() {
        val all = listOf(Status.PLAYING, Status.PAUSED, Status.READY, Status.OPENING, Status.QUEUED, Status.AWAITING, Status.ENDED,
            Status.DECLINED, Status.EXPIRED, Status.CANCELED, Status.FAILED)
        assertEquals(all.size, all.map(::statusLabel).toSet().size)
        assertEquals("Now playing", statusLabel(Status.PLAYING))
        assertEquals("buffering", statusLabel("buffering"))
    }

    @Test fun kinds() {
        assertEquals("File", kindOf(null))
        assertEquals("Video", kindOf("video/mp4"))
        assertEquals("Audio", kindOf("audio/flac"))
        assertEquals("Photo", kindOf("image/jpeg"))
        assertEquals("File", kindOf("application/pdf"))
    }

    @Test fun addresses() {
        assertEquals("fe80::1" to 9000, parseHostPort("[fe80::1]:9000"))
        assertEquals("fe80::1" to 8771, parseHostPort("[fe80::1]:99999"))
        assertNull(parseHostPort(""))
        assertNull(parseHostPort("a".repeat(254)))
        assertNull(parseHostPort("a:b:c"))
        assertNull(parseHostPort(".tv"))
        assertNull(parseHostPort("-tv"))
        assertNull(parseHostPort("tv:port"))
        assertEquals("tv.local" to 8771, parseHostPort("http://tv.local/pair"))
    }
}
