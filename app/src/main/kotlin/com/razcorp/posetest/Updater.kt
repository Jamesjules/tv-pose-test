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
import java.security.MessageDigest

/** Update checks against the latest GitHub Release: modules (any signature) and, if signed, the app itself. */
object Updater {
    const val REPO = "Jamesjules/tv-pose-test"
    @Volatile var lastResult: String? = null

    class Info(val code: Int, val name: String, val notes: String, val url: String, val size: Long)
    class Manifest(val api: Int, val modVersion: Int, val modUrl: String, val modSha: String, val apk: Info?, val apkSigned: Boolean, val tag: String)

    @Suppress("DEPRECATION")
    fun installedCode(ctx: Context): Int = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode } catch (e: Exception) { 0 }
    fun installedName(ctx: Context): String = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "PosePlay")
        c.connectTimeout = 10000; c.readTimeout = 20000
        return c
    }

    private fun getText(url: String): String {
        val c = open(url)
        if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
        return c.inputStream.bufferedReader().readText()
    }

    /** Blocking. Reads the latest release and its modules.json. Null if the release has no manifest. */
    fun fetchManifest(): Manifest? {
        val rel = JSONObject(getText("https://api.github.com/repos/$REPO/releases/latest"))
        val assets = rel.getJSONArray("assets")
        val urls = HashMap<String, String>()
        val sizes = HashMap<String, Long>()
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            urls[a.getString("name")] = a.getString("browser_download_url")
            sizes[a.getString("name")] = a.optLong("size")
        }
        val mUrl = urls["modules.json"] ?: return null
        val m = JSONObject(getText(mUrl))
        val mod = m.optJSONObject("module")
        val apk = m.optJSONObject("apk")
        val modFile = mod?.optString("file") ?: ""
        val apkFile = apk?.optString("file") ?: ""
        val apkInfo = if (apk != null && urls.containsKey(apkFile))
            Info(apk.optInt("build"), apk.optString("name"), rel.optString("body"), urls[apkFile] ?: "", sizes[apkFile] ?: 0L) else null
        return Manifest(m.optInt("api", 1), mod?.optInt("version", 0) ?: 0, urls[modFile] ?: "", mod?.optString("sha256") ?: "",
            apkInfo, apk?.optBoolean("signed", false) ?: false, rel.optString("tag_name"))
    }

    /** Blocking download with progress (0..100). */
    fun downloadFile(url: String, dest: File, onProgress: (Int) -> Unit) {
        dest.parentFile?.mkdirs()
        val c = open(url)
        if (c.responseCode != 200) throw IOException("Download failed (${c.responseCode})")
        val total = c.contentLengthLong
        c.inputStream.use { ins ->
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var read = 0L; var last = -1
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n); read += n
                    if (total > 0) { val p = (read * 100 / total).toInt(); if (p != last) { last = p; onProgress(p) } }
                }
            }
        }
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins -> val buf = ByteArray(64 * 1024); while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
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
