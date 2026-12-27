package io.github.plasmabigscreensuite.couchloomcast.net

import android.system.ErrnoException
import android.system.OsConstants
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.io.InterruptedIOException
import java.security.cert.CertificateException

private fun Throwable.chain() = generateSequence(this) { it.cause }.take(6)

/**
 * The connection broke under the request. Not so for what the TV said itself, an answer that can't be read,
 * another TV's key or a wait that ran out: asking again at once would end the same way.
 */
fun Throwable.isLostLink(): Boolean =
    this is IOException && chain().none { it is InterruptedIOException || it is CertificateException || it is SerializationException }

/**
 * What went wrong, for the log: the types of the error and its causes, the system's error and the TV's code.
 * Never the messages, which can hold the TV's address.
 */
fun Throwable.kinds(): String = chain().joinToString("/") {
    when (it) {
        is ApiException -> "${it.code} ${it.http}"
        is ErrnoException -> OsConstants.errnoName(it.errno) ?: "errno ${it.errno}"
        else -> it.javaClass.simpleName
    }
}
