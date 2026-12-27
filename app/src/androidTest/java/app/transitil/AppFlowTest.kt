package app.transitil

import android.content.Intent
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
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
        val found = device.wait(Until.findObject(selector), wait)
        if (found == null) shot("failed-" + System.currentTimeMillis())
        assertNotNull("not on screen: $selector", found)
        return found
    }

    private fun shot(name: String, settle: Long = 1_500) {
        Thread.sleep(settle)
        assertTrue(device.takeScreenshot(File(dir, "$name.png")))
    }

    private fun search(text: String) {
        find(By.text("כתובת, מקום, תחנה או קו")).click()
        find(By.clazz("android.widget.EditText")).text = text
        // The list moves while the keyboard opens and results arrive, and a tap would miss.
        Thread.sleep(3_000)
        device.waitForIdle()
    }

    @Test fun a_locationIsOptionalAndCanBeGranted() {
        shot("01-first-start")
        find(By.text("אישור גישה למיקום")).click()
        val allow = Pattern.compile(".*(permission_allow_button|permission_allow_foreground_only_button)")
        val button = find(By.res(allow))
        shot("02-permission")
        button.click()
        find(By.text("תחנות קרובות"))
        shot("03-nearby")
    }

    @Test fun b_stopLineAndDirection() {
        search("5200")
        find(By.textContains("בנייני האומה")).click()
        find(By.text("הגעות"))
        // The live service is outside our control. Either it answered, or the screen says that it did not.
        find(By.text(Pattern.compile("זמן אמת נבדק.*|אין זמן אמת כרגע.*")))
        shot("04-stop-on-map", 12_000)
        find(By.text("כל הקווים")).click()
        shot("21-all-lines")
        find(By.text("הגעות")).click()
        find(By.text("רענון")).click()
        // Which line comes first changes all day, and some have one direction only. This one has two.
        find(By.text("כל הקווים")).click()
        find(By.text("לכיוון קרית הממשלה")).click()
        find(By.text("התחנה שלך"))
        shot("05-line", 8_000)
        find(By.text("לוח זמנים")).click()
        find(By.textStartsWith("יציאות מ-"))
        shot("22-line-timetable")
        find(By.text("תחנות")).click()
        find(By.desc("החלפת כיוון")).click()
        shot("06-line-back", 4_000)
    }

    @Test fun c_addressShowsStopsAround() {
        search("דיזנגוף 50")
        find(By.text("כתובות ומקומות"))
        shot("07-search-address")
        find(By.textStartsWith("דיזנגוף 50").clazz("android.widget.TextView")).click()
        find(By.text("תחנות ליד המקום"))
        shot("08-address-on-map", 12_000)
    }

    @Test fun d_mapOfTheCountry() {
        find(By.text("מפה")).click()
        shot("09-map", 12_000)
        find(By.desc("המיקום שלי")).click()
        shot("10-map-me", 8_000)
    }

    @Test fun e_worksWithoutInternet() {
        network(false)
        val connected = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        assumeFalse("this emulator cannot turn its network off", connected)
        search("5200")
        find(By.textContains("בנייני האומה")).click()
        find(By.text("הגעות"))
        find(By.textStartsWith("אין זמן אמת כרגע"))
        find(By.text("לפי לוח זמנים"))
        shot("11-offline-map", 8_000)
        device.pressBack()
        search("הרצל רחובות")
        device.pressEnter() // Closes the keyboard, which covers the message.
        find(By.textStartsWith("חיפוש כתובות לא זמין"))
        shot("12-offline-search")
    }

    @Test fun f_aboutAndRotation() {
        find(By.desc("מידע ומקורות")).click()
        find(By.text("בדיקת עדכון"))
        shot("13-about")
        device.setOrientationLeft()
        find(By.text("מידע ומקורות"))
        shot("14-rotated")
        device.setOrientationNatural()
    }

    @Test fun g_everyOtherButton() {
        search("5200")
        find(By.desc("ניקוי")).click()
        find(By.textStartsWith("אפשר לכתוב כתובת"))
        find(By.desc("חזרה")).click()
        find(By.text("לאן נוסעים?"))

        search("5200")
        find(By.textContains("בנייני האומה")).click()
        find(By.textStartsWith("לכיוון")).click()
        find(By.text("לוח זמנים"))
        // A stop on the line leads back to the map. The first one may be a depot where nobody may board.
        Thread.sleep(3_000)
        find(By.scrollable(true)).children.filter { it.isClickable }[1].click()
        find(By.text("הגעות"))
        shot("18-map-from-line", 10_000)
        // Back into a line and out again: the map must still be drawn both times.
        find(By.textStartsWith("לכיוון")).click()
        find(By.text("לוח זמנים"))
        shot("19-line-again", 10_000)
        find(By.desc("חזרה")).click()
        find(By.text("הגעות"))
        shot("20-map-after-back", 8_000)
        // A search that starts on the map ends on the map.
        search("5200")
        find(By.textContains("בנייני האומה")).click()
        find(By.text("הגעות"))
        find(By.desc("סגירה")).click()
        assertTrue("the panel is still open", device.wait(Until.gone(By.text("הגעות")), wait))

        find(By.textContains("OpenFreeMap")).click()
        find(By.text("בדיקת עדכון")).click()
        find(By.text(Pattern.compile("לוחות הזמנים עודכנו.*|יש לך את הלוחות.*|העדכון לא זמין.*")))
        shot("15-update-check")
        find(By.desc("חזרה")).click()
        find(By.text("בית")).click()
        find(By.text("לאן נוסעים?"))
        find(By.text("מפה")).click()
        find(By.desc("המיקום שלי"))
        find(By.text("בית")).click()
        find(By.text("לאן נוסעים?"))
    }

    @Test fun h_mapRetryAfterTheConnectionReturns() {
        network(false)
        val connected = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
        assumeFalse("this emulator cannot turn its network off", connected)
        // The light map is already in the phone's cache by now. The dark one is not.
        device.executeShellCommand("cmd uimode night yes")
        Thread.sleep(3_000)
        find(By.text("מפה")).click()
        find(By.text("ניסיון נוסף"))
        shot("16-map-offline", 5_000)
        network(true)
        // The emulator's network needs a moment. The message goes away at once and returns if loading fails again.
        val loaded = (1..5).any {
            find(By.text("ניסיון נוסף")).click()
            Thread.sleep(16_000)
            !device.hasObject(By.text("ניסיון נוסף"))
        }
        shot("17-map-after-retry")
        assertTrue("the map did not load after the connection returned", loaded)
    }
}
