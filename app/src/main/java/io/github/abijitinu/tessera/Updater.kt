// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.abijitinu.tessera

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A published version of Tessera on GitHub. */
data class Release(val version: String, val apk: String, val checksum: String?)

/** Finds, downloads and installs new versions from the project's GitHub releases. */
object Updater {
    private const val LATEST = "https://api.github.com/repos/abijitinu/tessera/releases/latest"
    private const val APK = "tessera.apk"

    /** The newest published release. */
    suspend fun latest(): Release = withContext(Dispatchers.IO) {
        val json = JSONObject(fetch(LATEST, accept = "application/vnd.github+json").decodeToString())
        val assets = json.getJSONArray("assets")
        var apk: String? = null
        var checksum: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            when (asset.getString("name")) {
                APK -> apk = asset.getString("browser_download_url")
                "$APK.sha256" -> checksum = asset.getString("browser_download_url")
            }
        }
        Release(json.getString("tag_name").removePrefix("v"), apk ?: throw IOException("The release has no APK"), checksum)
    }

    /** Whether [candidate] is a later version than [current], comparing numbers part by part. */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Downloads [release]'s APK into the cache, checking it against the published checksum. */
    suspend fun download(context: Context, release: Release, progress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "update.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        open(release.apk).let { connection ->
            val total = connection.contentLengthLong.takeIf { it > 0 }
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        if (total != null) progress(done.toFloat() / total)
                    }
                }
            }
        }
        release.checksum?.let { url ->
            val expected = fetch(url).decodeToString().trim().substringBefore(' ').lowercase()
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (expected != actual) {
                file.delete()
                throw IOException("The download doesn't match its checksum")
            }
        }
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
        if (info?.packageName != context.packageName) {
            file.delete()
            throw IOException("The download isn't Tessera")
        }
        file
    }

    /** Hands [apk] to Android's installer, which asks the person to confirm. */
    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite(APK, 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val done = PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags)
            session.commit(done.intentSender)
        }
    }

    private fun fetch(url: String, accept: String? = null): ByteArray = open(url, accept).inputStream.use { it.readBytes() }

    private fun open(url: String, accept: String? = null): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "Tessera")
        if (accept != null) connection.setRequestProperty("Accept", accept)
        if (connection.responseCode !in 200..299) throw IOException("HTTP ${connection.responseCode} from $url")
        return connection
    }
}

/** Hears back from Android's installer: shows its confirmation screen, or says what went wrong. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                } ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> {
                Log.w("Tessera", "Update failed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                Toast.makeText(context, R.string.update_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}
