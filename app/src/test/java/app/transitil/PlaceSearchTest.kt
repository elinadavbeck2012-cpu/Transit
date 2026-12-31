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
    private fun search() = TransitousPlaceSearch(OkHttpClient(), server.url("/geocode"), server.url("/reverse"))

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

    private fun address(street: String, lat: Double) = """{"type":"ADDRESS","name":"$street 1","street":"$street","houseNumber":"1","lat":$lat,"lon":34.8,"areas":[]}"""

    @Test fun `a place gets the street it is on, and near when it is only close`() = runTest {
        val library = """{"type":"PLACE","category":"library_16","name":"ספרייה","lat":32.0,"lon":34.8,"areas":[{"name":"דוגמה","default":true}]}"""
        server.enqueue(MockResponse(body = "[$library]"))
        val place = search().search("ספרייה", null).single()
        assertTrue(place.noStreet)
        for ((street, area) in listOf(
            // One hundred thousandth of a degree is about one meter.
            listOf(address("הזית", 32.0004), address("Hagefen", 32.0), address("הגפן", 32.00005)) to "הגפן, דוגמה",
            listOf(address("הזית", 32.0004)) to "ליד הזית, דוגמה",
            listOf(address("הזית", 32.01)) to "דוגמה",
            emptyList<String>() to "דוגמה",
        )) {
            server.enqueue(MockResponse(body = street.joinToString(",", "[", "]")))
            assertEquals(area, search().withStreet(place).area)
        }
        server.enqueue(MockResponse(body = "[${address("הגפן", 32.0)}]"))
        val asked = server.requestCount
        search().let { it.withStreet(place); assertEquals("הגפן, דוגמה", it.withStreet(place).area) }
        assertEquals("asked twice", asked + 1, server.requestCount)
    }

    @Test fun `towns and addresses need no street, and two branches in one city stay`() = runTest {
        fun place(category: String, name: String, lat: Double) =
            """{"type":"PLACE","category":"$category","name":"$name","lat":$lat,"lon":34.8,"areas":[{"name":"דוגמה","default":true}]}"""
        server.enqueue(MockResponse(body = "[" + listOf(
            place("library_16", "סניף", 32.0), place("library_16", "סניף", 32.001), place("library_16", "סניף", 32.02),
            place("suburb", "שכונה", 32.0), item("ADDRESS", "הגפן 1"),
        ).joinToString(",") + "]"))
        val found = search().search("סניף", null)
        assertEquals(listOf("סניף", "סניף", "שכונה", "הגפן 1"), found.map { it.name })
        assertEquals(listOf(true, true, false, false), found.map { it.noStreet })
    }

    @Test fun `errors are reported as unavailable, not as no results`() = runTest {
        for (response in listOf(MockResponse(code = 503), MockResponse(body = "oops"))) {
            server.enqueue(response)
            assertTrue(runCatching { search().search("אבג", null) }.exceptionOrNull() is IOException)
        }
    }
}
