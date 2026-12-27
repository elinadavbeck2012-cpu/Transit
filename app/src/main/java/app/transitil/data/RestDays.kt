package app.transitil.data

import android.icu.util.HebrewCalendar
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate

enum class RestDay { SHABBAT_EVE, SHABBAT, HOLIDAY_EVE, HOLIDAY }

/** The holidays on which most public transport in Israel stops. */
internal fun isHoliday(date: LocalDate): Boolean {
    val hebrew = HebrewCalendar().apply {
        clear()
        timeInMillis = date.atTime(12, 0).atZone(IsraelZone).toInstant().toEpochMilli()
        timeZone = android.icu.util.TimeZone.getTimeZone(IsraelZone.id)
    }
    val day = hebrew.get(HebrewCalendar.DAY_OF_MONTH)
    return when (hebrew.get(HebrewCalendar.MONTH)) {
        HebrewCalendar.TISHRI -> day in setOf(1, 2, 10, 15, 22)
        HebrewCalendar.NISAN -> day == 15 || day == 21
        HebrewCalendar.SIVAN -> day == 6
        else -> false
    }
}

/** Whether to warn, at [time], that service is thin. From noon on the day before, until the evening of the day itself. */
fun restDay(time: Instant): RestDay? {
    val local = time.atZone(IsraelZone)
    val today = local.toLocalDate()
    if (local.hour < 20) {
        if (isHoliday(today)) return RestDay.HOLIDAY
        if (today.dayOfWeek == DayOfWeek.SATURDAY) return RestDay.SHABBAT
    }
    if (local.hour >= 12) {
        if (isHoliday(today.plusDays(1))) return RestDay.HOLIDAY_EVE
        if (today.dayOfWeek == DayOfWeek.FRIDAY) return RestDay.SHABBAT_EVE
    }
    return null
}
