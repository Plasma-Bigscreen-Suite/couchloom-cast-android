package io.github.plasmabigscreensuite.couchloomcast.transfer

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.plasmabigscreensuite.couchloomcast.TypedProvider
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeReceiverApi
import io.github.plasmabigscreensuite.couchloomcast.testing.apiError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException

/** Reading shared items through their grant, and the uploader's failure paths: each one deletes the partial file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransferTest {
    private val resolver = ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver
    private val reader = ContentSourceReader(resolver)
    private fun uri(name: String) = "content://${TypedProvider.AUTHORITY}/$name"

    @Before fun provider() { Robolectric.setupContentProvider(TypedProvider::class.java, TypedProvider.AUTHORITY) }

    @Test fun describeAsksTheProviderForNameSizeAndType() {
        assertEquals(SourceMeta("clip.mp4", 1000, "video/mp4"), reader.describe(SharedItem(uri("clip.mp4"), null, null, null)))
        // A name with path separators or control characters is made safe, and long names are cut.
        assertEquals("a_b", reader.describe(SharedItem(uri("a%2Fb"), "video/mp4", null, null)).name)
        assertEquals(120, reader.describe(SharedItem(uri("x".repeat(200) + ".mp4"), null, null, null)).name.length)
        // What the provider doesn't say comes from the share, then from safe defaults.
        assertEquals(SourceMeta("unsized.mp3", 5, "audio/mpeg"), reader.describe(SharedItem(uri("unsized.mp3"), null, null, 5)))
        assertEquals(SourceMeta("Shared file", -1, "application/octet-stream"), reader.describe(SharedItem(uri("empty"), null, null, null)))
        assertEquals(SourceMeta("Holiday.mp4", 7, "video/mp4"), reader.describe(SharedItem(uri("gone.mp4"), null, "Holiday.mp4", 7)))
        // A provider that refuses the query still leaves the share's own details.
        assertEquals(SourceMeta("Mine.jpg", -1, "image/jpeg"), reader.describe(SharedItem(uri("boom"), "image/jpeg", "Mine.jpg", null)))
    }

    @Test fun openReadsThroughTheResolver() {
        val f = File.createTempFile("clip", ".mp4").apply { writeBytes(byteArrayOf(1, 2, 3)); deleteOnExit() }
        assertEquals(listOf<Byte>(1, 2, 3), reader.open(SharedItem(Uri.fromFile(f).toString(), "video/mp4", null, null)).use { it.readBytes() }.toList())
        try { reader.open(SharedItem(uri("missing.mp4"), "video/mp4", null, null)); throw AssertionError("must fail") }
        catch (e: IOException) { assertTrue(e is FileNotFoundException || e.message == "source unavailable") }
    }

    // ---- uploader -----------------------------------------------------------------------------------

    private val item = SharedItem("content://media/1", "video/mp4", null, null)
    private val meta = SourceMeta("clip.mp4", 10, "video/mp4")

    private class Bytes(private val open: () -> InputStream) : SourceReader {
        override fun describe(item: SharedItem) = SourceMeta("clip.mp4", 10, "video/mp4")
        override fun open(item: SharedItem) = open()
    }

    private fun upload(api: FakeReceiverApi, reader: SourceReader = Bytes { ByteArrayInputStream(ByteArray(10)) }, m: SourceMeta = meta) =
        runBlocking { TransferUploader(api, reader).upload(item, m) { _, _ -> } }

    @Test fun createRefusalsAreExplained() {
        val api = FakeReceiverApi()
        mapOf(
            apiError("too_large", 413) to TransferUploader.Result.Failed("The TV doesn’t have enough space for this file.", false),
            apiError("unavailable", 503) to TransferUploader.Result.Failed("The TV is low on space or busy. Try again later.", true),
            apiError("forbidden", 403) to TransferUploader.Result.Failed("This phone can’t send files to this TV.", true),
        ).forEach { (error, expected) ->
            api.fail["transferCreate"] = { error }
            assertEquals(expected, upload(api))
        }
        api.fail["transferCreate"] = { IOException() }
        assertEquals(TransferUploader.Result.Failed("Couldn’t reach the TV.", true), upload(api))
        assertFalse("nothing was created, so nothing is deleted", api.called("transferDelete"))
    }

    @Test fun anUnknownSizeIsNotSent() {
        val api = FakeReceiverApi()
        val r = upload(api, m = meta.copy(size = -1)) as TransferUploader.Result.Failed
        assertFalse(r.retryable)
        assertTrue(api.calls.isEmpty())
    }

    @Test fun failuresAfterCreateDeleteThePartialFile() {
        fun check(api: FakeReceiverApi, reader: SourceReader, message: String) {
            val r = upload(api, reader) as TransferUploader.Result.Failed
            assertEquals(message, r.message)
            assertTrue(api.calls.toString(), api.called("transferDelete t-1"))
        }
        check(FakeReceiverApi(), Bytes { throw SecurityException("grant ended") }, "The file is no longer available on this phone.")
        check(FakeReceiverApi(), Bytes { ByteArrayInputStream(ByteArray(4)) }, "The file changed or was removed while sending.")
        check(FakeReceiverApi(), Bytes { object : InputStream() { override fun read() = throw SecurityException("revoked") } },
            "Permission to read this file ended. Share it again.")
        check(FakeReceiverApi().apply { fail["transferPut"] = { apiError("internal", 500) } }, Bytes { ByteArrayInputStream(ByteArray(10)) },
            "error internal")
        // The delete itself may fail too; the result is still the failure.
        check(FakeReceiverApi().apply { fail["transferPut"] = { IOException() }; fail["transferDelete"] = { IOException() } },
            Bytes { ByteArrayInputStream(ByteArray(10)) }, "The connection dropped at 0%.")
    }

    @Test fun cancelingDeletesThePartialFile() {
        // The upload is canceled while a chunk is on its way.
        val api = FakeReceiverApi().apply { fail["transferPut"] = { CancellationException("left the screen") } }
        try { upload(api); throw AssertionError("must be canceled") } catch (e: CancellationException) { assertEquals("left the screen", e.message) }
        assertTrue(api.calls.toString(), api.called("transferDelete t-1"))
    }
}
