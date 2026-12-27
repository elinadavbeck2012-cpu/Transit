package app.transitil

import app.transitil.data.GeoPoint
import app.transitil.data.SearchText
import app.transitil.data.VarintReader
import app.transitil.data.describeEnds
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CodecTest {
    @Test fun `reads the bytes the builder writes`() {
        val bytes = "000102d804dfc508".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val reader = VarintReader(bytes)
        assertEquals(listOf(0, -1, 1, 300, -70000), List(5) { reader.next() })
    }

    @Test fun `normalizes exactly like the builder`() {
        val vectors = org.json.JSONArray(javaClass.getResource("/normalize.json")!!.readText())
        for (i in 0 until vectors.length()) {
            val pair = vectors.getJSONArray(i)
            assertEquals(pair.getString(1), SearchText.normalize(pair.getString(0)))
        }
    }

    @Test fun `describes line ends by city`() {
        assertEquals("אשדוד ↔ ירושלים", describeEnds("מקיף א'/מורדי-אשדוד", "הרטום-ירושלים"))
        assertEquals("רחובות", describeEnds("מסוף-רחובות", "בית חולים-רחובות"))
    }

    @Test fun `measures distance`() {
        assertEquals(1112.0, GeoPoint(32.0, 34.8).metersTo(GeoPoint(32.01, 34.8)), 2.0)
    }
}
