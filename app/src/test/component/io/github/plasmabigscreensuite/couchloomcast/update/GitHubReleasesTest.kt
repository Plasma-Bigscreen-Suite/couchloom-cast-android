package io.github.plasmabigscreensuite.couchloomcast.update

import io.github.plasmabigscreensuite.couchloomcast.testing.sha256
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

/** The release client against a local server: headers, rate limits, offline, size limits and the host allow-list. */
class GitHubReleasesTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer

    @Before fun up() {
        server = MockWebServer()
        server.start(InetAddress.getByName("localhost"), 0)
    }

    @After fun down() = server.close()

    private fun source(hosts: Set<String> = setOf(server.hostName), httpsOnly: Boolean = false) =
        GitHubReleases(server.url("/repos/o/r/releases/latest").toString(), hosts, httpsOnly)

    private fun reply(code: Int = 200, body: String = "", vararg headers: Pair<String, String>) =
        server.enqueue(MockResponse.Builder().code(code).body(body).apply { headers.forEach { (k, v) -> addHeader(k, v) } }.build())

    @Test fun readsTheLatestReleaseAnonymously() = runBlocking {
        reply(body = """{"tag_name":"v0.2.0","assets":[]}""")
        assertEquals(Fetched.Ok(Release("v0.2.0")), source().latest())
        val req = server.takeRequest()
        assertEquals("/repos/o/r/releases/latest", req.url.encodedPath)
        assertEquals("application/vnd.github+json", req.headers["Accept"])
        assertEquals(GitHubReleases.USER_AGENT, req.headers["User-Agent"])
        assertEquals("2022-11-28", req.headers["X-GitHub-Api-Version"])
        assertNull("no token", req.headers["Authorization"])
        assertNull("no cookies", req.headers["Cookie"])
    }

    @Test fun answersOtherThanARelease() = runBlocking {
        val s = source()
        reply(404)
        assertEquals(Fetched.Failed("No release has been published yet."), s.latest())
        reply(403, "", "x-ratelimit-remaining" to "0")
        assertEquals(Fetched.RateLimited, s.latest())
        reply(429)
        assertEquals(Fetched.RateLimited, s.latest())
        reply(403)
        assertEquals(Fetched.Failed("GitHub answered 403."), s.latest())
        reply(502)
        assertEquals(Fetched.Failed("GitHub answered 502."), s.latest())
        reply(body = "<html>")
        assertEquals(Fetched.Failed("GitHub sent a release this app can’t read."), s.latest())
    }

    @Test fun noNetworkIsOffline() = runBlocking {
        val s = source()
        server.close()
        assertEquals(Fetched.Offline, s.latest())
    }

    @Test fun onlyAllowedHostsOverHttps() = runBlocking {
        assertEquals(Fetched.Failed("The download was sent to a server other than GitHub, so it was stopped."), source(httpsOnly = true).latest())
        assertEquals(Fetched.Failed("The download was sent to a server other than GitHub, so it was stopped."), source(hosts = setOf("api.github.com")).latest())
        assertEquals(0, server.requestCount)
        assertEquals(Fetched.Failed("The release points to an address this app can’t use."), source().text("not a url", 10))
    }

    @Test fun aRedirectToAnotherHostIsStopped() = runBlocking {
        val elsewhere = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        try {
            // A literal address: MockWebServer names both servers "localhost" in its URLs.
            reply(302, "", "Location" to "http://127.0.0.1:${elsewhere.port}/asset")
            assertEquals(Fetched.Failed("The download was sent to a server other than GitHub, so it was stopped."),
                source().download(server.url("/d/a.apk").toString(), tmp.newFile(), 100))
            assertEquals(0, elsewhere.requestCount)
        } finally {
            elsewhere.close()
        }
    }

    @Test fun checksumListsAreSmall() = runBlocking {
        val s = source()
        reply(body = "abc  ./x.apk\n")
        assertEquals(Fetched.Ok("abc  ./x.apk\n"), s.text(server.url("/SHA256SUMS").toString(), 100))
        assertEquals("application/octet-stream", server.takeRequest().headers["Accept"])
        reply(body = "x".repeat(101))
        assertEquals(Fetched.Failed("The checksum list is too large."), s.text(server.url("/SHA256SUMS").toString(), 100))
        reply(404)
        assertEquals(Fetched.Failed("A file of the release is missing on GitHub."), s.text(server.url("/SHA256SUMS").toString(), 100))
    }

    @Test fun downloadsAreHashedAndCapped() = runBlocking {
        val s = source()
        val body = "pretend apk ".repeat(10_000)
        reply(body = body)
        val file = tmp.newFile()
        assertEquals(Fetched.Ok(sha256(body.toByteArray())), s.download(server.url("/a.apk").toString(), file, 1_000_000))
        assertEquals(body, file.readText())
        reply(body = body)
        assertEquals(Fetched.Failed("The download is larger than an update can be."), s.download(server.url("/a.apk").toString(), file, 1_000))
    }
}
