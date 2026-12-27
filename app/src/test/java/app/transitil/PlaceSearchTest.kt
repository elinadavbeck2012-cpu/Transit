package app.transitil

import app.transitil.data.GeoPoint
import app.transitil.data.TransitousPlaceSearch
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class PlaceSearchTest {
    private val server = MockWebServer()
    @Before fun start() = server.start()
    @After fun stop() = server.close()
    private fun search() = TransitousPlaceSearch(OkHttpClient(), server.url("/geocode"))

    private fun item(type: String, name: String, lat: Double = 32.0, lon: Double = 34.8, city: String = "דוגמה") =
        """{"type":"$type","name":"$name","lat":$lat,"lon":$lon,"areas":[{"name":"ישראל","default":false},{"name":"$city","default":true}]}"""

    @Test fun `exact house number first, no stops, no repeats, only this region`() = runTest {
        server.enqueue(MockResponse(body = "[" + listOf(
            item("ADDRESS", "הרצל 106"), item("STOP", "הרצל 10"), item("ADDRESS", "הרצל 10"),
            item("ADDRESS", "הרצל 10", lat = 32.0001), item("PLACE", "הרצל 10", lat = 48.0, lon = 11.0, city = "רחוק"),
        ).joinToString(",") + "]"))
        val found = search().search("הרצל 10", GeoPoint(32.08765, 34.78123))
        assertEquals(listOf("הרצל 10", "הרצל 106"), found.map { it.name })
        assertEquals("דוגמה", found[0].area)
        val url = server.takeRequest().url
        assertEquals("only an approximate position is sent", "32.09,34.78", url.queryParameter("place"))
    }

    @Test fun `errors are reported as unavailable, not as no results`() = runTest {
        for (response in listOf(MockResponse(code = 503), MockResponse(body = "oops"))) {
            server.enqueue(response)
            assertTrue(runCatching { search().search("אבג", null) }.exceptionOrNull() is IOException)
        }
    }
}
