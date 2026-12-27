package app.transitil

import app.transitil.data.TimetableState
import app.transitil.data.TimetableStore
import app.transitil.data.UpdateResult
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TimetableStoreTest {
    private val server = MockWebServer()
    private val packed = gzip(miniBytes())

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun store() = TimetableStore(context, OkHttpClient(), server.url("/data"))
    private fun manifest(built: String, schema: Int = 1, sha: String = sha256(packed)) =
        MockResponse(body = """{"schema":$schema,"built_at":"$built","file":"transit.db.z","sha256":"$sha"}""")
    private fun file(bytes: ByteArray = packed) = MockResponse.Builder().body(Buffer().write(bytes)).build()

    /** The unit-test APK may contain the real timetable, which is newer than nothing but older than these. */
    private val far = "2099-01-01T00:00:00Z"

    @Test fun `installs a valid download`() = runTest {
        server.enqueue(manifest(far)); server.enqueue(file())
        val store = store()
        assertEquals(UpdateResult.UPDATED, store.update())
        assertTrue(store.state.value is TimetableState.Ready)
    }

    @Test fun `a damaged download keeps the current timetable`() = runTest {
        server.enqueue(manifest(far)); server.enqueue(file())
        val store = store()
        store.update()
        val before = store.state.value
        server.enqueue(manifest("2099-01-02T00:00:00Z")); server.enqueue(file(packed.copyOf(packed.size / 2)))
        assertEquals(UpdateResult.UNAVAILABLE, store.update())
        assertSame(before, store.state.value)
        assertTrue(File(context.noBackupFilesDir, "timetable").list()!!.none { it.startsWith("incoming") })
    }

    @Test fun `server failure and unknown format are reported`() = runTest {
        server.enqueue(MockResponse(code = 404))
        assertEquals(UpdateResult.UNAVAILABLE, store().update())
        server.enqueue(manifest(far, schema = 2))
        assertEquals(UpdateResult.NEEDS_NEW_APP, store().update())
        server.enqueue(MockResponse(body = "<html>"))
        assertEquals(UpdateResult.UNAVAILABLE, store().update())
    }

    @Test fun `an older build is not installed`() = runTest {
        server.enqueue(manifest(far)); server.enqueue(file())
        val store = store()
        store.update()
        server.enqueue(manifest("2000-01-01T00:00:00Z"))
        assertEquals(UpdateResult.UP_TO_DATE, store.update())
    }
}
