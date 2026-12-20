package com.razcorp.posetest

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val isTv by lazy {
        (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }
    private var overlay: OverlayView? = null   // phone preview
    private var game: GameView? = null         // TV game
    private var barView: LinearLayout? = null
    private var pose: PoseRunner? = null
    private var source: FrameSource? = null
    private var useUvc = false
    private var facing = CameraCharacteristics.LENS_FACING_BACK
    private var server: TvServer? = null
    private var link: PhoneLink? = null
    private var nsd: NsdFinder? = null
    private val camFrames = AtomicInteger()
    @Volatile private var camStatus = ""
    @Volatile private var netStatus = ""
    @Volatile private var remoteTs = 0L
    @Volatile private var upState = "idle"      // idle, checking, uptodate, module, core, downloading, installing, error, done
    @Volatile private var upText = "Check now"
    @Volatile private var banner = ""
    @Volatile private var pushText = ""
    private var upMan: Updater.Manifest? = null
    private var pinPrompted = false
    private var crashInfo = ""
    private val ui = Handler(Looper.getMainLooper())
    private var lastCam = 0
    private var lastPose = 0
    private var started = false
    private var restartPending = false
    private var lastTouch = 0L
    private var rotMode = 0
    private val prefs by lazy { getSharedPreferences("posetest", 0) }

    private fun remoteActive() = SystemClock.elapsedRealtime() - remoteTs < 1500
    private fun hasCam() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    private fun installCrashLogger() {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val frames = e.stackTrace
                val where = frames.firstOrNull { it.className.startsWith("com.razcorp") } ?: frames.firstOrNull()
                val ed = prefs.edit().putString("crash", "${e.javaClass.simpleName}: ${e.message} @ $where".take(300))
                // a crash inside a downloaded game module switches that module off for the next start
                val act = ModuleManager.active
                if (act != null && act.source == "module" && frames.any { it.className.startsWith(ModuleManager.PREFIX) }) ed.putInt("module_bad", act.version)
                ed.commit()
            } catch (_: Throwable) {}
            old?.uncaughtException(t, e)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this); Sfx.init(this); Settings.load(prefs)
        installCrashLogger()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = if (isTv) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        prefs.getString("crash", null)?.let { crashInfo = "Last crash: $it"; prefs.edit().remove("crash").apply() }
        if (isTv) {
            val gv = GameView(this)
            gv.onToggleCamera = { useUvc = !useUvc; startSource() }
            gv.onUpdate = { updateAction() }
            gv.onExit = { finish() }
            game = gv
            setContentView(gv)
        } else buildPhoneUi()
        if (!hasCam()) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1) else begin()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) begin()
        else camStatus = "Camera permission is needed - allow it in app settings"
    }

    override fun onResume() {
        super.onResume()
        if (!started && hasCam()) begin()
    }

    // ---------- phone UI ----------
    private fun touched() { lastTouch = SystemClock.elapsedRealtime(); barView?.visibility = View.VISIBLE }

    private fun buildPhoneUi() {
        val root = FrameLayout(this)
        overlay = OverlayView(this); root.addView(overlay)
        overlay!!.setOnClickListener { touched() }
        overlay!!.setOnLongClickListener { Settings.debug = !Settings.debug; Settings.save(prefs); true }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0x66000000) }
        fun btn(t: String, f: () -> Unit) {
            val bt = Button(this); bt.text = t; bt.textSize = 13f; bt.isAllCaps = false
            val bg = GradientDrawable(); bg.cornerRadius = 200f; bg.setColor(Color.argb(215, 28, 34, 84)); bg.setStroke(2, Color.argb(120, 255, 255, 255))
            bt.background = bg; bt.setTextColor(Color.WHITE); bt.typeface = Theme.heading
            bt.setOnClickListener { touched(); f() }
            val lp = LinearLayout.LayoutParams(0, dp(46), 1f); lp.setMargins(dp(4), dp(8), dp(4), dp(8))
            bar.addView(bt, lp)
        }
        btn("Connect") { showConnect() }
        btn("Flip") { flipCamera() }
        btn("Rotate") { cycleRotation() }
        btn("Pause TV") { link?.sendCmd(1) }
        btn("Update") { showUpdateDialog() }
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        barView = bar
        lastTouch = SystemClock.elapsedRealtime()
        setContentView(root)
    }

    private fun showConnect() {
        AlertDialog.Builder(this).setTitle("Connect to your TV")
            .setItems(arrayOf("Find the TV automatically (Wi-Fi)", "Enter the TV's IP address", "Bluetooth")) { _, i ->
                when (i) { 0 -> connectWifiAuto(); 1 -> askIp(); else -> pickBt() }
            }.show()
    }

    private fun flipCamera() {
        if (!started || restartPending) return
        facing = if (facing == CameraCharacteristics.LENS_FACING_BACK) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        startSource()
    }

    private fun cycleRotation() {
        rotMode = (rotMode + 1) % 3
        requestedOrientation = when (rotMode) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            2 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        }
        toast(arrayOf("Auto rotate", "Landscape (best for several players)", "Portrait (best for one player)")[rotMode])
    }

    private fun connectWifiAuto() {
        nsd?.stop()
        nsd = NsdFinder(this, { host, port -> prefs.edit().putString("ip", host).apply(); link?.connectWifi(host, port) }, { netStatus = it })
        nsd!!.start()
    }

    private fun askIp() {
        val et = EditText(this); et.inputType = InputType.TYPE_CLASS_TEXT; et.setText(prefs.getString("ip", "192.168."))
        AlertDialog.Builder(this).setTitle("TV IP address (shown on the TV screen)").setView(et)
            .setPositiveButton("Connect") { _, _ ->
                val ip = et.text.toString().trim()
                prefs.edit().putString("ip", ip).apply(); link?.connectWifi(ip)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun pickBt() {
        val devs: List<BluetoothDevice> = try { BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        if (devs.isEmpty()) { netStatus = "No paired Bluetooth devices. Pair this phone with the TV first."; return }
        val names = devs.map { try { it.name ?: it.address } catch (e: Exception) { it.address } }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Pick your TV").setItems(names) { _, i -> link?.connectBt(devs[i]) }.show()
    }

    // ---------- updates: game modules first, the app itself only when really needed ----------
    private fun lastCheckText(): String {
        val t = prefs.getLong("last_update_check", 0L)
        if (t == 0L) return "never"
        val m = (System.currentTimeMillis() - t) / 60000L
        return if (m < 1) "just now" else if (m < 60) "$m min ago" else "${m / 60} h ago"
    }

    private fun versionLines(): List<String> {
        val installed = ModuleManager.installedVersion(this)
        val lines = ArrayList<String>()
        lines.add("App (core):  v${Updater.installedName(this)}   build ${Updater.installedCode(this)}   module API ${ModuleManager.CORE_API}")
        lines.add("Game modules:  v${ModuleManager.activeVersion()} (${ModuleManager.active?.source ?: "built-in"})    built-in v${ModuleManager.builtInVersion()}    downloaded ${if (installed > 0) "v$installed" else "none"}")
        if (isTv) lines.add("Phone pairing PIN:  ${Pairing.pin(this)}    (enter it once on the phone: Update > Enter pairing PIN)")
        lines.add("Updates:  github.com/${Updater.REPO}      last check: ${lastCheckText()}")
        return lines
    }

    private fun checkUpdate(silent: Boolean, onDone: (() -> Unit)? = null) {
        if (upState == "checking" || upState == "downloading") return
        upState = "checking"; upText = "Checking..."
        thread {
            try {
                val m = Updater.fetchManifest()
                prefs.edit().putLong("last_update_check", System.currentTimeMillis()).apply()
                if (m == null) { upState = "uptodate"; upText = "No update files yet"; banner = "" }
                else {
                    upMan = m
                    val modNew = m.modUrl.isNotEmpty() && m.api == ModuleManager.CORE_API && m.modVersion > ModuleManager.bestVersion(this)
                    val apk = m.apk
                    val apkNew = apk != null && m.apkSigned && apk.code > Updater.installedCode(this)
                    when {
                        modNew -> { upState = "module"; upText = "Install games v${m.modVersion}"; banner = "Game update v${m.modVersion} available" }
                        apkNew -> { upState = "core"; upText = "Install app v${apk!!.name}"; banner = "App update available" }
                        m.api != ModuleManager.CORE_API && m.modVersion > ModuleManager.bestVersion(this) -> { upState = "uptodate"; upText = "Needs a newer app"; banner = "" }
                        else -> { upState = "uptodate"; upText = "Up to date"; banner = "" }
                    }
                }
            } catch (e: Exception) {
                upState = "error"
                upText = if (e.message?.contains("404") == true) "No release yet" else if (silent) "Check now" else "No internet"
            }
            ui.post { onDone?.invoke(); if (!silent && !isTv) toast(upText) }
        }
    }

    /** TV card / phone: first press checks, the next one downloads and installs what was found. */
    private fun updateAction() {
        when (upState) {
            "module" -> installModuleFromGitHub()
            "core" -> installCoreFromGitHub()
            else -> checkUpdate(false)
        }
    }

    private fun installModuleFromGitHub() {
        val m = upMan ?: return
        upState = "downloading"; upText = "Downloading 0%"
        thread {
            try {
                val f = File(File(cacheDir, "updates").apply { mkdirs() }, "dl-games.jar")
                Updater.downloadFile(m.modUrl, f) { p -> upText = "Downloading $p%" }
                if (m.modSha.isNotEmpty() && Updater.sha256(f) != m.modSha.lowercase()) throw java.io.IOException("Checksum mismatch")
                if (ModuleManager.install(this, f, m.modVersion)) {
                    upState = "done"; upText = "Games v${m.modVersion} ready"; banner = ""
                    ui.post { game?.reloadGames(); maybeAutoPush() }
                } else { upState = "error"; upText = "Module rejected" }
            } catch (e: Exception) { upState = "error"; upText = "Download failed" }
        }
    }

    private fun installCoreFromGitHub() {
        val apk = upMan?.apk ?: return
        if (!Updater.canInstall(this)) {
            Updater.openInstallSettings(this); upText = "Allow installs, then retry"
            toast("Allow 'Install unknown apps' for Pose Play, then try again"); return
        }
        upState = "downloading"; upText = "Downloading app 0%"
        thread {
            try {
                val f = File(File(cacheDir, "updates").apply { mkdirs() }, "update-${apk.code}.apk")
                Updater.downloadFile(apk.url, f) { p -> upText = "Downloading app $p%" }
                upState = "installing"; upText = "Installing..."
                Updater.install(this, f)
            } catch (e: Exception) { upState = "error"; upText = "Download failed" }
        }
    }

    // ----- phone -> TV: modules travel over the link, protected by the TV's pairing PIN -----
    private fun maybeAutoPush() {
        val l = link ?: return
        if (isTv || l.tvModule <= 0 || l.tvApi != ModuleManager.CORE_API) return
        if (ModuleManager.bestVersion(this) > l.tvModule) pushModules(true)
    }

    private fun pushModules(auto: Boolean) {
        val l = link
        if (l == null || l.tvModule <= 0) { if (!auto) toast("Connect to the TV first"); return }
        val pin = prefs.getString("tv_pin", null)
        if (pin == null) {
            if (auto && pinPrompted) return
            pinPrompted = true
            askPin { pushModules(auto) }
            return
        }
        val sh = ModuleManager.shareable(this)
        if (sh == null) { if (!auto) toast("This phone has no module file to send"); return }
        thread {
            pushText = "Sending games v${sh.second} to TV 0%"
            val ok = l.sendModule(sh.first, sh.second, ModuleManager.CORE_API, Pairing.key(pin)) { p -> pushText = "Sending games v${sh.second} to TV $p%" }
            if (!ok) { pushText = "Could not send games"; ui.postDelayed({ pushText = "" }, 6000) }
        }
    }

    private fun handlePushResult(st: Int) {
        pushText = when (st) {
            1 -> "Games updated on the TV"
            0 -> { prefs.edit().remove("tv_pin").apply(); ui.post { askPin { pushModules(false) } }; "Wrong PIN" }
            2 -> "TV needs a newer app first"
            3 -> "Too many wrong PINs - wait a minute"
            5 -> "TV already has these games"
            else -> "TV could not load the games"
        }
        ui.postDelayed({ pushText = "" }, 6000)
    }

    private fun askPin(then: (() -> Unit)? = null) {
        val et = EditText(this); et.inputType = InputType.TYPE_CLASS_NUMBER; et.setText(prefs.getString("tv_pin", "") ?: "")
        AlertDialog.Builder(this).setTitle("Pairing PIN from the TV")
            .setMessage("On the TV open Settings - the 4-digit pairing PIN is shown under Version info.").setView(et)
            .setPositiveButton("OK") { _, _ ->
                val pin = et.text.toString().trim()
                if (pin.length >= 4) { prefs.edit().putString("tv_pin", pin).apply(); then?.invoke() }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showUpdateDialog() {
        val tvm = link?.tvModule ?: 0
        val title = "Phone: games v${ModuleManager.bestVersion(this)}   TV: ${if (tvm > 0) "games v$tvm" else "not connected"}"
        val items = arrayOf("Update games from GitHub", "Send my games to the TV now", "Enter the TV's pairing PIN", "Update the app itself (rarely needed)")
        AlertDialog.Builder(this).setTitle(title).setItems(items) { _, i ->
            when (i) {
                0 -> checkUpdate(false) { if (upState == "module") installModuleFromGitHub() }
                1 -> { pinPrompted = false; pushModules(false) }
                2 -> askPin()
                else -> checkUpdate(false) { if (upState == "core") installCoreFromGitHub() else toast("No newer signed app on GitHub") }
            }
        }.show()
    }

    /** TV: an app file arrived from the phone (only needed for core updates). */
    private fun onPushedApk(f: File) {
        ui.post {
            if (Updater.canInstall(this)) {
                upText = "Installing update from phone..."
                thread { try { Updater.install(this, f) } catch (e: Exception) { Updater.lastResult = "Install failed: ${e.message}" } }
            } else {
                Updater.openInstallSettings(this)
                toast("Allow 'Install unknown apps' for Pose Play, then send the update again")
            }
        }
    }

    /** TV: a games module arrived from the phone and passed the PIN check. Installed here, then hot-loaded. */
    private fun onModuleFile(f: File, ver: Int): Boolean {
        val ok = ModuleManager.install(this, f, ver)
        if (ok) ui.post { game?.reloadGames(); toast("Games updated to v$ver") }
        return ok
    }

    // ---------- shared ----------
    private fun begin() {
        if (started) return
        started = true
        pose = PoseRunner(this, if (isTv) 2 else 4, ::onLocalPose) { camStatus = it }
        if (isTv) {
            server = TvServer(this, ::onRemotePose, ::onRemoteCmd, ::onPushedApk, ::onModuleFile) { netStatus = it }.also { it.start() }
        } else {
            link = PhoneLink { netStatus = it }.also { l ->
                l.onHello = { ui.post { maybeAutoPush() } }
                l.onPushResult = { st -> ui.post { handlePushResult(st) } }
                l.start()
            }
            netStatus = "Not connected - tap Connect"
            prefs.getString("ip", null)?.takeIf { it.count { c -> c == '.' } == 3 }?.let { link?.connectWifi(it) }
        }
        startSource()
        if (System.currentTimeMillis() - prefs.getLong("last_update_check", 0L) > 6L * 3600L * 1000L) checkUpdate(true)
        ui.post(object : Runnable {
            override fun run() {
                val now = SystemClock.elapsedRealtime()
                val c = camFrames.get(); val p = pose?.poseFrames?.get() ?: 0
                val camFps = c - lastCam; val poseFps = p - lastPose; lastCam = c; lastPose = p
                Updater.lastResult?.let { upText = it; upState = if (it.startsWith("Updated")) "done" else "error"; Updater.lastResult = null; toast(it) }
                val input = if (isTv) (if (remoteActive()) "Input: phone" else "Input: TV camera (${if (useUvc) "UVC" else "Camera2"})") else "PHONE camera -> TV"
                val txt = "$input\nCam $camFps fps | Pose $poseFps fps | ${pose?.latencyMs?.toInt() ?: 0} ms | ${pose?.delegateName}\n$netStatus\n$camStatus $crashInfo"
                game?.info = txt; game?.cameraLabel = if (useUvc) "UVC" else "Camera2"
                game?.updateLabel = upText; game?.updateBanner = banner
                game?.versionLabel = "Pose Play v${Updater.installedName(this@MainActivity)}   (build ${Updater.installedCode(this@MainActivity)})"
                game?.versionLines = versionLines()
                overlay?.info = txt
                val st: Pair<String, Int> = when {
                    pushText.isNotEmpty() -> Pair(pushText, Theme.sky)
                    upState == "downloading" -> Pair(upText, Theme.sky)
                    netStatus.startsWith("Connected") -> Pair("Connected to TV", Theme.mint)
                    netStatus.startsWith("Connecting") || netStatus.startsWith("Searching") -> Pair("Connecting...", Theme.sun)
                    else -> Pair("Not connected - tap Connect", Theme.coral)
                }
                overlay?.status = st.first; overlay?.statusColor = st.second
                overlay?.postInvalidate()
                if (!isTv) {
                    val hide = netStatus.startsWith("Connected") && now - lastTouch > 6000
                    barView?.visibility = if (hide) View.GONE else View.VISIBLE
                }
                ui.postDelayed(this, 1000)
            }
        })
    }

    private fun bodyFits(p: FloatArray): Boolean {
        if (p.size < 58) return false
        for (i in intArrayOf(0, 11, 12, 23, 24, 27, 28)) {
            val x = p[i * 2]; val y = p[i * 2 + 1]
            if (x < 0.03f || x > 0.97f || y < 0.02f || y > 0.98f) return false
        }
        return true
    }

    private fun onLocalPose(pts: List<FloatArray>) {
        if (isTv) { if (!remoteActive()) game?.setFrame(pts) }
        else {
            overlay?.setPoses(pts); link?.send(pts)
            overlay?.hint = if (pts.isEmpty()) "Step into view" else if (!bodyFits(pts[0])) "Step back - show your whole body" else ""
        }
    }

    private fun onRemoteCmd(cmd: Int) {
        if (cmd == 1) ui.post { game?.togglePause() }
    }

    private fun onRemotePose(pts: List<FloatArray>) {
        remoteTs = SystemClock.elapsedRealtime()
        game?.setFrame(pts)
    }

    /** Stop the old camera, wait a moment so Android can release it, then open the new one. */
    private fun startSource() {
        if (restartPending) return
        restartPending = true
        source?.stop(); source = null
        camFrames.set(0); lastCam = 0
        ui.postDelayed({
            restartPending = false
            if (isFinishing || isDestroyed || !hasCam()) return@postDelayed
            val cb = { bmp: Bitmap, _: Long ->
                camFrames.incrementAndGet()
                if (isTv) { if (!remoteActive()) { game?.setThumb(bmp); pose?.submit(bmp) } }
                else { overlay?.setFrame(bmp); pose?.submit(bmp) }
                Unit
            }
            val st = { s: String -> camStatus = s }
            source = when {
                isTv && useUvc -> UvcSource(this, cb, st)
                isTv -> Camera2Source(this, cb, st)
                else -> Camera2Source(this, cb, st, facing, true)
            }
            source!!.start()
        }, 450)
    }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        if (isTv) {
            if (game?.onKey(k) == true) return true
        }
        return super.onKeyDown(k, e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isTv && game?.onBack() == true) return else super.onBackPressed()
    }

    override fun onDestroy() {
        source?.stop(); pose?.close(); server?.stop(); link?.stop(); nsd?.stop()
        super.onDestroy()
    }
}
