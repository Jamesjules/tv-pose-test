package com.razcorp.posetest

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.content.SharedPreferences
import kotlin.math.abs
import kotlin.math.hypot

val PLAYER_COLORS = intArrayOf(Color.rgb(255, 90, 90), Color.rgb(80, 160, 255), Color.rgb(90, 230, 120), Color.rgb(255, 210, 60))
val PLAYER_NAMES = arrayOf("P1", "P2", "P3", "P4")

/** One tracked person. Landmark indices: 0 nose, 2/5 eyes, 11/12 shoulders, 13/14 elbows, 15/16 wrists, 19/20 fingers, 23/24 hips, 25/26 knees, 27/28 ankles. */
class Player(val slot: Int, val pts: FloatArray, val ts: Long) {
    val n: Int get() = pts.size / 2
    fun rawX(i: Int) = pts[i * 2]
    fun rawY(i: Int) = pts[i * 2 + 1]
    /** Screen coords, mirrored like a mirror. */
    fun x(i: Int, w: Float) = (1f - pts[i * 2]) * w
    fun y(i: Int, h: Float) = pts[i * 2 + 1] * h
}

fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax; val dy = by - ay
    val l2 = dx * dx + dy * dy
    val t = if (l2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
    return hypot(px - (ax + t * dx), py - (ay + t * dy))
}

/** Game time: stops while paused, so timers, spawns and fades all freeze together. */
object GameClock {
    private var offset = 0L
    private var pausedAt = 0L
    fun now(): Long = (if (pausedAt != 0L) pausedAt else SystemClock.elapsedRealtime()) - offset
    fun pause() { if (pausedAt == 0L) pausedAt = SystemClock.elapsedRealtime() }
    fun resume() { if (pausedAt != 0L) { offset += SystemClock.elapsedRealtime() - pausedAt; pausedAt = 0L } }
}

fun pillRect(s: Int, w: Float, h: Float): RectF {
    val x = w * (0.03f + 0.25f * s)
    return RectF(x, h - h * 0.115f, x + w * 0.22f, h - h * 0.03f)
}

object Settings {
    var lite = false
    var volume = 3                    // 0 off, 1 low, 2 medium, 3 high
    var debug = false
    val sound: Boolean get() = volume > 0
    fun gain(): Float = floatArrayOf(0f, 0.35f, 0.65f, 1f)[volume.coerceIn(0, 3)]
    fun load(p: SharedPreferences) {
        lite = p.getBoolean("lite", false)
        volume = if (p.contains("volume")) p.getInt("volume", 3) else (if (p.getBoolean("sound", true)) 3 else 0)
        debug = p.getBoolean("debug", false)
    }
    fun save(p: SharedPreferences) { p.edit().putBoolean("lite", lite).putInt("volume", volume).putBoolean("debug", debug).apply() }
}

/**
 * Body-relative pointer: the raised hand moves a cursor over `area`, wherever the player stands.
 * Returns null while the hand is down (resting hands never point at anything).
 */
fun cursorOf(p: Player, area: RectF): PointF? {
    if (p.n < 25) return null
    val shY = (p.rawY(11) + p.rawY(12)) / 2f
    val hipY = (p.rawY(23) + p.rawY(24)) / 2f
    val torso = hipY - shY
    val sw = abs(p.rawX(11) - p.rawX(12))
    if (torso < 0.04f || sw < 0.02f) return null
    val wi = if (p.rawY(15) < p.rawY(16)) 15 else 16
    val wy = p.rawY(wi)
    if (wy > hipY - 0.1f * torso) return null
    val cx = (p.rawX(11) + p.rawX(12)) / 2f
    val dx = (-(p.rawX(wi) - cx) / (sw * 1.6f)).coerceIn(-1f, 1f)
    val dy = ((wy - (shY + 0.35f * torso)) / (torso * 1.15f)).coerceIn(-1f, 0.6f)
    return PointF(area.centerX() + dx * area.width() / 2f, area.top + (dy + 1f) / 1.6f * area.height())
}

fun drawCenterText(c: Canvas, p: Paint, t: String, x: Float, y: Float, size: Float, col: Int) {
    p.textSize = size; p.color = col; c.drawText(t, x, y, p)
}

/** Word-wrap centered text (paint must be center-aligned). Returns the next free y. */
fun wrapCenter(c: Canvas, p: Paint, text: String, x: Float, y: Float, maxW: Float): Float {
    var line = ""; var yy = y
    for (word in text.split(" ")) {
        val t = if (line.isEmpty()) word else "$line $word"
        if (p.measureText(t) > maxW && line.isNotEmpty()) { c.drawText(line, x, yy, p); yy += p.textSize * 1.25f; line = word } else line = t
    }
    if (line.isNotEmpty()) { c.drawText(line, x, yy, p); yy += p.textSize * 1.25f }
    return yy
}

private val heartPath = Path()
fun drawHeart(c: Canvas, x: Float, y: Float, s: Float, p: Paint) {
    heartPath.reset()
    heartPath.moveTo(x, y + s * 0.9f)
    heartPath.cubicTo(x - s * 1.6f, y - s * 0.1f, x - s * 0.7f, y - s * 1.2f, x, y - s * 0.35f)
    heartPath.cubicTo(x + s * 0.7f, y - s * 1.2f, x + s * 1.6f, y - s * 0.1f, x, y + s * 0.9f)
    c.drawPath(heartPath, p)
}

/** Keeps each person in the same slot (P1..P4) from frame to frame and smooths jitter. */
class Tracker {
    private class Track(var pts: FloatArray, var cx: Float, var cy: Float, var seen: Long)
    private val tracks = arrayOfNulls<Track>(4)

    private fun center(p: FloatArray): Pair<Float, Float> {
        var sx = 0f; var sy = 0f; var n = 0
        for (i in intArrayOf(11, 12, 23, 24)) if (i * 2 + 1 < p.size) { sx += p[i * 2]; sy += p[i * 2 + 1]; n++ }
        return if (n == 0) Pair(0.5f, 0.5f) else Pair(sx / n, sy / n)
    }

    fun ingest(poses: List<FloatArray>, now: Long) {
        val centers = poses.map { center(it) }
        val mt = BooleanArray(4)
        val mp = BooleanArray(poses.size)
        while (true) {
            var bi = -1; var bj = -1; var bd = 0.3f
            for (i in 0 until 4) {
                val t = tracks[i] ?: continue
                if (mt[i]) continue
                for (j in poses.indices) {
                    if (mp[j]) continue
                    val d = hypot(t.cx - centers[j].first, t.cy - centers[j].second)
                    if (d < bd) { bd = d; bi = i; bj = j }
                }
            }
            if (bi < 0) break
            mt[bi] = true; mp[bj] = true
            val t = tracks[bi]!!
            val np = poses[bj]
            if (t.pts.size == np.size) {
                for (k in np.indices) t.pts[k] = t.pts[k] * 0.35f + np[k] * 0.65f
            } else {
                t.pts = np.copyOf()
            }
            t.cx = centers[bj].first; t.cy = centers[bj].second; t.seen = now
        }
        for (j in poses.indices) {
            if (mp[j]) continue
            val free = tracks.indexOfFirst { it == null }
            if (free >= 0) tracks[free] = Track(poses[j].copyOf(), centers[j].first, centers[j].second, now)
        }
        for (i in 0 until 4) {
            val t = tracks[i]
            if (t != null && now - t.seen > 1500) tracks[i] = null
        }
    }

    fun players(now: Long): List<Player> =
        (0 until 4).mapNotNull { i -> tracks[i]?.let { t -> if (now - t.seen < 500) Player(i, t.pts, t.seen) else null } }
}

object Sfx {
    private var pool: SoundPool? = null
    private var mpool: SoundPool? = null
    private var appCtx: Context? = null
    private val names = arrayOf("sfx_pop", "sfx_coin", "sfx_hit", "sfx_tick", "sfx_go", "sfx_win", "sfx_whoosh", "sfx_select")
    private val ids = IntArray(8)
    val instNames = arrayOf("inst_bongo_hi", "inst_bongo_lo", "inst_tabla_na", "inst_tabla_tin", "inst_tabla_ge",
        "inst_string_0", "inst_string_1", "inst_string_2", "inst_string_3", "inst_string_4", "inst_string_5", "inst_string_6", "inst_string_7",
        "inst_xylo_0", "inst_xylo_1", "inst_xylo_2", "inst_xylo_3", "inst_xylo_4", "inst_xylo_5", "inst_xylo_6", "inst_xylo_7",
        "drum_kick", "drum_snare", "drum_hihat_closed", "drum_hihat_open", "drum_tom_hi", "drum_tom_mid", "drum_tom_low", "drum_crash", "drum_ride", "drum_cowbell", "drum_tambourine")
    private val instIds = IntArray(32)

    private fun build(streams: Int): SoundPool = SoundPool.Builder().setMaxStreams(streams).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()

    private fun resId(n: String): Int { val c = appCtx ?: return 0; return c.resources.getIdentifier(n, "raw", c.packageName) }

    fun init(ctx: Context) {
        if (pool != null) return
        appCtx = ctx.applicationContext
        try {
            val p = build(8); pool = p
            for (i in names.indices) { val r = resId(names[i]); if (r != 0) ids[i] = p.load(appCtx, r, 1) }
        } catch (_: Throwable) {}
    }

    /** Loads the instrument samples the first time the Music Studio opens. */
    fun loadInstruments() {
        if (mpool != null) return
        try {
            val p = build(16); mpool = p
            for (i in instNames.indices) { val r = resId(instNames[i]); if (r != 0) instIds[i] = p.load(appCtx, r, 1) }
        } catch (_: Throwable) {}
    }

    private fun play(i: Int, rate: Float = 1f, vol: Float = 1f) {
        if (!Settings.sound) return
        val v = vol * Settings.gain(); try { pool?.play(ids[i], v, v, 1, 0, rate) } catch (_: Throwable) {}
    }

    fun playInst(i: Int, vol: Float) {
        if (!Settings.sound) return
        val v = vol * Settings.gain(); try { mpool?.play(instIds[i], v, v, 1, 0, 1f) } catch (_: Throwable) {}
    }

    fun pop() = play(0, 0.9f + 0.3f * kotlin.random.Random.nextFloat())
    fun coin() = play(1)
    fun hit() = play(2)
    fun tick() = play(3)
    fun go() = play(4)
    fun over() = play(5)
    fun whoosh() = play(6)
    fun select() = play(7)
}

/** Base class: handles countdown, play phase, round timer. Games implement update() and draw() and their look. */
abstract class Game(val key: String, val title: String, val desc: String) {
    val scores = IntArray(4)
    val joined = BooleanArray(4)
    var phase = 0            // 0 countdown, 1 playing, 2 over
    var phaseStart = 0L
    private var last = 0L
    open val roundMs = 60000L    // 0 = no time limit
    open val joinLate = true
    open val color: Int = Color.rgb(90, 90, 90)
    open val bgTop: Int = Color.rgb(12, 18, 40)
    open val bgBottom: Int = Color.rgb(40, 20, 70)
    abstract val hint: String
    open val tag: String = "1-4 players"
    open val category: String = "Arcade"
    open val starAt: IntArray = intArrayOf(10, 25, 45)
    open val countdownMs: Long = 3000L
    fun starsFor(v: Int): Int = starAt.count { v >= it }
    open fun onKey(k: Int): Boolean = false
    open fun fmtBest(score: Int): String = score.toString()
    open fun bestValue(): Int = (0 until 4).filter { joined[it] }.maxOfOrNull { scores[it] } ?: 0
    open fun resultHeadline(ranked: List<Int>): String? = null

    fun reset(now: Long, players: List<Player>) {
        scores.fill(0); joined.fill(false)
        players.forEach { joined[it.slot] = true }
        phase = 0; phaseStart = now; last = now
        onReset(now)
    }

    fun tick(now: Long, players: List<Player>, w: Float, h: Float) {
        if (phase == 0) {
            players.forEach { joined[it.slot] = true }
            if (now - phaseStart >= countdownMs) { phase = 1; phaseStart = now; last = now; onStart(now) }
        } else if (phase == 1) {
            if (joinLate) players.forEach { joined[it.slot] = true }
            val dt = (now - last).coerceIn(0L, 100L)
            last = now
            update(now, dt, players, w, h)
            if (phase == 1 && roundMs > 0 && now - phaseStart >= roundMs) finish()
        }
    }

    fun finish() { if (phase == 1) { phase = 2; phaseStart = GameClock.now(); Sfx.over() } }

    open fun status(slot: Int): String = scores[slot].toString()
    open fun onReset(now: Long) {}
    open fun onStart(now: Long) {}
    open fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {}
    open fun drawOverlay(c: Canvas, w: Float, h: Float) {}
    abstract fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float)
    abstract fun draw(c: Canvas, w: Float, h: Float, players: List<Player>)
}
