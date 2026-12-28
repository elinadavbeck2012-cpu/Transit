package app.transitil

import app.transitil.data.GeoPoint
import app.transitil.data.Place
import app.transitil.data.Street
import app.transitil.data.StreetSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

class StreetSearchTest {
    private val here = GeoPoint(32.0, 34.8)

    private fun streets(text: String): StreetSearch {
        val bytes = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
        return StreetSearch { ByteArrayInputStream(bytes) }
    }

    private val sample = streets(
        "=עיר אלף\nאורן\t3200000\t3480000\nאורנים\t3200100\t3480000\nיוסף אורן\t3200200\t3480000\nחמישים 50\t3200300\t3480000\nהזית\t3200300\t3480000\n" +
            "=קרית בית\nאורן\t3300000\t3500000\nהגפן הקטנה\t3300000\t3500000",
    )

    private fun names(query: String, near: GeoPoint? = here) = sample.search(query, near, 10).streets.map { "${it.name}, ${it.city}" }

    @Test fun `every letter narrows the list`() {
        assertEquals(listOf("אורנים, עיר אלף", "אורן, עיר אלף"), names("אור").take(2).sortedByDescending { it.length })
        assertEquals(4, names("אור").size)
        assertEquals(listOf("אורן, עיר אלף", "אורן, קרית בית", "יוסף אורן, עיר אלף"), names("אורן"))
        assertEquals(listOf("אורנים, עיר אלף"), names("אורני"))
        assertTrue(names("אורניק").isEmpty())
    }

    @Test fun `a house number keeps the street`() {
        val found = sample.search("יוסף אורן 5", here, 10)
        assertEquals("5", found.house)
        assertEquals(listOf("יוסף אורן"), found.streets.map { it.name })
        assertEquals("7א", sample.search("הזית 7א עיר אלף", here, 10).house)
        assertEquals("a city chooses between streets", "קרית בית", sample.search("אורן 5 קריית בית", here, 10).streets.single().city)
    }

    @Test fun `a number in the name is not a house`() {
        assertNull(sample.search("חמישים 50", here, 10).house)
        assertEquals("3", sample.search("חמישים 50 3", here, 10).house)
        assertTrue(sample.search("5200", here, 10).streets.isEmpty())
    }

    @Test fun `word order, spelling and the word street do not matter`() {
        assertEquals(listOf("יוסף אורן, עיר אלף"), names("אורן יוסף"))
        assertEquals(listOf("הגפן הקטנה, קרית בית"), names("רחוב הגפן קריית"))
        assertEquals(listOf("הגפן הקטנה, קרית בית"), names("הגפן הקטינה"))
        assertEquals("5", sample.search("יסף אורן 5", here, 10).house)
        assertTrue("a city alone is not a street", names("קרית").isEmpty())
    }

    @Test fun `only the same house on the same street is exact`() {
        val street = Street("אורן", "עיר אלף", here)
        val answers = listOf(
            Place("אורן 55", "עיר אלף", here), Place("אורן 5", "רחוקה", GeoPoint(33.0, 35.0)), Place("אורן 5", "עיר אלף", GeoPoint(32.001, 34.8)),
        )
        assertEquals(GeoPoint(32.001, 34.8), StreetSearch.exactHouse(street, "5", answers)?.point)
        assertNull(StreetSearch.exactHouse(street, "6", answers))
        assertEquals(listOf("מוזיאון"), StreetSearch.others(listOf(street), listOf(Place("אורן", "עיר אלף", here), Place("מוזיאון", "", here))).map { it.name })
    }

    @Test fun `the shipped list covers the country and answers while typing`() {
        val real = StreetSearch { File("src/main/assets/streets.bin").inputStream() }
        for ((query, city) in listOf(
            "דיזנגוף 50" to "תל", "יפו 97" to "ירושלים", "הנשיא חיפה" to "חיפה", "הרצל רחובות" to "רחובות", "הנשיא חדרה" to "חדרה", "רגר באר שבע" to "באר",
        )) assertTrue(query, real.search(query, null, 10).streets.any { it.city.startsWith(city) })
        val start = System.nanoTime()
        repeat(20) { real.search("דיזנגוף 5", here, 10) }
        val each = (System.nanoTime() - start) / 20_000_000
        println("street search: $each ms")
        assertTrue("$each ms", each < 100)
    }
}
