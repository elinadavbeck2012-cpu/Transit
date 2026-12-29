package app.transitil.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

private const val MOOVIT = "com.tranzmate"

/**
 * Transit cannot sell rides, so paying happens in Moovit. Moovit publishes no link to its tickets, only to routes and nearby stops,
 * so this opens the app itself. Android brings it back as it was left. Without Moovit, its page in the store opens.
 */
fun paymentIntents(context: Context): List<Intent> = listOfNotNull(
    context.packageManager.getLaunchIntentForPackage(MOOVIT),
    Intent(Intent.ACTION_VIEW, "market://details?id=$MOOVIT".toUri()),
    Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$MOOVIT".toUri()),
)

/** False when nothing on the phone could open it. */
fun openPayment(context: Context): Boolean = paymentIntents(context).any {
    try {
        context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
