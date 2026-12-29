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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        // Other apps of the emulator crash now and then, and the window about it covers this one.
        device.executeShellCommand("settings put global hide_error_dialogs 1")
        device.findObject(By.text("Close app"))?.click()
        // Left open by a test that failed, it would cover the screen for all that follow.
        device.executeShellCommand("cmd statusbar collapse")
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

    /** The screen may still be opening. */
    private fun type(text: String) {
        repeat(4) {
            try {
                find(By.clazz("android.widget.EditText")).text = text
                return
            } catch (e: StaleObjectException) {
                readScreenAfresh()
                device.waitForIdle()
            }
        }
        throw AssertionError("cannot type: $text")
    }

    /** On every card of a route. The one marked as first to get there may be further down. */
    private val anyWay = By.text(Pattern.compile("עולים על קו.*|עלייה: .*|כל הדרך ברגל.*"))

    private fun tapHighest(selector: BySelector) {
        repeat(5) {
            find(selector)
            try {
                return device.findObjects(selector).minBy { it.visibleBounds.top }.click()
            } catch (e: StaleObjectException) {
                readScreenAfresh()
            }
        }
        throw AssertionError("keeps changing: $selector")
    }

    private fun keyboardOpen() = "mInputShown=true" in device.executeShellCommand("dumpsys input_method")

    private fun shot(name: String, settle: Long = 1_500) {
        Thread.sleep(settle)
        assertTrue(device.takeScreenshot(File(dir, "$name.png")))
    }

    private fun search(text: String) {
        tap(By.text("כתובת, מקום, תחנה או קו"))
        // The home screen still moves while stops arrive, and the tap may have missed.
        if (device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000) == null) tap(By.text("כתובת, מקום, תחנה או קו"))
        type(text)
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
        shot("04-stop", 3_000)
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
        search("")
        // Letter by letter, as people type. Each one must not hold up the next.
        for (n in 1..4) {
            type("הרצל".take(n))
            Thread.sleep(150)
        }
        assertTrue("no stops while typing", device.wait(Until.hasObject(By.textContains("הרצל/")), 4_000))
        Thread.sleep(3_000)
        // Addresses and stops are both in view above the keyboard, and nobody pressed its search button.
        assertTrue("the keyboard is closed", keyboardOpen())
        find(By.text("כתובות ומקומות"))
        find(By.textContains("· תחנה "))
        shot("43-search-letters")
        device.pressBack() // Closes the keyboard. Until it is gone it takes the taps at its upper edge.
        Thread.sleep(3_000)
        readScreenAfresh()
        find(By.textStartsWith("ראה עוד"))
        device.findObjects(By.textStartsWith("ראה עוד")).maxBy { it.visibleBounds.top }.click()
        shot("48-search-more", 2_000)
        // The tool may still hold the list as it was before it opened.
        val opened = (1..5).any {
            readScreenAfresh()
            Thread.sleep(1_000)
            device.findObjects(By.textContains("· תחנה ")).size > 3
        }
        assertTrue("no more stops", opened)
        // Suggestions follow the letters, without pressing search.
        type("דיזנג")
        find(By.text("דיזנגוף"))
        shot("40-search-letters")
        // A place that is not a street, from the service, also without pressing search.
        type("איכילוב")
        find(By.textContains("איכילוב").clazz("android.widget.TextView"))
        shot("49-search-place", 3_000)
        type("דיזנגוף 50")
        find(By.textStartsWith("דיזנגוף 50").clazz("android.widget.TextView"))
        Thread.sleep(3_000)
        shot("07-search-address")
        tap(By.textStartsWith("דיזנגוף 50").clazz("android.widget.TextView"))
        // From here to an address, with the real service. The location was allowed by the first test.
        find(By.text("המיקום שלי"))
        find(anyWay)
        shot("23-route", 5_000)
        tapHighest(anyWay)
        find(By.text(Pattern.compile("לצאת ב-.*|לצאת עכשיו|שעת היציאה עברה.*")))
        shot("24-trip", 10_000)
        tap(By.desc("חזרה"))

        // The window moves while it opens, and a tap would miss.
        tap(By.text("הגעה עד שעה"))
        find(By.text("מתי?"))
        shot("28-time-window", 3_000)
        // Tomorrow, because nobody can still leave for an arrival right now.
        val tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Jerusalem")).plusDays(1).dayOfWeek.value
        tap(By.text(listOf("שני", "שלישי", "רביעי", "חמישי", "שישי", "שבת", "ראשון")[tomorrow - 1]))
        shot("29-time-chosen")
        tap(By.text("אישור"))
        find(By.textStartsWith("הגעה עד:"))
        find(By.textContains("יוצא הכי מאוחר"))
        shot("25-route-arrive-by")
        tap(By.text("קו אחרון"))
        find(By.textContains("האחרון ליום הזה"))
        shot("42-last-of-the-day")

        // From a stop instead of the current location, and back again.
        tap(By.text("המיקום שלי"))
        type("5200")
        Thread.sleep(3_000)
        tap(By.textContains("בנייני האומה"))
        find(By.textContains("האחרון ליום הזה"))
        shot("26-route-from-stop")
        tap(By.desc("החלפה בין מוצא ליעד"))
        find(By.textContains("האחרון ליום הזה"))
        repeat(4) { device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 20) }
        // A tap on a list that still rolls only stops it.
        Thread.sleep(2_000)
        tap(By.text("תחנות ליד היעד"))
        find(By.text("תחנות ליד המקום"))
        shot("08-stops-near-address", 3_000)
        tap(By.textContains("· תחנה "))
        find(By.text("הגעות"))
        tap(By.desc("חזרה"))
        find(By.text("תחנות ליד המקום"))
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
        shot("11-offline-stop", 2_000)
        launch()
        search("הרצל רחובות")
        device.pressEnter() // Closes the keyboard, which covers the message.
        find(By.textStartsWith("חיפוש מקומות ומספרי בית לא זמין"))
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
        // A stop on the line opens its arrivals. The first one may be a depot where nobody may board.
        Thread.sleep(3_000)
        find(By.scrollable(true)).children.filter { it.isClickable }[1].click()
        find(By.text("הגעות"))
        shot("18-stop-from-line", 3_000)
        // Back into a line and out again: its map must still be drawn both times.
        tap(By.textStartsWith("לכיוון"))
        find(By.text("לוח זמנים"))
        shot("19-line-again", 10_000)
        tap(By.textContains("OpenFreeMap"))
        tap(By.text("בדיקת עדכון"))
        find(By.text(Pattern.compile("לוחות הזמנים עודכנו.*|יש לך את הלוחות.*|העדכון לא זמין.*")))
        shot("15-update-check")
        tap(By.desc("חזרה"))
        find(By.text("לוח זמנים"))
        shot("20-line-after-back", 8_000)
        tap(By.desc("חזרה"))
        find(By.text("הגעות"))
        launch()
        assertNull("the map is still in the bar", device.findObject(By.text("מפה")))
        tap(By.text("מועדפים"))
        find(By.text("הוספת מקום"))
        tap(By.text("בית"))
        find(By.text("לאן נוסעים?"))
    }

    @Test fun h_trainsAreOnTheirOwn() {
        // From the right: home, favourites, payment, trains.
        val bar = listOf("בית", "מועדפים", "תשלום", "רכבות").map { name -> find(By.text(name)); device.findObjects(By.text(name)).maxBy { it.visibleBounds.top }.visibleCenter.x }
        assertEquals(bar.sortedDescending(), bar)
        tap(By.text("רכבות"))
        find(By.text("חיפוש רכבות"))
        assertTrue("the bar is still there", device.wait(Until.gone(By.text("מועדפים")), wait))
        // The nearest station is chosen by itself, once the location was allowed.
        find(By.textStartsWith("הרכבות הקרובות מ"))
        shot("44-trains", 6_000)
        tapHighest(By.text("בחירת תחנה"))
        find(By.text("תחנת יעד"))
        type("ירושלים")
        shot("45-station")
        tap(By.textStartsWith("ירושלים/יצחק נבון"))
        tap(By.text("חיפוש רכבות"))
        find(By.textContains("מגיע ראשון"))
        shot("46-train-routes", 4_000)
        tap(By.text("קו אחרון"))
        find(By.textContains("האחרון ליום הזה"))
        shot("47-last-train")
        tap(By.text("יציאה"))
        find(By.text("לאן נוסעים?"))
        search("יצחק נבון")
        assertNull("a station in the search for buses", device.findObject(By.textStartsWith("ירושלים/יצחק נבון")))
    }

    @Test fun i_starsAndTheFavoritesTab() {
        search("5200")
        tap(By.textContains("בנייני האומה"))
        find(By.text("הגעות"))
        // Stars of the stops around are not on screen, because the panel shows one stop.
        tap(By.desc(Pattern.compile("הוספה למועדפים: .*בנייני האומה")))
        find(By.desc(Pattern.compile("הסרה מהמועדפים: .*בנייני האומה")))
        tap(By.text("כל הקווים"))
        tap(By.text("לכיוון קרית הממשלה"))
        find(By.text("לוח זמנים"))
        tap(By.descStartsWith("הוספה למועדפים: קו"))
        find(By.descStartsWith("הסרה מהמועדפים: קו"))
        tap(By.desc("חזרה"))
        launch()
        tap(By.text("מועדפים"))
        find(By.textContains("בנייני האומה"))
        shot("30-favorites", 6_000)
        tap(By.desc(Pattern.compile("הסרה מהמועדפים: .*בנייני האומה")))
        tap(By.text("ביטול ההסרה"))
        find(By.textContains("בנייני האומה"))
        tap(By.textContains("בנייני האומה"))
        find(By.text("הגעות"))
    }

    @Test fun j_savedPlaceAndRecentDestinations() {
        tap(By.text("הוספת בית"))
        find(By.text("מקום שמור"))
        shot("31-new-place")
        tap(By.text("בחירת כתובת"))
        // The screen before it has a text field too.
        find(By.text("כתובת, מקום, תחנה או קו"))
        type("דיזנגוף 50")
        Thread.sleep(4_000)
        tap(By.textStartsWith("דיזנגוף 50").clazz("android.widget.TextView"))
        find(By.text("מקום שמור"))
        tap(By.text("שמירה"))
        find(By.text("לאן נוסעים?"))
        shot("32-home-with-place", 4_000)
        // The word is also the name of the tab, which comes after it on the screen.
        tapHighest(By.text("בית"))
        find(By.text("המיקום שלי"))
        find(anyWay)
        shot("33-route-home")
        tap(By.desc("חזרה"))

        // A route to an address that is not saved is remembered, until it is erased.
        search("הרצל 10 רחובות")
        tap(By.textStartsWith("הרצל 10").clazz("android.widget.TextView"))
        find(By.text("המיקום שלי"))
        tap(By.desc("חזרה"))
        tap(By.desc("חזרה"))
        tap(By.text("כתובת, מקום, תחנה או קו"))
        find(By.text("יעדים אחרונים"))
        device.pressBack() // Closes the keyboard.
        shot("34-recent")
        tap(By.text("מחיקת היעדים האחרונים"))
        assertTrue("still remembered", device.wait(Until.gone(By.text("יעדים אחרונים")), wait))
        tap(By.desc("חזרה"))

        tap(By.text("מועדפים"))
        tap(By.desc("עריכת בית"))
        tap(By.text("מחיקת המקום"))
        find(By.text("ביטול ההסרה"))
        assertTrue("still saved", device.wait(Until.gone(By.desc("עריכת בית")), wait))
    }

    /** A real bus or train, a real wait, and a screen that is off. */
    @Test fun k_alertWhileTheScreenIsOff() {
        tap(By.desc("מידע ומקורות"))
        tap(By.text("3 דק׳"))
        shot("35-alert-settings")
        tap(By.text("ניסיון"))
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val allow = find(By.res(Pattern.compile(".*permission_allow_button")))
            shot("36-notification-permission")
            allow.click()
        }
        device.openNotification()
        Thread.sleep(2_000)
        // The test tool does not always see the open shade, so the system is asked, and the picture shows the rest.
        assertTrue("no example", "כך נראית התראה" in device.executeShellCommand("dumpsys notification --noredact"))
        shot("37-alert-example")
        device.pressBack()
        // The notice may still hang over the top of the screen, where the next tap goes.
        Thread.sleep(10_000)
        tap(By.desc("חזרה"))

        search("5200")
        tap(By.textContains("בנייני האומה"))
        find(By.textStartsWith("לכיוון"))
        // The first one that is far enough away for the alert to come after the screen is off.
        val minutes = Pattern.compile("(\\d+) דק׳")
        fun candidate(): Pair<Int, UiObject2>? {
            val bells = device.findObjects(By.descStartsWith("התראה לפני"))
            return device.findObjects(By.text(minutes)).mapNotNull { pill ->
                val m = minutes.matcher(pill.text).apply { matches() }.group(1)!!.toInt()
                bells.firstOrNull { it.visibleBounds.contains(it.visibleBounds.centerX(), pill.visibleBounds.centerY()) }?.let { m to it }
            }.filter { it.first >= 5 }.minByOrNull { it.first }
        }
        var chosen: Pair<Int, UiObject2>? = null
        for (attempt in 1..12) {
            readScreenAfresh()
            try {
                chosen = candidate()
                if (chosen != null) {
                    chosen.second.click()
                    break
                }
            } catch (e: StaleObjectException) {
                chosen = null
            }
            device.swipe(device.displayWidth / 2, device.displayHeight * 8 / 10, device.displayWidth / 2, device.displayHeight * 65 / 100, 30)
            Thread.sleep(1_500)
        }
        if (chosen == null) shot("38-nothing-to-wait-for")
        // In the middle of the night there may be none within the hour.
        org.junit.Assume.assumeTrue("no arrival to wait for", chosen != null)
        find(By.descStartsWith("ביטול ההתראה לפני"))
        shot("38-bell-on")
        fun notices() = device.executeShellCommand("dumpsys notification --noredact")
        fun arrived() = notices().contains(Regex("מגיע (בעוד|עכשיו)"))
        device.executeShellCommand("cmd notification cancel_all") // Not known to every version. The example has other words anyway.
        assertTrue("came too early", !arrived())
        device.sleep()
        device.executeShellCommand("dumpsys battery unplug")
        device.executeShellCommand("dumpsys deviceidle force-idle deep")
        val end = System.currentTimeMillis() + (chosen!!.first + 12) * 60_000L
        while (!arrived() && System.currentTimeMillis() < end) Thread.sleep(5_000)
        val came = arrived()
        val idle = device.executeShellCommand("dumpsys deviceidle get deep").trim()
        val screenOn = device.isScreenOn
        File(dir, "alert.txt").writeText("chosen ${chosen.first} min, came $came, screen on $screenOn, doze $idle\n" + notices().lines().filter { "android.t" in it && "app.transitil" !in it }.joinToString("\n"))
        device.executeShellCommand("dumpsys deviceidle unforce")
        device.executeShellCommand("dumpsys battery reset")
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        assertTrue("no alert", came)
        device.openNotification()
        shot("39-alert", 3_000)
        device.pressBack()
        launch()
        // Either the vehicle has already come, or the alerts can still be turned off here.
        device.findObject(By.text("ביטול ההתראות"))?.click()
        assertTrue("still on", device.wait(Until.gone(By.text("ההתראות פעילות")), wait))
    }

    @Test fun l_alertsForATripFromHome() {
        search("דיזנגוף 50")
        tap(By.textStartsWith("דיזנגוף 50").clazz("android.widget.TextView"))
        tapHighest(anyWay)
        find(By.text(Pattern.compile("הגעה (בערך )?ב-.*")))
        // The fastest way may be to walk, and then there is nothing to alert about.
        assumeFalse("a walk", device.wait(Until.findObject(By.text("הפעלת התראות למסלול")), 10_000) == null)
        tap(By.text("הפעלת התראות למסלול"))
        find(By.text("ביטול ההתראות"))
        shot("40-trip-alerts")
        launch()
        find(By.text("ההתראות פעילות"))
        shot("41-home-with-alert")
        tap(By.text("ביטול ההתראות"))
        assertTrue("still on", device.wait(Until.gone(By.text("ההתראות פעילות")), wait))
    }
}
