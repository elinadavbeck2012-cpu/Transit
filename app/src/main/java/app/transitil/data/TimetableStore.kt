package app.transitil.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

sealed interface TimetableState {
    data object Loading : TimetableState
    data class Ready(val db: TimetableDb) : TimetableState
    /** No usable timetable on this phone. The app says so and shows no times. */
    data object Missing : TimetableState
}

enum class UpdateResult { UPDATED, UP_TO_DATE, UNAVAILABLE, NEEDS_NEW_APP }

/** Owns the timetable file: installs the copy shipped in the APK and replaces it with nightly builds. */
class TimetableStore(
    private val context: Context,
    private val http: OkHttpClient,
    private val base: HttpUrl,
) {
    private val dir = File(context.noBackupFilesDir, "timetable")
    private val lock = Mutex()
    private val _state = MutableStateFlow<TimetableState>(TimetableState.Loading)
    val state: StateFlow<TimetableState> = _state

    suspend fun start() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (_state.value is TimetableState.Ready) return@withLock
            dir.mkdirs()
            val installed = newestInstalled()
            val shipped = shippedManifest()
            val db = if (shipped != null && (installed == null || shipped.builtAt > installed.info.builtAt)) {
                val fresh = try {
                    context.assets.open(shipped.file).use { install(it, shipped) }
                } catch (e: Exception) {
                    null
                }
                if (fresh != null) installed?.close()
                fresh ?: installed
            } else {
                installed
            }
            _state.value = db?.let { TimetableState.Ready(it) } ?: TimetableState.Missing
            db?.let { deleteOthers(it) }
        }
    }

    suspend fun update(): UpdateResult = withContext(Dispatchers.IO) {
        start()
        lock.withLock {
            try {
                val manifest = get("manifest.json") { Manifest.parse(it.readBytes().decodeToString()) }
                if (manifest.schema != TimetableDb.SCHEMA) return@withLock UpdateResult.NEEDS_NEW_APP
                val current = (_state.value as? TimetableState.Ready)?.db
                if (current != null && manifest.builtAt <= current.info.builtAt) return@withLock UpdateResult.UP_TO_DATE
                val fresh = get(manifest.file) { install(it, manifest) }
                // The previous file stays open for screens that still read it. It is removed on the next start.
                _state.value = TimetableState.Ready(fresh)
                UpdateResult.UPDATED
            } catch (e: IOException) {
                UpdateResult.UNAVAILABLE
            } catch (e: org.json.JSONException) {
                UpdateResult.UNAVAILABLE
            }
        }
    }

    private fun <T> get(file: String, read: (InputStream) -> T): T {
        val request = Request.Builder().url(base.newBuilder().addPathSegment(file).build()).build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            read(response.body.byteStream())
        }
    }

    /** Unpacks to a temporary file and only then puts it in place, so a cut download never replaces good data. */
    private fun install(source: InputStream, manifest: Manifest): TimetableDb {
        val packed = File(dir, "incoming.z")
        val unpacked = File(dir, "incoming.db")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            packed.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (sha != manifest.sha256) throw IOException("damaged download")
            GZIPInputStream(packed.inputStream().buffered()).use { input ->
                unpacked.outputStream().use { input.copyTo(it) }
            }
            val target = File(dir, "transit-${sha.take(16)}.db")
            if (!unpacked.renameTo(target)) throw IOException("cannot store timetable")
            return try {
                TimetableDb.open(target)
            } catch (e: Exception) {
                target.delete()
                throw IOException("unreadable timetable", e)
            }
        } finally {
            packed.delete()
            unpacked.delete()
        }
    }

    private fun newestInstalled(): TimetableDb? {
        val open = dir.listFiles { f -> f.name.startsWith("transit-") && f.name.endsWith(".db") }.orEmpty()
            .mapNotNull { file ->
                try {
                    TimetableDb.open(file)
                } catch (e: Exception) {
                    file.delete()
                    null
                }
            }
        val best = open.maxByOrNull { it.info.builtAt }
        open.filter { it !== best }.forEach { it.close() }
        return best
    }

    private fun deleteOthers(current: TimetableDb) {
        dir.listFiles().orEmpty().filter { it.path != current.path && !it.path.startsWith(current.path) }.forEach { it.delete() }
    }

    private fun shippedManifest(): Manifest? = try {
        Manifest.parse(context.assets.open("manifest.json").use { it.readBytes().decodeToString() })
            .takeIf { it.schema == TimetableDb.SCHEMA }
    } catch (e: IOException) {
        null
    }

    private data class Manifest(val schema: Int, val builtAt: String, val file: String, val sha256: String) {
        companion object {
            fun parse(text: String) = JSONObject(text).let {
                Manifest(it.getInt("schema"), it.getString("built_at"), it.getString("file"), it.getString("sha256"))
            }
        }
    }
}
