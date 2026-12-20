package com.razcorp.posetest

import android.content.Context
import com.razcorp.posetest.games.Catalog
import dalvik.system.DexClassLoader
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/** What a games module must provide. The app (core) only knows this interface. */
interface GamePack {
    val version: Int
    fun create(): List<Game>
}

/** Loads classes under [prefix] from the module file first, everything else from the app. */
class ChildFirstDexLoader(dexPath: String, optDir: String, parent: ClassLoader, private val prefix: String) :
    DexClassLoader(dexPath, optDir, null, parent) {
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (name.startsWith(prefix)) {
            synchronized(getClassLoadingLock(name)) {
                var c: Class<*>? = findLoadedClass(name)
                if (c == null) { try { c = findClass(name) } catch (_: ClassNotFoundException) {} }
                if (c != null) { if (resolve) resolveClass(c); return c }
            }
        }
        return super.loadClass(name, resolve)
    }
}

/**
 * Game modules: the games live in a separate package that can be replaced by a downloaded (or phone-pushed) file.
 * The built-in copy inside the app is always the fallback, so a bad module can never brick the app.
 */
object ModuleManager {
    const val CORE_API = 1
    const val PREFIX = "com.razcorp.posetest.games."

    class Loaded(val games: List<Game>, val version: Int, val source: String)

    @Volatile var active: Loaded? = null
    @Volatile var lastError: String = ""

    fun builtInVersion(): Int = Catalog.MODULE_VERSION
    private fun dir(ctx: Context) = File(ctx.filesDir, "modules").apply { mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("posetest", 0)

    fun installedVersion(ctx: Context): Int =
        try { JSONObject(File(dir(ctx), "games.json").readText()).optInt("version", 0) } catch (_: Exception) { 0 }

    fun installedFile(ctx: Context): File? {
        val v = installedVersion(ctx)
        val f = File(dir(ctx), "games-$v.jar")
        return if (v > 0 && f.exists()) f else null
    }

    /** Newest module this device has (built-in or downloaded). */
    fun bestVersion(ctx: Context): Int = maxOf(builtInVersion(), installedVersion(ctx))
    /** Version that is actually running (TV). */
    fun activeVersion(): Int = active?.version ?: builtInVersion()

    private fun instantiate(ctx: Context, jar: File): GamePack {
        val loader = ChildFirstDexLoader(jar.absolutePath, ctx.codeCacheDir.absolutePath, ctx.classLoader, PREFIX)
        return loader.loadClass(PREFIX + "Catalog").getDeclaredConstructor().newInstance() as GamePack
    }

    /** Loads the newest healthy module, or the built-in games. A module that crashed during its trial is skipped. */
    fun loadGames(ctx: Context): Loaded {
        val p = prefs(ctx)
        val stale = p.getInt("module_trial", 0)
        if (stale > 0) p.edit().putInt("module_bad", stale).remove("module_trial").apply()
        val v = installedVersion(ctx)
        val f = installedFile(ctx)
        var res: Loaded? = null
        if (f != null && v > builtInVersion() && v != p.getInt("module_bad", -1)) {
            try {
                val pack = instantiate(ctx, f)
                val g = pack.create()
                if (g.isNotEmpty()) { res = Loaded(g, pack.version, "module"); p.edit().putInt("module_trial", v).apply() }
            } catch (t: Throwable) {
                lastError = "${t.javaClass.simpleName}: ${t.message}"
                p.edit().putInt("module_bad", v).apply()
            }
        }
        val out = res ?: Catalog().let { Loaded(it.create(), it.version, "built-in") }
        active = out
        return out
    }

    /** Called once the app has run fine for a while with the module loaded. */
    fun markStable(ctx: Context) { prefs(ctx).edit().remove("module_trial").apply() }

    /** Validates a module file and makes it the installed one (does not touch the running games). */
    fun install(ctx: Context, src: File, version: Int): Boolean {
        val d = dir(ctx)
        val dst = File(d, "games-$version.jar")
        try {
            if (dst.exists()) { dst.setWritable(true); dst.delete() }
            src.copyTo(dst, overwrite = true)
            dst.setReadOnly()
            val pack = instantiate(ctx, dst)
            if (pack.create().isEmpty()) throw IllegalStateException("empty module")
            File(d, "games.json").writeText("{\"version\":$version}")
            d.listFiles()?.filter { it.name.startsWith("games-") && it.name != dst.name }?.forEach { it.setWritable(true); it.delete() }
            prefs(ctx).edit().remove("module_bad").apply()
            return true
        } catch (t: Throwable) {
            lastError = "${t.javaClass.simpleName}: ${t.message}"
            try { dst.setWritable(true); dst.delete() } catch (_: Exception) {}
            return false
        }
    }

    /** The newest module this device can hand to the TV: a downloaded one, or the copy bundled inside this app. */
    fun shareable(ctx: Context): Pair<File, Int>? {
        val f = installedFile(ctx)
        val v = installedVersion(ctx)
        if (f != null && v > builtInVersion()) return Pair(f, v)
        return try {
            val out = File(ctx.cacheDir, "bundled-games-${builtInVersion()}.jar")
            ctx.assets.open("modules/games.jar").use { ins -> out.outputStream().use { ins.copyTo(it) } }
            Pair(out, builtInVersion())
        } catch (_: Exception) { null }
    }
}

/** PIN pairing: the TV shows a PIN, the phone needs it once before it may push modules. */
object Pairing {
    fun pin(ctx: Context): String {
        val p = ctx.getSharedPreferences("posetest", 0)
        var pin = p.getString("pair_pin", null)
        if (pin == null) { pin = (1000 + SecureRandom().nextInt(9000)).toString(); p.edit().putString("pair_pin", pin).apply() }
        return pin
    }
    fun key(pin: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(("poseplay:$pin").toByteArray())
}
