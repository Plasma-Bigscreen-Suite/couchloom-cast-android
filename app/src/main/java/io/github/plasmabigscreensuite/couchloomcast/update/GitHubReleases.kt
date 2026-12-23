package io.github.plasmabigscreensuite.couchloomcast.update

import io.github.plasmabigscreensuite.couchloomcast.net.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** The answer to one request to the release server. */
sealed interface Fetched<out T> {
    data class Ok<T>(val value: T) : Fetched<T>
    /** GitHub's anonymous rate limit (60 requests an hour per address) was reached. */
    data object RateLimited : Fetched<Nothing>
    /** No network, or the server could not be reached. */
    data object Offline : Fetched<Nothing>
    data class Failed(val reason: String) : Fetched<Nothing>
}

/** Where updates come from. Production is [GitHubReleases]; tests use a local server. */
interface ReleaseSource {
    suspend fun latest(): Fetched<Release>
    suspend fun text(url: String, maxBytes: Long): Fetched<String>
    /** Streams [url] into [to] and answers the SHA-256 (hex) of what was written. */
    suspend fun download(url: String, to: File, maxBytes: Long): Fetched<String>
}

/**
 * GitHub's latest-release endpoint for this app's repository, over HTTPS. No token, no cookies and
 * no device or user identifiers are sent; every request, redirects included, may only go to
 * [allowedHosts] (GitHub and its release-asset download hosts).
 */
class GitHubReleases(
    private val latestUrl: String = LATEST_URL,
    private val allowedHosts: Set<String> = GITHUB_HOSTS,
    private val httpsOnly: Boolean = true,
    client: OkHttpClient = OkHttpClient(),
) : ReleaseSource {
    private class Blocked(url: String) : IOException("Blocked request to $url")

    private val client = client.newBuilder()
        .addNetworkInterceptor(Interceptor { chain -> chain.proceed(checked(chain.request())) })
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun checked(request: Request): Request {
        val url = request.url
        if ((httpsOnly && !url.isHttps) || url.host !in allowedHosts) throw Blocked(url.toString())
        return request
    }

    override suspend fun latest(): Fetched<Release> = get(latestUrl, "application/vnd.github+json", "No release has been published yet.") { r ->
        Releases.parse(r.body.string())?.let { Fetched.Ok(it) } ?: Fetched.Failed("GitHub sent a release this app can’t read.")
    }

    override suspend fun text(url: String, maxBytes: Long): Fetched<String> = get(url, "application/octet-stream", MISSING) { r ->
        val bytes = r.body.source().readByteArrayLimited(maxBytes) ?: return@get Fetched.Failed("The checksum list is too large.")
        Fetched.Ok(String(bytes, Charsets.UTF_8))
    }

    override suspend fun download(url: String, to: File, maxBytes: Long): Fetched<String> = get(url, "application/octet-stream", MISSING) { r ->
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buf = ByteArray(64 * 1024)
        r.body.byteStream().use { input ->
            to.outputStream().use { out ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return@get Fetched.Failed("The download is larger than an update can be.")
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
        }
        Fetched.Ok(digest.digest().toHex())
    }

    private suspend fun <T> get(url: String, accept: String, notFound: String, read: (Response) -> Fetched<T>): Fetched<T> = withContext(Dispatchers.IO) {
        val parsed = url.toHttpUrlOrNull() ?: return@withContext Fetched.Failed("The release points to an address this app can’t use.")
        val request = Request.Builder().url(parsed)
            .header("Accept", accept)
            .header("User-Agent", USER_AGENT)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        try {
            client.newCall(request).await().use { r ->
                when {
                    r.code == 429 || (r.code == 403 && r.header("x-ratelimit-remaining") == "0") -> Fetched.RateLimited
                    r.code == 404 -> Fetched.Failed(notFound)
                    r.isSuccessful -> read(r)
                    else -> Fetched.Failed("GitHub answered ${r.code}.")
                }
            }
        } catch (_: Blocked) {
            Fetched.Failed("The download was sent to a server other than GitHub, so it was stopped.")
        } catch (_: IOException) {
            Fetched.Offline
        }
    }

    companion object {
        const val LATEST_URL = "https://api.github.com/repos/Plasma-Bigscreen-Suite/couchloom-cast-android/releases/latest"
        /** The API, the release download links and the hosts GitHub redirects release assets to. */
        val GITHUB_HOSTS = setOf("api.github.com", "github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")
        /** The same for every installation: no version, model or identifier. */
        const val USER_AGENT = "CouchloomCast-Android-Updater"
        private const val MISSING = "A file of the release is missing on GitHub."
    }
}

/** Reads at most [max] bytes; null when the source holds more. */
private fun okio.BufferedSource.readByteArrayLimited(max: Long): ByteArray? {
    if (request(max + 1)) return null
    return readByteArray()
}
