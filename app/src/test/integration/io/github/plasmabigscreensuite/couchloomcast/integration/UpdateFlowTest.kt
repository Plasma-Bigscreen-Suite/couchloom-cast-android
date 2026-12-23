package io.github.plasmabigscreensuite.couchloomcast.integration

import io.github.plasmabigscreensuite.couchloomcast.testing.FakeInstall
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeNotifier
import io.github.plasmabigscreensuite.couchloomcast.testing.FakePackages
import io.github.plasmabigscreensuite.couchloomcast.testing.FakeScheduling
import io.github.plasmabigscreensuite.couchloomcast.testing.MemoryPrefs
import io.github.plasmabigscreensuite.couchloomcast.testing.sha256
import io.github.plasmabigscreensuite.couchloomcast.update.GitHubReleases
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateStore
import io.github.plasmabigscreensuite.couchloomcast.update.UpdateUi
import io.github.plasmabigscreensuite.couchloomcast.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.time.Instant

/**
 * The updater end to end against a local stand-in for GitHub: the latest-release answer, a release
 * download that redirects to its asset host like github.com does, and the SHA256SUMS file. Only the
 * PackageManager and PackageInstaller are faked.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UpdateFlowTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val requests = mutableListOf<RecordedRequest>()

    private var tag = "v0.2.0"
    private var apk = "signed apk 0.2.0".toByteArray()
    private var sums: String? = null
    private var latestCode = 200

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val store = UpdateStore(MemoryPrefs())
    private val packages = FakePackages()
    private val install = FakeInstall()
    private val notifier = FakeNotifier()
    private val dir get() = File(tmp.root, "updates")

    @Before fun up() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(requests) { requests += request }
                val version = tag.removePrefix("v")
                return when (request.url.encodedPath) {
                    "/repos/Plasma-Bigscreen-Suite/couchloom-cast-android/releases/latest" ->
                        if (latestCode != 200) MockResponse.Builder().code(latestCode).addHeader("x-ratelimit-remaining", "0").build()
                        else json("""{"tag_name":"$tag","draft":false,"prerelease":false,"assets":[
                            {"name":"couchloom-cast-$version.apk","size":${apk.size},"browser_download_url":"${server.url("/download/$tag/couchloom-cast-$version.apk")}"},
                            {"name":"SHA256SUMS","size":90,"browser_download_url":"${server.url("/download/$tag/SHA256SUMS")}"}]}""")
                    "/download/$tag/couchloom-cast-$version.apk" ->
                        MockResponse.Builder().code(302).addHeader("Location", server.url("/assets/apk").toString()).build()
                    "/assets/apk" -> MockResponse.Builder().code(200).body(Buffer().write(apk)).build()
                    "/download/$tag/SHA256SUMS" ->
                        MockResponse.Builder().code(200).body(sums ?: "${sha256(apk)}  ./couchloom-cast-$version.apk\n").build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start(InetAddress.getByName("localhost"), 0)
    }

    @After fun down() { scope.cancel(); server.close() }

    private fun json(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()

    private fun updater() = Updater(scope, store,
        GitHubReleases(server.url("/repos/Plasma-Bigscreen-Suite/couchloom-cast-android/releases/latest").toString(), setOf(server.hostName), httpsOnly = false),
        packages, install, notifier, FakeScheduling(), openScreen = {}, unknownSources = { error("not used") }, dir = dir,
        installedVersion = "0.1.0", enabled = true, blocker = { null }, now = { Instant.parse("2026-12-23T03:00:00Z") })

    private val paths get() = synchronized(requests) { requests.map { it.url.encodedPath } }

    @Test fun aNewerSignedReleaseIsDownloadedCheckedAndInstalled() = runBlocking {
        val u = updater()
        u.update(manual = false)
        assertEquals(listOf("signed apk 0.2.0"), install.installed)
        assertEquals(listOf("signed apk 0.2.0"), packages.inspected)
        assertEquals(UpdateUi.Phase.INSTALLING, u.state.value.phase)
        assertFalse("nothing is left in app storage", dir.exists())
        assertEquals(listOf("/repos/Plasma-Bigscreen-Suite/couchloom-cast-android/releases/latest", "/download/v0.2.0/SHA256SUMS",
            "/download/v0.2.0/couchloom-cast-0.2.0.apk", "/assets/apk"), paths)
        synchronized(requests) {
            requests.forEach { r ->
                assertNull("no token", r.headers["Authorization"])
                assertEquals("no identifiers, the same for every phone", GitHubReleases.USER_AGENT, r.headers["User-Agent"])
            }
        }
    }

    @Test fun aTamperedDownloadIsNeverInstalled() = runBlocking {
        sums = "${sha256("the real apk".toByteArray())}  ./couchloom-cast-0.2.0.apk\n"
        val u = updater()
        u.update(manual = true)
        assertEquals("The download didn’t match its checksum. Nothing was installed.", u.state.value.result)
        assertTrue(install.installed.isEmpty())
        assertTrue("never handed to the PackageManager", packages.inspected.isEmpty())
        assertFalse(dir.exists())
    }

    @Test fun anOlderReleaseIsNeverInstalled() = runBlocking {
        tag = "v0.0.9"
        val u = updater()
        u.update(manual = true)
        assertEquals("Up to date.", u.state.value.result)
        assertEquals("nothing downloaded", 1, paths.size)
        assertTrue(install.installed.isEmpty())
    }

    @Test fun aRateLimitIsQuiet() = runBlocking {
        latestCode = 403
        val u = updater()
        u.update(manual = false)
        assertEquals("GitHub asked to wait. It will try again later.", u.state.value.result)
        assertTrue(notifier.calls.isEmpty())
        assertTrue(install.installed.isEmpty())
    }

    @Test fun offlineIsQuiet() = runBlocking {
        val u = updater()
        server.close()
        u.update(manual = false)
        assertEquals("Couldn’t reach GitHub. It will try again later.", u.state.value.result)
        assertTrue(notifier.calls.isEmpty())
    }
}
