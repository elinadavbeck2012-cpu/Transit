package app.transitil.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.transitil.TransitApp
import java.util.concurrent.TimeUnit

/** Fetches a new timetable once a day, on Wi-Fi and not on a low battery. */
class TimetableUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val result = (applicationContext as TransitApp).services.timetable.update()
        return if (result == UpdateResult.UNAVAILABLE && runAttemptCount < 3) Result.retry() else Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "timetable-update",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<TimetableUpdateWorker>(1, TimeUnit.DAYS).setConstraints(constraints).build(),
            )
        }
    }
}
