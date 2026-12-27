package app.transitil

import app.transitil.data.AppCheck
import app.transitil.data.AppUpdateState
import app.transitil.data.AppUpdates
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AppUpdatesTest {
    private val server = MockWebServer()
    private val apk = ByteArray(200_000) { it.toByte() }
    private val installed = mutableListOf<ByteArray>()

    @Before fun start() = server.start()
    @After fun stop() {
        server.close()
        File(context.cacheDir, "update.apk").delete()
    }

    private fun updates() = AppUpdates(context, OkHttpClient(), server.url("/latest"), 5) { installed += it.readBytes() }
    private fun manifest(code: Int) = MockResponse(
        body = """{"version_code":$code,"version_name":"9.0","file":"Transit.apk","size":${apk.size},"sha256":"${sha256(apk)}"}""",
    )
    private fun file(bytes: ByteArray) = MockResponse.Builder().body(Buffer().write(bytes)).build()

    @Test fun `a newer version is offered, downloaded and handed to Android`() = runTest {
        val updates = updates()
        server.enqueue(manifest(6)); server.enqueue(file(apk))
        assertEquals(AppCheck.NEWER, updates.check())
        assertTrue(updates.state.value is AppUpdateState.Available)
        updates.downloadAndInstall()
        assertTrue(installed.single().contentEquals(apk))
        assertTrue(updates.state.value is AppUpdateState.Installing)
        // Trying again uses the file that is already here.
        updates.downloadAndInstall()
        assertEquals(2, installed.size)
        assertEquals(2, server.requestCount)
    }

    @Test fun `a damaged download is never installed`() = runTest {
        val updates = updates()
        server.enqueue(manifest(6)); server.enqueue(file(apk.copyOf(1000)))
        updates.check()
        updates.downloadAndInstall()
        assertTrue(installed.isEmpty())
        assertTrue(updates.state.value is AppUpdateState.Failed)
    }

    @Test fun `the same or an older version is not offered`() = runTest {
        val updates = updates()
        server.enqueue(manifest(5)); server.enqueue(manifest(4))
        repeat(2) { assertEquals(AppCheck.UP_TO_DATE, updates.check()) }
        assertEquals(AppUpdateState.None, updates.state.value)
    }

    @Test fun `no release and a strange answer say so`() = runTest {
        val updates = updates()
        server.enqueue(MockResponse(code = 404)); server.enqueue(MockResponse(body = "<html>"))
        repeat(2) { assertEquals(AppCheck.UNAVAILABLE, updates.check()) }
    }

    @Test fun `after the user refuses it is offered again`() = runTest {
        val updates = updates()
        server.enqueue(manifest(6)); server.enqueue(file(apk))
        updates.check(); updates.downloadAndInstall()
        updates.installEnded(cancelled = true)
        assertTrue(updates.state.value is AppUpdateState.Available)
    }
}
