package app.transitil

import app.transitil.data.IsraelZone
import app.transitil.data.RestDay
import app.transitil.data.isHoliday
import app.transitil.data.restDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
class RestDaysTest {
    private fun at(time: String) = restDay(LocalDateTime.parse(time).atZone(IsraelZone).toInstant())

    @Test fun `the holidays of 2027`() {
        val days = generateSequence(LocalDate.of(2027, 1, 1)) { it.plusDays(1) }.takeWhile { it.year == 2027 }.filter(::isHoliday).toList()
        // Passover, Shavuot, Rosh Hashana, Yom Kippur, Sukkot and Simchat Torah, in the year 5787 and 5788.
        assertEquals(
            listOf("2027-04-22", "2027-04-28", "2027-06-11", "2027-10-02", "2027-10-03", "2027-10-11", "2027-10-16", "2027-10-23").map(LocalDate::parse), days,
        )
    }

    @Test fun `from noon before until the evening`() {
        assertNull(at("2027-01-08T11:59"))
        assertEquals(RestDay.SHABBAT_EVE, at("2027-01-08T12:00"))
        assertEquals(RestDay.SHABBAT, at("2027-01-09T00:30"))
        assertEquals(RestDay.SHABBAT, at("2027-01-09T19:59"))
        assertNull(at("2027-01-09T20:00"))
        assertEquals(RestDay.HOLIDAY_EVE, at("2027-04-21T15:00"))
        assertEquals(RestDay.HOLIDAY, at("2027-04-22T10:00"))
        assertNull(at("2027-01-05T10:00"))
    }
}
