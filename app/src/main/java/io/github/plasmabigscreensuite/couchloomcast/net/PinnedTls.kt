package io.github.plasmabigscreensuite.couchloomcast.net

import android.annotation.SuppressLint
import io.github.plasmabigscreensuite.couchloomcast.core.Pin
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Thrown during the TLS handshake when the TV presents a key other than the pinned one. */
class PinMismatchException(val seenPin: String) : CertificateException("The TV’s identity changed")

/**
 * Trusts exactly one key: the TV's long-lived identity, by SPKI SHA-256 pin. The TV's certificate is
 * self-signed, so no CA chain applies; identity is the pin, never the hostname or address.
 *
 * With [expectedPin] null the manager records the key and accepts it. That mode is used only for the
 * unauthenticated `GET /api/v1/info` on first contact; the learned pin is then shown to the person
 * (and checked against the discovery fingerprint) and every later request is pinned to it.
 */
// Deliberately custom: it trusts exactly one SPKI pin (the paired TV's) instead of any CA.
@SuppressLint("CustomX509TrustManager")
class PinTrustManager(
    private val expectedPin: String?,
    private val onSeen: (String) -> Unit = {},
) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("client certificates are not accepted")

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        val pin = Pin.of(leaf.publicKey)
        onSeen(pin)
        if (expectedPin != null && !Pin.matches(expectedPin, pin)) throw PinMismatchException(pin)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

object PinnedClients {
    private val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.RESTRICTED_TLS, ConnectionSpec.MODERN_TLS))
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS) // pairing long poll is ≤25 s
            .writeTimeout(30, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            // OkHttp itself checks a connection only before a request that isn't a GET and after 10 s unused: older ones go.
            .connectionPool(ConnectionPool(5, 10, TimeUnit.SECONDS))
            .retryOnConnectionFailure(false) // retries are explicit and carry the same command_id
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun forPin(expectedPin: String?, onSeen: (String) -> Unit = {}): OkHttpClient {
        val tm = PinTrustManager(expectedPin, onSeen)
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), SecureRandom()) }
        return base.newBuilder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true } // identity is the pin, checked in the trust manager
            .build()
    }
}

/**
 * After one connection broke (the phone slept, the Wi-Fi changed) the unused ones next to it are likely dead
 * too: the next request opens its own. Closing them talks to the network, so never on the main thread.
 */
internal fun OkHttpClient.dropKeptConnections() = connectionPool.evictAll()
