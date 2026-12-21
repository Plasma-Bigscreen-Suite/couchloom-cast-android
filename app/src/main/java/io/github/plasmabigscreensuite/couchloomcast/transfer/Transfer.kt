package io.github.plasmabigscreensuite.couchloomcast.transfer

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import io.github.plasmabigscreensuite.couchloomcast.core.SharedItem
import io.github.plasmabigscreensuite.couchloomcast.net.ApiException
import io.github.plasmabigscreensuite.couchloomcast.net.CastApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

data class SourceMeta(val name: String, val size: Long, val mime: String)

/** Reads a shared or picked item through its temporary grant. Nothing is copied to app storage. */
interface SourceReader {
    fun describe(item: SharedItem): SourceMeta
    fun open(item: SharedItem): InputStream
}

class ContentSourceReader(private val resolver: ContentResolver) : SourceReader {
    override fun describe(item: SharedItem): SourceMeta {
        var name = item.displayName
        var size = item.size ?: -1L
        runCatching {
            resolver.query(Uri.parse(item.uri), arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        }
        val mime = item.mimeType ?: resolver.getType(Uri.parse(item.uri)) ?: "application/octet-stream"
        val safeName = (name ?: "Shared file").replace(Regex("""[\\/\u0000-\u001f]"""), "_").take(120)
        return SourceMeta(safeName, size, mime)
    }

    override fun open(item: SharedItem): InputStream =
        resolver.openInputStream(Uri.parse(item.uri)) ?: throw IOException("source unavailable")
}

/**
 * Chunked, cancellable upload to `POST/PUT/DELETE /api/v1/transfers`. Any failure or cancel deletes the
 * receiver's partial file so no temporary copy is left behind.
 */
class TransferUploader(private val api: CastApi, private val reader: SourceReader) {
    sealed interface Result {
        data class Done(val transferId: String) : Result
        data class Failed(val message: String, val retryable: Boolean) : Result
        data object Canceled : Result
    }

    suspend fun upload(item: SharedItem, meta: SourceMeta, progress: (Long, String) -> Unit): Result = withContext(Dispatchers.IO) {
        if (meta.size <= 0) return@withContext Result.Failed("This file’s size is unknown, so it can’t be sent safely.", false)
        val created = try {
            api.transferCreate(meta.name, meta.size, meta.mime)
        } catch (e: ApiException) {
            return@withContext Result.Failed(messageFor(e), e.code != "too_large")
        } catch (e: IOException) {
            return@withContext Result.Failed("Couldn’t reach the TV.", true)
        }
        val id = created.transferId
        val chunk = created.chunk.coerceIn(64L * 1024, 8L * 1024 * 1024).toInt()
        var sent = 0L
        try {
            val input = try { reader.open(item) } catch (e: Exception) {
                cleanup(id); return@withContext Result.Failed("The file is no longer available on this phone.", false)
            }
            input.use { stream ->
                val buf = ByteArray(chunk)
                while (sent < meta.size) {
                    val n = readFully(stream, buf, (meta.size - sent).coerceAtMost(chunk.toLong()).toInt())
                    if (n <= 0) { cleanup(id); return@withContext Result.Failed("The file changed or was removed while sending.", true) }
                    api.transferPut(id, sent, buf, n)
                    sent += n
                    progress(sent, id)
                }
            }
            Result.Done(id)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { cleanup(id) }
            throw e
        } catch (e: ApiException) {
            cleanup(id); Result.Failed(messageFor(e), e.code != "too_large")
        } catch (e: SecurityException) {
            cleanup(id); Result.Failed("Permission to read this file ended. Share it again.", false)
        } catch (e: IOException) {
            cleanup(id); Result.Failed("The connection dropped at ${(sent * 100 / meta.size)}%.", true)
        }
    }

    private fun readFully(s: InputStream, buf: ByteArray, want: Int): Int {
        var got = 0
        while (got < want) {
            val n = s.read(buf, got, want - got)
            if (n < 0) break
            got += n
        }
        return got
    }

    private suspend fun cleanup(id: String) { runCatching { api.transferDelete(id) } }

    private fun messageFor(e: ApiException) = when (e.code) {
        "too_large" -> "The TV doesn’t have enough space for this file."
        "unavailable" -> "The TV is low on space or busy. Try again later."
        "forbidden" -> "This phone can’t send files to this TV."
        else -> e.message
    }
}
