package com.avenor.nova

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from the GitHub "latest" release. Each build publishes Nova.apk and
 * version.txt (the build number). If GitHub can't be reached without signing in
 * (a private repo), Nova falls back to opening the download link in the browser.
 */
object Updater {
    private const val BASE = "https://github.com/cocofw798-ai/nova/releases/download/latest/"
    const val APK_URL = BASE + "Nova.apk"

    /** Newest build number found online, or null if unknown. */
    val latest = mutableStateOf<Int?>(null)
    /** false = GitHub couldn't be checked (e.g. private repo). */
    val reachable = mutableStateOf<Boolean?>(null)
    val status = mutableStateOf("")
    val busy = mutableStateOf(false)

    val current: Int get() = BuildConfig.VERSION_CODE
    val hasUpdate: Boolean get() = (latest.value ?: 0) > current

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = true
        }

    suspend fun check() {
        withContext(Dispatchers.IO) {
            runCatching {
                val c = open(BASE + "version.txt")
                if (c.responseCode != 200) { reachable.value = false; return@runCatching }
                latest.value = c.inputStream.bufferedReader().readText().trim().toIntOrNull()
                reachable.value = true
            }.onFailure { reachable.value = false }
        }
    }

    /** Opens the download in the browser (works for private repos when signed in to GitHub). */
    fun openDownload(ctx: Context) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Downloads the new APK and asks Android to install it over this one. */
    suspend fun install(ctx: Context) {
        if (busy.value) return
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            status.value = "Allow Nova to install updates, then tap Install again."
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        busy.value = true
        try {
            withContext(Dispatchers.IO) {
                val c = open(APK_URL)
                if (c.responseCode != 200) throw Exception("download failed (${c.responseCode})")
                val total = c.contentLengthLong
                val installer = ctx.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("Nova.apk", 0, if (total > 0) total else -1).use { out ->
                        c.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                if (pct != lastPct && pct % 5 == 0) { lastPct = pct; status.value = "Downloading… $pct%" }
                            }
                            session.fsync(out)
                        }
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pi = PendingIntent.getBroadcast(ctx, 7, Intent(ctx, UpdateReceiver::class.java), flags)
                    status.value = "Installing…"
                    session.commit(pi.intentSender)
                }
            }
        } catch (e: Exception) {
            status.value = "Update failed: ${e.message}. Use the download link instead."
        } finally {
            busy.value = false
        }
    }
}

/** Gets the installer's answer; shows Android's "Update Nova?" screen when needed. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.status.value = "Updated!"
            else -> Updater.status.value =
                "Update didn't install: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown reason")
        }
    }
}
