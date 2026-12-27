package app.transitil

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.transitil.data.TimetableDb
import java.io.File
import java.util.zip.GZIPOutputStream

val context: Context get() = ApplicationProvider.getApplicationContext()

fun miniBytes(): ByteArray = Fixtures::class.java.getResource("/mini.db")!!.readBytes()

fun miniDb(): TimetableDb {
    val file = File.createTempFile("mini", ".db", context.cacheDir)
    file.writeBytes(miniBytes())
    return TimetableDb.open(file)
}

fun gzip(bytes: ByteArray): ByteArray =
    java.io.ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

fun sha256(bytes: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Keeps the real app from starting background work inside tests. */
class TestApp : TransitApp() {
    override fun onCreate() = Unit
}

private object Fixtures
