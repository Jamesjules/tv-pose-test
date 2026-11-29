package com.razcorp.posetest

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Checks GitHub Releases for a newer build, downloads it and hands it to Android's installer. */
object Updater {
    const val REPO = "Jamesjules/tv-pose-test"
    @Volatile var lastResult: String? = null

    class Info(val code: Int, val name: String, val notes: String, val url: String, val size: Long)

    @Suppress("DEPRECATION")
    fun installedCode(ctx: Context): Int = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode } catch (e: Exception) { 0 }
    fun installedName(ctx: Context): String = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }

    /** Blocking - call from a background thread. Returns the latest release that carries a pose-play-<build>.apk file. */
    fun fetchLatest(): Info? {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "PosePlay")
        c.connectTimeout = 8000; c.readTimeout = 8000
        if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
        val j = JSONObject(c.inputStream.bufferedReader().readText())
        val assets = j.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val m = Regex("pose-play-(\\d+)\\.apk").matchEntire(a.getString("name")) ?: continue
            return Info(m.groupValues[1].toInt(), j.optString("tag_name").removePrefix("v"), j.optString("body"), a.getString("browser_download_url"), a.optLong("size"))
        }
        return null
    }

    /** Blocking download with progress (0..100). */
    fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { try { it.delete() } catch (_: Exception) {} }
        val f = File(dir, "update-${info.code}.apk")
        val c = URL(info.url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true; c.setRequestProperty("User-Agent", "PosePlay")
        c.connectTimeout = 15000; c.readTimeout = 20000
        val total = if (c.contentLengthLong > 0) c.contentLengthLong else info.size
        c.inputStream.use { ins ->
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var read = 0L; var last = -1
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n); read += n
                    if (total > 0) { val p = (read * 100 / total).toInt(); if (p != last) { last = p; onProgress(p) } }
                }
            }
        }
        return f
    }

    fun canInstall(ctx: Context): Boolean = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    fun openInstallSettings(ctx: Context) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    /** Hands the APK to the system installer; Android then asks the person to confirm. */
    fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        pi.openSession(id).use { session ->
            session.openWrite("pose-play", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(ctx, InstallReceiver::class.java).setAction("com.razcorp.posetest.INSTALL_RESULT")
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }
}
