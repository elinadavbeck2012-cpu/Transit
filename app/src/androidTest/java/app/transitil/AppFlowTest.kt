package app.transitil

import android.content.Intent
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.regex.Pattern

/** Drives the real app, with the real timetable and network, the way a person would. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class AppFlowTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val context = ApplicationProvider.getApplicationContext<TransitApp>()
    private val dir = File(context.getExternalFilesDir(null), "screens").apply { mkdirs() }
    private val wait = 60_000L

    @Before fun launch() {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        find(By.text("לאן נוסעים?"))
    }

    @After fun reset() {
        network(true)
        device.executeShellCommand("cmd uimode night no")
    }

    private fun network(on: Boolean) {
        val word = if (on) "enable" else "disable"
        device.executeShellCommand("svc wifi $word")
        device.executeShellCommand("svc data $word")
        Thread.sleep(3_000)
    }

    private fun find(selector: BySelector): UiObject2 {
        val end = System.currentTimeMillis() + wait
        var found = device.wait(Until.findObject(selector), 5_000)
        while (found == null && System.currentTimeMillis() < end) {
            readScreenAfresh()
            found = device.wait(Until.findObject(selector), 5_000)
        }
        if (found == null) {
            val name = "failed-" + System.currentTimeMillis()
            shot(name)
            device.dumpWindowHierarchy(File(dir, "$name.xml"))
        }
        assertNotNull("not on screen: $selector", found)
        return found
    }

    /** The test tool keeps a copy of the screen, which can stay old after a list is replaced. Setting its options drops the copy. */
    private fun readScreenAfresh() {
        val tool = InstrumentationRegistry.getInstrumentation().uiAutomation
        tool.serviceInfo = tool.serviceInfo
    }

    /** Arrivals keep changing, so what was found may be redrawn before the finger lands. A person would simply tap again. */
    private fun tap(selector: BySelector) {
        repeat(4) {
            try {
                return find(selector).click()
            } catch (e: StaleObjectException) {
                readScreenAfresh()
                device.waitForIdle()
            }
        }
        find(selector).click()
    }

    private fun shot(name: String, settle: Long = 1_500) {
        Thread.sleep(settle)
        assertTrue(device.takeScreenshot(File(dir, "$name.png")))
    }

    private fun search(text: String) {
        tap(By.text("כתובת, מקום, תחנה או קו"))
        find(By.clazz("android.widget.EditText")).text = text
        // The list moves while the keyboard opens and results arrive, and a tap would miss.
        Thread.sleep(3_000)
        device.waitForIdle()
    }

    @Test fun a_locationIsOptionalAndCanBeGranted() {
        shot("01-first-start")
        tap(By.text("אישור גישה למיקום"))
        val allow = Pattern.compile(".*(permission_allow_button|permission_allow_foreground_only_button)")
        val button = find(By.res(allow))
        shot("02-permission")
        button.click()
        find(By.text("תחנות קרובות"))
        shot("03-nearby")
    }

    @Test fun b_stopLineAndDirection() {
        search("5200")
        tap(By.textContains("בנייני האומה"))
        find(By.text("הגעות"))
        // The live service is outside our control. Either it answered, or the screen says that it did not.
        find(By.text(Pattern.compile("זמן אמת נבדק.*|אין זמן אמת כרגע.*")))
        shot("04-stop-on-map", 12_000)
        tap(By.text("כל הקווים"))
        shot("21-all-lines")
        tap(By.text("הגעות"))
        tap(By.text("רענון"))
        // Which line comes first changes all day, and some have one direction only. This one has two.
        tap(By.text("כל הקווים"))
        tap(By.text("לכיוון קרית הממשלה"))
        find(By.text("התחנה שלך"))
        shot("05-line", 8_000)
        tap(By.text("לוח זמנים"))
        find(By.textStartsWith("יציאות מ-"))
        shot("22-line-timetable")
        tap(By.text("תחנות"))
        tap(By.desc("החלפת כיוון"))
        shot("06-line-back", 4_000)
    }

    @Test fun c_addressShowsStopsAround() {
        search("דיזנגוף 50")
        find(By.text("כתובות ומקומות"))
        shot("07-search-address")
        tap(By.textStartsWith("דיזנגוף 50").clazz("android.widget.TextView"))
        // From here to an address, with the real service. The location was allowed by the first test.
        find(By.text("המיקום שלי"))
        find(By.textContains("מגיע ראשון"))
        shot("23-route", 5_000)
        tap(By.textContains("מגיע ראשון"))
        find(By.textStartsWith("לצאת ב-"))
        shot("24-trip", 10_000)
        tap(By.desc("חזרה"))

        tap(By.text("יציאה עכשיו"))
        // The window moves while it opens, and a tap would miss.
        find(By.text("הגעה עד שעה"))
        shot("28-time-window", 3_000)
        tap(By.text("הגעה עד שעה"))
        // Tomorrow, because nobody can still leave for an arrival right now.
        val tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Jerusalem")).plusDays(1).dayOfWeek.value
        tap(By.text(listOf("שני", "שלישי", "רביעי", "חמישי", "שישי", "שבת", "ראשון")[tomorrow - 1]))
        shot("29-time-chosen")
        tap(By.text("אישור"))
        find(By.textStartsWith("הגעה עד:"))
        find(By.textContains("יוצא הכי מאוחר"))
        shot("25-route-arrive-by")

        // From a stop instead of the current location, and back again.
        tap(By.text("המיקום שלי"))
        find(By.clazz("android.widget.EditText")).text = "5200"
        Thread.sleep(3_000)
        tap(By.textContains("בנייני האומה"))
        find(By.textContains("יוצא הכי מאוחר"))
        shot("26-route-from-stop")
        tap(By.desc("החלפה בין מוצא ליעד"))
        find(By.textContains("יוצא הכי מאוחר"))
        repeat(4) { device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 20) }
        tap(By.text("תחנות ליד היעד"))
        find(By.text("תחנות ליד המקום"))
        shot("08-address-on-map", 12_000)
    }

    @Test fun d_mapOfTheCountry() {
        tap(By.text("מפה"))
        shot("09-map", 12_000)
        tap(By.desc("המיקום שלי"))
        shot("10-map-me", 8_000)
    }

    @Test fun e_worksWithoutInternet() {
        network(false)
        val connected = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        assumeFalse("this emulator cannot turn its network off", connected)
        search("5200")
        tap(By.textContains("בנייני האומה"))
        find(By.text("הגעות"))
        find(By.textStartsWith("אין זמן אמת כרגע"))
        tap(By.text("מסלול לכאן"))
        find(By.textStartsWith("תכנון המסלול לא זמין כרגע"))
        shot("27-offline-route")
        tap(By.desc("חזרה"))
        find(By.text("לפי לוח זמנים"))
        shot("11-offline-map", 8_000)
        device.pressBack()
        search("הרצל רחובות")
        device.pressEnter() // Closes the keyboard, which covers the message.
        find(By.textStartsWith("חיפוש כתובות לא זמין"))
        shot("12-offline-search")
    }

    @Test fun f_aboutAndRotation() {
        tap(By.desc("מידע ומקורות"))
        find(By.text("בדיקת עדכון"))
        shot("13-about")
        device.setOrientationLeft()
        find(By.text("מידע ומקורות"))
        shot("14-rotated")
        device.setOrientationNatural()
    }

    @Test fun g_everyOtherButton() {
        search("5200")
        tap(By.desc("ניקוי"))
        find(By.textStartsWith("אפשר לכתוב כתובת"))
        tap(By.desc("חזרה"))
        find(By.text("לאן נוסעים?"))

        search("5200")
        tap(By.textContains("בנייני האומה"))
        tap(By.textStartsWith("לכיוון"))
        find(By.text("לוח זמנים"))
        // A stop on the line leads back to the map. The first one may be a depot where nobody may board.
        Thread.sleep(3_000)
        find(By.scrollable(true)).children.filter { it.isClickable }[1].click()
        find(By.text("הגעות"))
        shot("18-map-from-line", 10_000)
        // Back into a line and out again: the map must still be drawn both times.
        tap(By.textStartsWith("לכיוון"))
        find(By.text("לוח זמנים"))
        shot("19-line-again", 10_000)
        tap(By.desc("חזרה"))
        find(By.text("הגעות"))
        shot("20-map-after-back", 8_000)
        // A search that starts on the map ends on the map.
        search("5200")
        tap(By.textContains("בנייני האומה"))
        find(By.text("הגעות"))
        tap(By.desc("סגירה"))
        assertTrue("the panel is still open", device.wait(Until.gone(By.text("הגעות")), wait))

        tap(By.textContains("OpenFreeMap"))
        tap(By.text("בדיקת עדכון"))
        find(By.text(Pattern.compile("לוחות הזמנים עודכנו.*|יש לך את הלוחות.*|העדכון לא זמין.*")))
        shot("15-update-check")
        tap(By.desc("חזרה"))
        tap(By.text("בית"))
        find(By.text("לאן נוסעים?"))
        tap(By.text("מפה"))
        find(By.desc("המיקום שלי"))
        tap(By.text("בית"))
        find(By.text("לאן נוסעים?"))
    }

    @Test fun h_mapRetryAfterTheConnectionReturns() {
        network(false)
        val connected = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        assumeFalse("this emulator cannot turn its network off", connected)
        // The light map is already in the phone's cache by now. The dark one is not.
        device.executeShellCommand("cmd uimode night yes")
        Thread.sleep(3_000)
        tap(By.text("מפה"))
        find(By.text("ניסיון נוסף"))
        shot("16-map-offline", 5_000)
        network(true)
        // The emulator's network needs a moment. The message goes away at once and returns if loading fails again.
        val loaded = (1..5).any {
            tap(By.text("ניסיון נוסף"))
            Thread.sleep(16_000)
            !device.hasObject(By.text("ניסיון נוסף"))
        }
        shot("17-map-after-retry")
        assertTrue("the map did not load after the connection returned", loaded)
    }
}
