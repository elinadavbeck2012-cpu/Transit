package app.transitil

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ApplicationProvider
import app.transitil.ui.openPayment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PaymentTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun `payment opens Moovit when it is installed`() {
        val main = ComponentName("com.tranzmate", "com.tranzmate.Main")
        shadowOf(app.packageManager).addActivityIfNotPresent(main)
        shadowOf(app.packageManager).addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        assertTrue(openPayment(app))
        assertEquals(main, shadowOf(app).nextStartedActivity.component)
    }

    @Test fun `payment opens the store when Moovit is missing`() {
        assertTrue(openPayment(app))
        assertEquals("market://details?id=com.tranzmate", shadowOf(app).nextStartedActivity.dataString)
    }
}
