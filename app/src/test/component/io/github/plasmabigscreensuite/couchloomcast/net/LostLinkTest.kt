package io.github.plasmabigscreensuite.couchloomcast.net

import android.system.ErrnoException
import android.system.OsConstants
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException

/** Which failures mean that the connection broke, and what the log says about each. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LostLinkTest {
    private val aborted = SocketException("recvfrom failed: 192.0.2.10").apply { initCause(ErrnoException("recvfrom", OsConstants.ECONNABORTED)) }

    @Test fun aBrokenConnectionIsTold() {
        for (e in listOf(aborted, SocketException("reset"), IOException("unexpected end of stream on https://192.0.2.10", EOFException()))) assertTrue("$e", e.isLostLink())
    }

    /** The TV's own no, a wait that ran out, another TV's key, an unreadable answer and a mistake of the app's. */
    @Test fun nothingElseIsTakenForOne() {
        for (e in listOf(
            ApiException("conflict", "busy", 409, null),
            SocketTimeoutException("timeout"),
            SSLHandshakeException("pin").apply { initCause(PinMismatchException("seen")) },
            UnreadableAnswerException(SerializationException("json")),
            IllegalStateException("closed"),
        )) assertFalse("$e", e.isLostLink())
    }

    @Test fun theLogNamesTheErrorAndNothingElse() {
        assertEquals("SocketException/ECONNABORTED", aborted.kinds())
        assertEquals("IOException/EOFException", IOException("https://192.0.2.10", EOFException()).kinds())
        assertEquals("conflict 409", ApiException("conflict", "busy", 409, null).kinds())
        assertEquals("errno 9999", ErrnoException("recvfrom", 9999).kinds())
    }
}
