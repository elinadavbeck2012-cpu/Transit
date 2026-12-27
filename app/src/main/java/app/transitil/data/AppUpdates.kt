package app.transitil.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import app.transitil.TransitApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

data class AppRelease(val code: Int, val name: String, val file: String, val size: Long, val sha256: String)

sealed interface AppUpdateState {
    data object None : AppUpdateState
    data class Available(val release: AppRelease) : AppUpdateState
    data class Downloading(val release: AppRelease, val percent: Int) : AppUpdateState
    /** Android is asking the user. If they left its window there is no answer, so the app must let them try again. */
    data class Installing(val release: AppRelease) : AppUpdateState
    data class Failed(val release: AppRelease) : AppUpdateState
}

enum class AppCheck { NEWER, UP_TO_DATE, UNAVAILABLE }

/**
 * Finds new versions of the app, downloads them and hands them to Android's installer.
 * Android itself refuses a file that is not signed with the key of the installed app.
 */
class AppUpdates(
    private val context: Context, private val http: OkHttpClient, private val base: HttpUrl, private val installedCode: Int,
    private val install: (File) -> Unit = { startInstall(context, it) },
) {
    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.None)
    val state: StateFlow<AppUpdateState> = _state
    private val busy = Mutex()
    private val file = File(context.cacheDir, "update.apk")

    suspend fun check(): AppCheck = withContext(Dispatchers.IO) {
        try {
            val release = get("app.json") { parse(it.body.string()) }
            if (release.code <= installedCode) {
                file.delete()
                _state.value = AppUpdateState.None
                return@withContext AppCheck.UP_TO_DATE
            }
            // A check must not interrupt a download or an installation.
            val now = _state.value
            if (now is AppUpdateState.None || now is AppUpdateState.Available) _state.compareAndSet(now, AppUpdateState.Available(release))
            AppCheck.NEWER
        } catch (e: IOException) {
            AppCheck.UNAVAILABLE
        } catch (e: JSONException) {
            AppCheck.UNAVAILABLE
        }
    }

    suspend fun downloadAndInstall() {
        val release = when (val s = _state.value) {
            is AppUpdateState.Available -> s.release
            is AppUpdateState.Installing -> s.release
            is AppUpdateState.Failed -> s.release
            else -> return
        }
        if (!busy.tryLock()) return
        try {
            withContext(Dispatchers.IO) {
                if (!file.exists() || sha256(file) != release.sha256) download(release)
                _state.value = AppUpdateState.Installing(release)
                install(file)
            }
        } catch (e: IOException) {
            _state.value = AppUpdateState.Failed(release)
        } catch (e: SecurityException) {
            _state.value = AppUpdateState.Failed(release)
        } finally {
            busy.unlock()
        }
    }

    /** The user said no, or Android could not install. After a success Android restarts the app, so nobody is left to tell. */
    fun installEnded(cancelled: Boolean) {
        val s = _state.value as? AppUpdateState.Installing ?: return
        _state.value = if (cancelled) AppUpdateState.Available(s.release) else AppUpdateState.Failed(s.release)
    }

    private fun download(release: AppRelease) {
        _state.value = AppUpdateState.Downloading(release, 0)
        try {
            get(release.file) { response ->
                val source = response.body.byteStream()
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        _state.value = AppUpdateState.Downloading(release, (done * 100 / release.size).toInt().coerceAtMost(100))
                    }
                }
            }
            if (sha256(file) != release.sha256) throw IOException("damaged download")
        } catch (e: IOException) {
            file.delete()
            throw e
        }
    }

    private fun <T> get(name: String, read: (Response) -> T): T =
        http.newCall(Request.Builder().url(base.newBuilder().addPathSegment(name).build()).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            read(it)
        }

    private fun parse(text: String) = JSONObject(text).let {
        AppRelease(it.getInt("version_code"), it.getString("version_name"), it.getString("file"), it.getLong("size").coerceAtLeast(1), it.getString("sha256"))
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

private fun startInstall(context: Context, file: File) {
    val installer = context.packageManager.packageInstaller
    installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(context.packageName)
    params.setSize(file.length())
    installer.openSession(installer.createSession(params)).use { session ->
        session.openWrite("app", 0, file.length()).use { out ->
            file.inputStream().use { it.copyTo(out) }
            session.fsync(out)
        }
        // Android fills in the answer, so the intent has to be open to change. It is addressed to our own receiver only.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        session.commit(PendingIntent.getBroadcast(context, 0, Intent(context, InstallReceiver::class.java), flags).intentSender)
    }
}

/** Hears from Android's installer: first that it needs the user's consent, later how it ended. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = (context.applicationContext as TransitApp).services.updates
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return updates.installEnded(false)
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.installEnded(true)
            else -> updates.installEnded(false)
        }
    }
}
