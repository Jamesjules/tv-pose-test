package com.razcorp.posetest.games

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.razcorp.posetest.*
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private fun fp() = Paint(Paint.ANTI_ALIAS_FLAG)
private fun lp() = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.WHITE }
private fun tp() = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Theme.heading; setShadowLayer(6f, 2f, 2f, Color.BLACK) }
private val HND = intArrayOf(15, 16, 19, 20)
private val BODY = intArrayOf(0, 11, 12, 13, 14, 15, 16, 19, 20, 23, 24, 25, 26, 27, 28)

/** Gives hand movement once per new pose frame: (slot, x, y, previousX, previousY, speed in px per ms). */
private class Hands {
    private val prev = Array(4) { FloatArray(8) { -1f } }
    private val lastTs = LongArray(4)
    fun reset() { lastTs.fill(0L); for (a in prev) a.fill(-1f) }
    fun each(players: List<Player>, w: Float, h: Float, f: (Int, Float, Float, Float, Float, Float) -> Unit) {
        for (p in players) {
            val s = p.slot
            if (p.ts == lastTs[s]) continue
            val prevTs = lastTs[s]; lastTs[s] = p.ts
            val dt = p.ts - prevTs
            for ((k, i) in HND.withIndex()) {
                if (i >= p.n) continue
                val hx = p.x(i, w); val hy = p.y(i, h)
                val px = prev[s][k * 2]; val py = prev[s][k * 2 + 1]
                prev[s][k * 2] = hx; prev[s][k * 2 + 1] = hy
                if (prevTs == 0L || px < 0f || dt <= 0L) continue
                f(s, hx, hy, px, py, hypot(hx - px, hy - py) / dt)
            }
        }
    }
}

// ======================= Super Keeper =======================
class SuperKeeperGame : Game("keeper", "Super Keeper", "Block the shots with your hands, head or knees. Protect the goal together!") {
    override val hint = "Block the shots!"
    override val category = "Sports"
    override val tag = "1-4 players - co-op"
    override val starAt = intArrayOf(10, 25, 45)
    override val color = Color.rgb(60, 190, 90)
    override val bgTop = Color.rgb(8, 44, 28)
    override val bgBottom = Color.rgb(36, 126, 58)
    override val roundMs = 90000L

    private class Shot(val tx: Float, val ty: Float, val born: Long, val flight: Long)
    private val shots = ArrayList<Shot>()
    private var lastSpawn = 0L
    private var lives = 5
    private var total = 0
    private var flashUntil = 0L
    private val paint = fp(); private val line = lp(); private val txt = tp()

    override fun onReset(now: Long) { shots.clear(); lastSpawn = 0L; lives = 5; total = 0; flashUntil = 0L }
    override fun status(slot: Int): String = if (joined[slot]) "${scores[slot]} saves" else ""
    override fun bestValue(): Int = total
    override fun resultHeadline(ranked: List<Int>): String? = "Team: $total saves!"

    private fun pos(s: Shot, t: Float, w: Float, h: Float): FloatArray {
        val e = min(1f, max(0f, t)); val k = e * e * (3f - 2f * e)
        return floatArrayOf(w * 0.5f + (s.tx - w * 0.5f) * k, h * 0.3f + (s.ty - h * 0.3f) * k)
    }

    override fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float) {
        val el = now - phaseStart
        val n = max(1, players.size)
        val gap = (max(520L, 1500L - el / 60L) / (1f + 0.25f * (n - 1))).toLong()
        if (now - lastSpawn > gap) {
            val flight = max(850L, 1700L - el / 80L)
            shots.add(Shot(w * (0.12f + 0.76f * Random.nextFloat()), h * (0.34f + 0.42f * Random.nextFloat()), now, flight)); lastSpawn = now
        }
        val rEnd = min(w, h) * 0.075f
        val iter = shots.iterator()
        loop@ while (iter.hasNext()) {
            val s = iter.next()
            val t = (now - s.born).toFloat() / s.flight
            if (t < 0.85f) continue
            val bp = pos(s, t, w, h); val r = rEnd * (0.25f + 0.75f * min(1f, t))
            for (p in players) for (i in BODY) {
                if (i < p.n && hypot(p.x(i, w) - bp[0], p.y(i, h) - bp[1]) < r * 1.25f) {
                    scores[p.slot]++; total++; Sfx.pop()
                    Fx.burst(bp[0], bp[1], PLAYER_COLORS[p.slot], 14, 0.5f, h * 0.008f)
                    Fx.text(bp[0], bp[1] - r, "SAVE!", PLAYER_COLORS[p.slot], total % 5 == 0)
                    iter.remove(); continue@loop
                }
            }
            if (t > 1.12f) {
                lives--; Sfx.hit(); Fx.shake(300f, h * 0.012f); flashUntil = now + 220L
                Fx.text(bp[0], bp[1], "GOAL!", Color.RED, true)
                iter.remove()
                if (lives <= 0) { finish(); return }
            }
        }
    }

    override fun draw(c: Canvas, w: Float, h: Float, players: List<Player>) {
        val now = GameClock.now()
        val gl = w * 0.06f; val gr = w * 0.94f; val gt = h * 0.26f; val gb = h * 0.84f
        line.color = withAlpha(Color.WHITE, 50); line.strokeWidth = 2f
        var x = gl; while (x <= gr) { c.drawLine(x, gt, x, gb, line); x += w * 0.04f }
        var y = gt; while (y <= gb) { c.drawLine(gl, y, gr, y, line); y += h * 0.05f }
        line.color = Color.WHITE; line.strokeWidth = 10f
        c.drawLine(gl, gb, gl, gt, line); c.drawLine(gl, gt, gr, gt, line); c.drawLine(gr, gt, gr, gb, line)
        val rEnd = min(w, h) * 0.075f
        for (s in shots) {
            val t = (now - s.born).toFloat() / s.flight
            val bp = pos(s, t, w, h); val r = rEnd * (0.25f + 0.75f * min(1f, t))
            paint.color = withAlpha(Color.BLACK, 60); c.drawOval(RectF(bp[0] - r, bp[1] + r * 0.9f, bp[0] + r, bp[1] + r * 1.15f), paint)
            paint.color = Color.WHITE; c.drawCircle(bp[0], bp[1], r, paint)
            paint.color = Color.rgb(40, 40, 50); c.drawCircle(bp[0], bp[1], r * 0.32f, paint)
            for (k in 0 until 5) { val a = k * 1.2566f + t * 3f; c.drawCircle(bp[0] + cos(a) * r * 0.72f, bp[1] + sin(a) * r * 0.72f, r * 0.16f, paint) }
        }
        for (i in 0 until 5) {
            paint.color = if (i < lives) Color.rgb(255, 70, 90) else withAlpha(Color.WHITE, 80)
            drawHeart(c, w * 0.06f + i * h * 0.055f, h * 0.075f, h * 0.02f, paint)
        }
        if (now < flashUntil) { paint.color = withAlpha(Color.RED, (90 * (flashUntil - now) / 220f).toInt()); c.drawRect(0f, 0f, w, h, paint) }
    }

    override fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {
        line.color = Color.WHITE; line.strokeWidth = s * 0.12f
        c.drawLine(cx - s * 0.9f, cy + s * 0.7f, cx - s * 0.9f, cy - s * 0.6f, line); c.drawLine(cx - s * 0.9f, cy - s * 0.6f, cx + s * 0.9f, cy - s * 0.6f, line); c.drawLine(cx + s * 0.9f, cy - s * 0.6f, cx + s * 0.9f, cy + s * 0.7f, line)
        paint.color = Color.WHITE; c.drawCircle(cx + s * 0.15f, cy + s * 0.1f, s * 0.38f, paint)
        paint.color = Color.rgb(40, 40, 50); c.drawCircle(cx + s * 0.15f, cy + s * 0.1f, s * 0.13f, paint)
    }
}

// ======================= Body Pong =======================
class BodyPongGame : Game("pong", "Body Pong", "Move your hand up and down to bounce the ball. Left side vs right side - or beat the AI!") {
    override val hint = "Move your hand to guard your side"
    override val category = "Sports"
    override val tag = "1-4 players - 1v1 or 2v2"
    override val starAt = intArrayOf(3, 5, 7)
    override val color = Color.rgb(90, 160, 255)
    override val bgTop = Color.rgb(8, 14, 40)
    override val bgBottom = Color.rgb(30, 50, 110)
    override val roundMs = 120000L

    private var ready = false
    private var bx = 0f; private var by = 0f; private var vx = 0f; private var vy = 0f
    private val padY = floatArrayOf(0f, 0f)
    private val padH = floatArrayOf(0f, 0f)
    private val humans = IntArray(2)
    private var scoreL = 0; private var scoreR = 0
    private var serveAt = 0L
    private val sideOf = IntArray(4) { -1 }
    private val trail = ArrayList<FloatArray>()
    private val paint = fp(); private val line = lp(); private val txt = tp()

    override fun onReset(now: Long) { ready = false; scoreL = 0; scoreR = 0; sideOf.fill(-1); trail.clear() }

    override fun resultHeadline(ranked: List<Int>): String? {
        val hs = (0 until 4).filter { joined[it] }
        val winSide = if (scoreL > scoreR) 0 else if (scoreR > scoreL) 1 else -1
        if (winSide < 0) return "Draw!"
        if (hs.size == 1) return if (sideOf[hs[0]] == winSide) "You win!" else "The AI wins!"
        return if (winSide == 0) "Left team wins!" else "Right team wins!"
    }

    private fun serve(now: Long, dir: Int, w: Float, h: Float) {
        bx = w / 2; by = h / 2
        val sp = h * 0.0006f
        vx = dir * sp; vy = (Random.nextFloat() - 0.5f) * sp * 0.8f
        serveAt = now + 900L; trail.clear()
    }

    private fun point(side: Int, now: Long, players: List<Player>, w: Float, h: Float) {
        if (side == 0) scoreL++ else scoreR++
        for (p in players) if (sideOf[p.slot] == side) scores[p.slot]++
        Sfx.coin(); Fx.burst(if (side == 0) w * 0.3f else w * 0.7f, h * 0.2f, if (side == 0) Color.rgb(90, 160, 255) else Color.rgb(255, 110, 110), 16, 0.5f, h * 0.01f)
        if (scoreL >= 7 || scoreR >= 7) { finish(); return }
        serve(now, if (side == 0) 1 else -1, w, h)
    }

    override fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float) {
        if (!ready) { padY[0] = h / 2; padY[1] = h / 2; serve(now, if (Random.nextBoolean()) 1 else -1, w, h); ready = true }
        val sum = FloatArray(2); val cnt = IntArray(2)
        for (p in players) {
            if (p.n < 17) continue
            val side = if ((p.x(11, w) + p.x(12, w)) / 2f < w / 2f) 0 else 1
            sideOf[p.slot] = side
            sum[side] += min(p.y(15, h), p.y(16, h)); cnt[side]++
        }
        for (side in 0..1) {
            humans[side] = cnt[side]
            padH[side] = h * (0.2f + 0.05f * max(0, cnt[side] - 1))
            if (cnt[side] > 0) padY[side] += (sum[side] / cnt[side] - padY[side]) * min(1f, dt / 50f)
            else {
                val target = by + sin(now / 500f) * h * 0.04f
                val maxMove = h * 0.00075f * dt * (0.6f + min(0.4f, (now - phaseStart) / 120000f))
                padY[side] += (target - padY[side]).coerceIn(-maxMove, maxMove)
            }
            padY[side] = padY[side].coerceIn(padH[side] / 2, h - padH[side] / 2)
        }
        if (now < serveAt) return
        val d = dt.toFloat()
        bx += vx * d; by += vy * d
        trail.add(floatArrayOf(bx, by)); if (trail.size > 12) trail.removeAt(0)
        val r = h * 0.025f
        if (by < r) { by = r; vy = abs(vy) } else if (by > h - r) { by = h - r; vy = -abs(vy) }
        val padW = w * 0.012f; val lx = w * 0.06f; val rx = w * 0.94f
        val speed = hypot(vx, vy)
        if (vx < 0f && bx - r <= lx + padW && bx - r >= lx - padW * 4 && abs(by - padY[0]) < padH[0] / 2 + r) {
            vx = abs(vx) * 1.05f; vy += ((by - padY[0]) / (padH[0] / 2)) * speed * 0.5f; bx = lx + padW + r; Sfx.pop()
        } else if (vx > 0f && bx + r >= rx - padW && bx + r <= rx + padW * 4 && abs(by - padY[1]) < padH[1] / 2 + r) {
            vx = -abs(vx) * 1.05f; vy += ((by - padY[1]) / (padH[1] / 2)) * speed * 0.5f; bx = rx - padW - r; Sfx.pop()
        }
        val maxV = h * 0.0016f
        vx = vx.coerceIn(-maxV, maxV); vy = vy.coerceIn(-maxV, maxV)
        if (bx < -r * 2) point(1, now, players, w, h) else if (bx > w + r * 2) point(0, now, players, w, h)
    }

    override fun draw(c: Canvas, w: Float, h: Float, players: List<Player>) {
        line.color = withAlpha(Color.WHITE, 70); line.strokeWidth = 6f
        var y = h * 0.1f; while (y < h * 0.9f) { c.drawLine(w / 2, y, w / 2, y + h * 0.03f, line); y += h * 0.06f }
        drawCenterText(c, txt, scoreL.toString(), w * 0.4f, h * 0.24f, h * 0.15f, withAlpha(Color.rgb(120, 180, 255), 150))
        drawCenterText(c, txt, scoreR.toString(), w * 0.6f, h * 0.24f, h * 0.15f, withAlpha(Color.rgb(255, 130, 130), 150))
        val pw = w * 0.012f
        for (side in 0..1) {
            val x = if (side == 0) w * 0.06f else w * 0.94f
            val col = if (side == 0) Color.rgb(100, 170, 255) else Color.rgb(255, 120, 120)
            paint.color = withAlpha(col, 70); c.drawRoundRect(RectF(x - pw * 2.2f, padY[side] - padH[side] / 2 - 10f, x + pw * 2.2f, padY[side] + padH[side] / 2 + 10f), 24f, 24f, paint)
            paint.color = col; c.drawRoundRect(RectF(x - pw, padY[side] - padH[side] / 2, x + pw, padY[side] + padH[side] / 2), 16f, 16f, paint)
            if (humans[side] == 0) drawCenterText(c, txt, "AI", x + (if (side == 0) w * 0.04f else -w * 0.04f), padY[side] + h * 0.01f, h * 0.03f, withAlpha(Color.WHITE, 150))
        }
        for ((i, t) in trail.withIndex()) { paint.color = withAlpha(Color.WHITE, 12 + i * 8); c.drawCircle(t[0], t[1], h * 0.02f * (0.4f + i / 14f), paint) }
        paint.color = Color.WHITE; c.drawCircle(bx, by, h * 0.025f, paint)
    }

    override fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {
        paint.color = Color.rgb(100, 170, 255); c.drawRoundRect(RectF(cx - s * 0.95f, cy - s * 0.5f, cx - s * 0.75f, cy + s * 0.4f), 10f, 10f, paint)
        paint.color = Color.rgb(255, 120, 120); c.drawRoundRect(RectF(cx + s * 0.75f, cy - s * 0.3f, cx + s * 0.95f, cy + s * 0.6f), 10f, 10f, paint)
        paint.color = Color.WHITE; c.drawCircle(cx, cy, s * 0.18f, paint)
    }
}

// ======================= Red Light, Green Light =======================
class RedLightGame : Game("redlight", "Red Light Green Light", "Run in place to race ahead - freeze when the guard looks at you!") {
    override val hint = "Run on green - freeze on red!"
    override val category = "Party"
    override val tag = "1-4 players - race"
    override val starAt = intArrayOf(40, 70, 100)
    override val color = Color.rgb(240, 90, 90)
    override val bgTop = Color.rgb(22, 34, 22)
    override val bgBottom = Color.rgb(46, 90, 46)
    override val roundMs = 90000L

    private var green = true
    private var switchAt = 0L
    private var graceUntil = 0L
    private val progress = FloatArray(4)
    private val ema = FloatArray(4)
    private val caughtAt = LongArray(4)
    private val prevBody = Array(4) { FloatArray(18) { -1f } }
    private val lastTs = LongArray(4)
    private var winner = -1
    private val idxs = intArrayOf(0, 11, 12, 15, 16, 25, 26, 27, 28)
    private val paint = fp(); private val line = lp(); private val txt = tp()

    override fun status(slot: Int): String = if (joined[slot]) "${(progress[slot] * 100).toInt().coerceAtMost(100)}%" else ""
    override fun onReset(now: Long) {
        green = true; switchAt = 0L; graceUntil = 0L; progress.fill(0f); ema.fill(0f); caughtAt.fill(0L); lastTs.fill(0L); winner = -1
        for (a in prevBody) a.fill(-1f)
    }

    private fun laneY(i: Int, h: Float) = h * (0.4f + 0.12f * i)

    override fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float) {
        if (switchAt == 0L) switchAt = now + 3000L
        if (now >= switchAt) {
            green = !green
            switchAt = now + (if (green) 2400L + Random.nextInt(2400) else 1500L + Random.nextInt(1500))
            if (!green) graceUntil = now + 700L
            Sfx.tick()
        }
        for (p in players) {
            val s = p.slot
            if (!joined[s] || p.ts == lastTs[s]) continue
            val prevTs = lastTs[s]; lastTs[s] = p.ts
            val fd = p.ts - prevTs
            val pb = prevBody[s]
            val okPrev = prevTs != 0L && pb[0] >= 0f
            var moved = 0f
            for ((k, i) in idxs.withIndex()) {
                if (i >= p.n) continue
                val x = p.x(i, w); val y = p.y(i, h)
                if (okPrev) moved += hypot(x - pb[k * 2], y - pb[k * 2 + 1])
                pb[k * 2] = x; pb[k * 2 + 1] = y
            }
            if (!okPrev || fd <= 0L) continue
            val excess = max(0f, moved - h * 0.003f * idxs.size)
            ema[s] = ema[s] * 0.7f + (excess / fd * 1000f) * 0.3f
            if (green) {
                if (progress[s] < 1f) progress[s] += excess / h * 0.045f
                if (progress[s] >= 1f && winner < 0) { winner = s; Sfx.over(); finish() }
            } else if (now > graceUntil && now - caughtAt[s] > 1200L && ema[s] > h * 0.55f) {
                caughtAt[s] = now; progress[s] = max(0f, progress[s] - 0.12f); Sfx.hit()
                Fx.text(p.x(0, w), p.y(0, h) - h * 0.1f, "MOVED!", Color.RED, true); Fx.shake(200f, h * 0.008f)
            }
        }
        for (s in 0 until 4) if (joined[s]) scores[s] = (progress[s].coerceAtMost(1f) * 100).toInt() + (if (winner == s) 30 else 0)
    }

    override fun draw(c: Canvas, w: Float, h: Float, players: List<Player>) {
        val now = GameClock.now()
        if (!green) { paint.color = withAlpha(Color.RED, 36); c.drawRect(0f, 0f, w, h, paint) }
        val x0 = w * 0.08f; val x1 = w * 0.84f
        val slots = (0 until 4).filter { joined[it] }
        for ((idx, s) in slots.withIndex()) {
            val y = laneY(idx, h)
            paint.color = withAlpha(Color.BLACK, 90); c.drawRoundRect(RectF(x0 - 20f, y - h * 0.045f, x1 + 40f, y + h * 0.045f), 30f, 30f, paint)
            line.color = withAlpha(Color.WHITE, 60); line.strokeWidth = 3f
            var dx = x0; while (dx < x1) { c.drawLine(dx, y, dx + 24f, y, line); dx += 48f }
            for (k in 0 until 6) { paint.color = if (k % 2 == 0) Color.WHITE else Color.BLACK; c.drawRect(x1 + 12f, y - h * 0.045f + k * h * 0.015f, x1 + 40f, y - h * 0.045f + (k + 1) * h * 0.015f, paint) }
            val cx = x0 + (x1 - x0) * progress[s].coerceIn(0f, 1f)
            val bounce = if (ema[s] > h * 0.2f) abs(sin(now / 110f)) * h * 0.015f else 0f
            paint.color = PLAYER_COLORS[s]; c.drawCircle(cx, y - bounce, h * 0.038f, paint)
            drawCenterText(c, txt, (s + 1).toString(), cx, y - bounce + h * 0.013f, h * 0.034f, Color.rgb(12, 16, 28))
            if (now - caughtAt[s] < 500L) { line.color = Color.RED; line.strokeWidth = 8f; c.drawCircle(cx, y - bounce, h * 0.06f, line) }
        }
        val gx = w * 0.93f; val gy = h * 0.58f
        paint.color = Color.rgb(50, 56, 78); c.drawRoundRect(RectF(gx - h * 0.07f, gy - h * 0.2f, gx + h * 0.07f, gy + h * 0.2f), 40f, 40f, paint)
        if (green) {
            paint.color = Color.rgb(34, 38, 56); c.drawCircle(gx, gy - h * 0.1f, h * 0.05f, paint)
            line.color = Color.rgb(90, 200, 255); line.strokeWidth = 6f; c.drawLine(gx, gy - h * 0.15f, gx, gy - h * 0.22f, line)
        } else {
            paint.color = withAlpha(Color.RED, 100); c.drawCircle(gx, gy - h * 0.1f, h * 0.075f, paint)
            paint.color = Color.rgb(255, 60, 60); c.drawCircle(gx, gy - h * 0.1f, h * 0.045f, paint)
            paint.color = Color.WHITE; c.drawCircle(gx - h * 0.012f, gy - h * 0.11f, h * 0.012f, paint)
        }
        val msg = if (green) "GREEN LIGHT - GO!" else "RED LIGHT - FREEZE!"
        drawCenterText(c, txt, msg, w / 2, h * 0.2f, h * 0.06f * (1f + 0.04f * sin(now / 150f)), if (green) Color.rgb(110, 240, 150) else Color.rgb(255, 100, 100))
    }

    override fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {
        paint.color = Color.rgb(40, 44, 60); c.drawRoundRect(RectF(cx - s * 0.4f, cy - s * 0.95f, cx + s * 0.4f, cy + s * 0.95f), 20f, 20f, paint)
        paint.color = Color.rgb(255, 70, 70); c.drawCircle(cx, cy - s * 0.5f, s * 0.26f, paint)
        paint.color = Color.rgb(60, 220, 110); c.drawCircle(cx, cy + s * 0.5f, s * 0.26f, paint)
    }
}

// ======================= Tug of War =======================
class TugOfWarGame : Game("tug", "Tug of War", "Pump your arms hard to pull the rope to your side. Teams left vs right, or beat the AI!") {
    override val hint = "Pump your arms to pull!"
    override val category = "Team"
    override val tag = "1-4 players - teams"
    override val starAt = intArrayOf(30, 60, 90)
    override val color = Color.rgb(230, 150, 60)
    override val bgTop = Color.rgb(40, 24, 14)
    override val bgBottom = Color.rgb(120, 76, 36)
    override val roundMs = 60000L

    private var pos = 0f
    private val power = FloatArray(4)
    private val pumpAcc = FloatArray(4)
    private val effort = FloatArray(4)
    private val sideOf = IntArray(4) { -1 }
    private val hands = Hands()
    private val paint = fp(); private val line = lp(); private val txt = tp()
    private val path = Path()

    override fun onReset(now: Long) { pos = 0f; power.fill(0f); pumpAcc.fill(0f); effort.fill(0f); sideOf.fill(-1); hands.reset() }

    override fun resultHeadline(ranked: List<Int>): String? {
        val hs = (0 until 4).filter { joined[it] }
        val win = if (pos < -0.02f) 0 else if (pos > 0.02f) 1 else -1
        if (win < 0) return "Dead heat!"
        if (hs.size == 1) return if (sideOf[hs[0]] == win) "You win!" else "The AI wins!"
        return if (win == 0) "Left team wins!" else "Right team wins!"
    }

    override fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float) {
        val el = now - phaseStart
        val force = FloatArray(2); val human = IntArray(2)
        for (p in players) {
            if (p.n < 13) continue
            sideOf[p.slot] = if ((p.x(11, w) + p.x(12, w)) / 2f < w / 2f) 0 else 1
        }
        hands.each(players, w, h) { s, _, hy, _, py, _ -> pumpAcc[s] += abs(hy - py) }
        for (s in 0 until 4) {
            if (!joined[s]) continue
            val inst = pumpAcc[s] / max(1L, dt) * 1000f / h
            pumpAcc[s] = 0f
            power[s] += (inst - power[s]) * min(1f, dt / 200f)
            val cn = (power[s] / 2.4f).coerceIn(0f, 1.2f)
            val side = sideOf[s]
            if (side >= 0 && players.any { it.slot == s }) { force[side] += cn; human[side]++ }
            effort[s] += cn * dt / 1000f
            scores[s] = (effort[s] * 6f).toInt()
        }
        val ai = 0.45f + min(0.5f, el / 120000f)
        for (side in 0..1) if (human[side] == 0) force[side] += ai
        pos = (pos + (force[1] - force[0]) * 0.00018f * dt).coerceIn(-1f, 1f)
        if (pos <= -1f || pos >= 1f) { Sfx.over(); finish() }
    }

    override fun draw(c: Canvas, w: Float, h: Float, players: List<Player>) {
        val now = GameClock.now()
        paint.color = withAlpha(Color.rgb(90, 150, 255), 50); c.drawRect(0f, 0f, w * 0.5f, h, paint)
        paint.color = withAlpha(Color.rgb(255, 110, 110), 50); c.drawRect(w * 0.5f, 0f, w, h, paint)
        drawCenterText(c, txt, "LEFT TEAM", w * 0.22f, h * 0.2f, h * 0.045f, Color.rgb(140, 190, 255))
        drawCenterText(c, txt, "RIGHT TEAM", w * 0.78f, h * 0.2f, h * 0.045f, Color.rgb(255, 150, 150))
        line.color = withAlpha(Color.WHITE, 90); line.strokeWidth = 4f; c.drawLine(w / 2, h * 0.3f, w / 2, h * 0.7f, line)
        val fx = w * (0.5f + 0.46f * pos)
        path.reset(); path.moveTo(w * 0.03f, h * 0.5f)
        path.quadTo(w * 0.25f, h * 0.5f + h * 0.03f + sin(now / 130f) * h * 0.004f, fx, h * 0.5f)
        path.quadTo(w * 0.75f, h * 0.5f + h * 0.03f + sin(now / 130f + 2f) * h * 0.004f, w * 0.97f, h * 0.5f)
        line.color = Color.rgb(210, 170, 110); line.strokeWidth = 14f; c.drawPath(path, line)
        paint.color = Color.rgb(255, 235, 120); c.drawCircle(fx, h * 0.5f, h * 0.03f, paint)
        path.reset(); path.moveTo(fx, h * 0.5f - h * 0.03f); path.lineTo(fx, h * 0.5f - h * 0.12f); path.lineTo(fx + h * 0.07f, h * 0.5f - h * 0.095f); path.lineTo(fx, h * 0.5f - h * 0.07f); path.close()
        paint.color = Color.rgb(255, 80, 80); c.drawPath(path, paint)
        for (s in 0 until 4) if (joined[s]) {
            val pr = pillRect(s, w, h)
            val bar = RectF(pr.left, pr.top - h * 0.04f, pr.right, pr.top - h * 0.012f)
            paint.color = withAlpha(Color.BLACK, 120); c.drawRoundRect(bar, 12f, 12f, paint)
            paint.color = PLAYER_COLORS[s]; c.drawRoundRect(RectF(bar.left, bar.top, bar.left + bar.width() * (power[s] / 2.4f).coerceIn(0f, 1f), bar.bottom), 12f, 12f, paint)
        }
    }

    override fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {
        line.color = Color.rgb(210, 170, 110); line.strokeWidth = s * 0.12f; c.drawLine(cx - s * 0.95f, cy, cx + s * 0.95f, cy, line)
        paint.color = Color.rgb(255, 80, 80); c.drawCircle(cx + s * 0.2f, cy, s * 0.2f, paint)
        paint.color = Color.rgb(100, 170, 255); c.drawCircle(cx - s * 0.8f, cy, s * 0.25f, paint)
        paint.color = Color.rgb(255, 120, 120); c.drawCircle(cx + s * 0.85f, cy, s * 0.25f, paint)
    }
}

// ======================= Math Rush (maths + spelling) =======================
class MathRushGame : Game("mathrush", "Math Rush", "Punch the bubble with the right answer. Maths and missing letters!") {
    override val hint = "Pop the right answer!"
    override val category = "Brain"
    override val tag = "1-4 players - race"
    override val starAt = intArrayOf(15, 30, 50)
    override val color = Color.rgb(70, 200, 200)
    override val bgTop = Color.rgb(8, 40, 60)
    override val bgBottom = Color.rgb(20, 110, 140)
    override val roundMs = 60000L

    private var qText = ""
    private val opts = Array(4) { "" }
    private val alive = BooleanArray(4)
    private var correct = 0
    private var qStart = 0L
    private var nextAt = 0L
    private var qNo = 0
    private val hands = Hands()
    private val words = arrayOf("APPLE", "MANGO", "TIGER", "ZEBRA", "ROBOT", "PIZZA", "CLOUD", "RIVER", "TRAIN", "HOUSE", "SMILE", "PLANT", "WATER", "MUSIC", "DANCE",
        "HEART", "EARTH", "CHAIR", "BREAD", "SUGAR", "LEMON", "PANDA", "WHALE", "JUICE", "CANDY", "DREAM", "OCEAN", "SPACE", "BEACH", "ELEPHANT", "BANANA", "ORANGE", "GARDEN", "ROCKET")
    private val bubbleCols = intArrayOf(Color.rgb(255, 120, 120), Color.rgb(255, 200, 80), Color.rgb(110, 220, 140), Color.rgb(130, 160, 255))
    private val paint = fp(); private val line = lp(); private val txt = tp()

    override fun onReset(now: Long) { qText = ""; qNo = 0; nextAt = 0L; hands.reset() }

    private fun newQuestion(now: Long) {
        qNo++
        if (qNo % 3 == 0) {
            val word = words[Random.nextInt(words.size)]
            val miss = Random.nextInt(word.length)
            val ans = word[miss]
            qText = "Missing letter:   " + word.mapIndexed { i, ch -> if (i == miss) '_' else ch }.joinToString(" ")
            val set = LinkedHashSet<Char>(); set.add(ans)
            while (set.size < 4) set.add('A' + Random.nextInt(26))
            val shuffled = set.shuffled()
            for (i in 0 until 4) { opts[i] = shuffled[i].toString(); if (shuffled[i] == ans) correct = i }
        } else {
            val a: Int; val b: Int; val ans: Int; val sym: String
            when (Random.nextInt(3)) {
                0 -> { a = 2 + Random.nextInt(19); b = 2 + Random.nextInt(19); ans = a + b; sym = "+" }
                1 -> { a = 10 + Random.nextInt(20); b = 2 + Random.nextInt(a - 4); ans = a - b; sym = "-" }
                else -> { a = 2 + Random.nextInt(8); b = 2 + Random.nextInt(8); ans = a * b; sym = "x" }
            }
            qText = "$a $sym $b = ?"
            val set = LinkedHashSet<Int>(); set.add(ans)
            while (set.size < 4) { val v = ans + (1 + Random.nextInt(8)) * (if (Random.nextBoolean()) 1 else -1); if (v >= 0) set.add(v) }
            val shuffled = set.shuffled()
            for (i in 0 until 4) { opts[i] = shuffled[i].toString(); if (shuffled[i] == ans) correct = i }
        }
        alive.fill(true); qStart = now; nextAt = 0L
    }

    private fun bx(i: Int, w: Float) = w * (0.16f + 0.227f * i)
    private fun by(i: Int, h: Float, now: Long) = h * 0.64f + sin(now / 700f + i * 1.7f) * h * 0.05f

    override fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float) {
        if (qText.isEmpty()) newQuestion(now)
        if (nextAt != 0L) { if (now >= nextAt) newQuestion(now); return }
        if (now - qStart > 12000L) { Fx.text(w / 2f, h * 0.45f, "Time!", Color.rgb(255, 200, 90), true); nextAt = now + 500L; return }
        val r = h * 0.085f
        hands.each(players, w, h) { s, hx, hy, px, py, speed ->
            if (nextAt == 0L && speed >= h * 0.0003f) {
                for (i in 0 until 4) {
                    if (!alive[i]) continue
                    val x = bx(i, w); val y = by(i, h, now)
                    if (segDist(x, y, px, py, hx, hy) < r * 1.1f) {
                        alive[i] = false
                        if (i == correct) {
                            val pts = if (now - qStart < 4000L) 3 else 2
                            scores[s] += pts; Sfx.coin(); Fx.burst(x, y, bubbleCols[i], 18, 0.5f, h * 0.009f); Fx.text(x, y - r, "+$pts", PLAYER_COLORS[s], true)
                            nextAt = now + 600L
                        } else {
                            scores[s] = max(0, scores[s] - 1); Sfx.hit(); Fx.burst(x, y, Color.GRAY, 10, 0.4f, h * 0.007f); Fx.text(x, y - r, "-1", Color.RED)
                        }
                        break
                    }
                }
            }
        }
    }

    override fun draw(c: Canvas, w: Float, h: Float, players: List<Player>) {
        if (qText.isEmpty()) return
        val now = GameClock.now()
        val card = RectF(w * 0.18f, h * 0.12f, w * 0.82f, h * 0.32f)
        paint.color = withAlpha(Color.rgb(6, 12, 30), 190); c.drawRoundRect(card, 34f, 34f, paint)
        drawCenterText(c, txt, qText, w / 2, card.centerY() + h * 0.03f, h * 0.085f, Color.WHITE)
        val frac = (1f - (now - qStart) / 12000f).coerceIn(0f, 1f)
        paint.color = withAlpha(Color.WHITE, 60); c.drawRoundRect(RectF(w * 0.18f, h * 0.335f, w * 0.82f, h * 0.35f), 10f, 10f, paint)
        paint.color = if (frac < 0.25f) Color.rgb(255, 90, 90) else Color.rgb(120, 230, 255)
        c.drawRoundRect(RectF(w * 0.18f, h * 0.335f, w * 0.18f + w * 0.64f * frac, h * 0.35f), 10f, 10f, paint)
        val r = h * 0.085f
        for (i in 0 until 4) {
            if (!alive[i]) continue
            val x = bx(i, w); val y = by(i, h, now)
            paint.color = withAlpha(bubbleCols[i], 70); c.drawCircle(x, y, r * 1.3f, paint)
            paint.color = withAlpha(bubbleCols[i], 220); c.drawCircle(x, y, r, paint)
            paint.color = withAlpha(Color.WHITE, 110); c.drawCircle(x - r * 0.35f, y - r * 0.38f, r * 0.22f, paint)
            drawCenterText(c, txt, opts[i], x, y + r * 0.3f, if (opts[i].length > 2) r * 0.8f else r * 1.05f, Color.rgb(20, 24, 44))
        }
    }

    override fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {
        paint.color = Color.rgb(110, 220, 140); c.drawCircle(cx - s * 0.45f, cy + s * 0.2f, s * 0.5f, paint)
        paint.color = Color.rgb(255, 200, 80); c.drawCircle(cx + s * 0.5f, cy - s * 0.1f, s * 0.42f, paint)
        drawCenterText(c, txt, "7x4", cx - s * 0.45f, cy + s * 0.38f, s * 0.38f, Color.rgb(20, 24, 44))
    }
}

// ======================= Star Tracer =======================
class ConstellationGame : Game("constellation", "Star Tracer", "Touch the glowing dots in order to draw the shape. Be the fastest!") {
    override val hint = "Touch the dots 1, 2, 3..."
    override val category = "Brain"
    override val tag = "1-4 players - race"
    override val starAt = intArrayOf(20, 35, 50)
    override val color = Color.rgb(150, 120, 255)
    override val bgTop = Color.rgb(8, 8, 36)
    override val bgBottom = Color.rgb(46, 26, 96)
    override val roundMs = 0L

    private val shapes = arrayOf(
        Pair("STAR", floatArrayOf(0.5f, 0.06f, 0.62f, 0.38f, 0.95f, 0.38f, 0.68f, 0.58f, 0.78f, 0.92f, 0.5f, 0.71f, 0.22f, 0.92f, 0.32f, 0.58f, 0.05f, 0.38f, 0.38f, 0.38f)),
        Pair("HOUSE", floatArrayOf(0.2f, 0.92f, 0.2f, 0.5f, 0.5f, 0.1f, 0.8f, 0.5f, 0.8f, 0.92f)),
        Pair("HEART", floatArrayOf(0.5f, 0.92f, 0.14f, 0.52f, 0.18f, 0.24f, 0.36f, 0.14f, 0.5f, 0.3f, 0.64f, 0.14f, 0.82f, 0.24f, 0.86f, 0.52f)),
        Pair("ZIGZAG", floatArrayOf(0.08f, 0.8f, 0.28f, 0.25f, 0.5f, 0.8f, 0.72f, 0.25f, 0.92f, 0.8f)),
        Pair("DIAMOND", floatArrayOf(0.5f, 0.06f, 0.88f, 0.5f, 0.5f, 0.94f, 0.12f, 0.5f)))
    private var round = 0
    private var roundStart = 0L
    private var revealUntil = 0L
    private var order = 0
    private val prog = IntArray(4)
    private val paint = fp(); private val line = lp(); private val txt = tp()

    override fun onReset(now: Long) { round = 0; roundStart = 0L; revealUntil = 0L; order = 0; prog.fill(0) }

    private fun dx(pts: FloatArray, i: Int, w: Float) = w * (0.2f + 0.6f * pts[i * 2])
    private fun dy(pts: FloatArray, i: Int, h: Float) = h * (0.2f + 0.62f * pts[i * 2 + 1])

    override fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float) {
        if (roundStart == 0L) roundStart = now
        val pts = shapes[round].second; val n = pts.size / 2
        if (revealUntil != 0L) {
            if (now >= revealUntil) {
                round++
                if (round >= shapes.size) { finish(); return }
                roundStart = now; revealUntil = 0L; order = 0; prog.fill(0)
            }
            return
        }
        val r = h * 0.055f
        for (p in players) {
            val s = p.slot
            if (!joined[s] || prog[s] >= n) continue
            val tx = dx(pts, prog[s], w); val ty = dy(pts, prog[s], h)
            for (i in HND) {
                if (i < p.n && hypot(p.x(i, w) - tx, p.y(i, h) - ty) < r) {
                    prog[s]++; scores[s]++; Sfx.pop(); Fx.burst(tx, ty, PLAYER_COLORS[s], 8, 0.35f, h * 0.007f)
                    if (prog[s] >= n) {
                        val bonus = intArrayOf(5, 3, 2, 1)[min(order, 3)]; order++
                        scores[s] += bonus; Sfx.coin(); Fx.text(tx, ty - r * 1.5f, "+$bonus", PLAYER_COLORS[s], true)
                    }
                    break
                }
            }
        }
        val active = (0 until 4).filter { joined[it] }
        if ((active.isNotEmpty() && active.all { prog[it] >= n }) || now - roundStart > 28000L) { revealUntil = now + 1800L; Sfx.over() }
    }

    override fun draw(c: Canvas, w: Float, h: Float, players: List<Player>) {
        val now = GameClock.now()
        val pts = shapes[round].second; val n = pts.size / 2
        val r = h * 0.055f
        for (s in 0 until 4) if (joined[s]) {
            line.color = withAlpha(PLAYER_COLORS[s], 190); line.strokeWidth = 12f - s * 2f
            for (k in 0 until min(prog[s], n) - 1) c.drawLine(dx(pts, k, w), dy(pts, k, h), dx(pts, k + 1, w), dy(pts, k + 1, h), line)
            if (revealUntil != 0L && prog[s] >= n) c.drawLine(dx(pts, n - 1, w), dy(pts, n - 1, h), dx(pts, 0, w), dy(pts, 0, h), line)
        }
        for (i in 0 until n) {
            val x = dx(pts, i, w); val y = dy(pts, i, h)
            paint.color = withAlpha(Color.rgb(200, 190, 255), 60); c.drawCircle(x, y, r * 1.5f * (1f + 0.06f * sin(now / 250f + i)), paint)
            paint.color = Color.rgb(24, 22, 70); c.drawCircle(x, y, r, paint)
            line.color = Color.rgb(210, 200, 255); line.strokeWidth = 4f; c.drawCircle(x, y, r, line)
            drawCenterText(c, txt, (i + 1).toString(), x, y + r * 0.35f, r * 1.0f, Color.WHITE)
        }
        for (s in 0 until 4) if (joined[s] && prog[s] < n) {
            line.color = PLAYER_COLORS[s]; line.strokeWidth = 7f
            c.drawCircle(dx(pts, prog[s], w), dy(pts, prog[s], h), r * (1.15f + 0.14f * s), line)
        }
        drawCenterText(c, txt, "Shape ${round + 1} / ${shapes.size}", w / 2, h * 0.1f, h * 0.032f, withAlpha(Color.WHITE, 200))
        if (revealUntil != 0L) drawCenterText(c, txt, "It's a ${shapes[round].first}!", w / 2, h * 0.17f, h * 0.075f, Color.rgb(255, 235, 120))
    }

    override fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {
        val p = floatArrayOf(0f, -0.8f, 0.3f, -0.1f, 0.9f, -0.1f, 0.4f, 0.3f, 0.6f, 0.9f, 0f, 0.5f, -0.6f, 0.9f, -0.4f, 0.3f, -0.9f, -0.1f, -0.3f, -0.1f)
        line.color = withAlpha(Color.WHITE, 170); line.strokeWidth = s * 0.06f
        for (k in 0 until 9) c.drawLine(cx + p[k * 2] * s, cy + p[k * 2 + 1] * s, cx + p[k * 2 + 2] * s, cy + p[k * 2 + 3] * s, line)
        paint.color = Color.rgb(255, 235, 120)
        for (k in 0 until 10) c.drawCircle(cx + p[k * 2] * s, cy + p[k * 2 + 1] * s, s * 0.1f, paint)
    }
}

// ======================= Beat Punch (rhythm boxing with the drum kit samples) =======================
class BeatPunchGame : Game("beatpunch", "Beat Punch", "Punch the pads in time with the falling beats. Build a combo!") {
    override val hint = "Punch the pad when the beat lands"
    override val category = "Fitness"
    override val tag = "1-4 players - rhythm"
    override val starAt = intArrayOf(60, 150, 300)
    override val color = Color.rgb(255, 90, 120)
    override val bgTop = Color.rgb(30, 8, 36)
    override val bgBottom = Color.rgb(120, 30, 80)
    override val roundMs = 60000L

    private class Note(val zone: Int, val hitAt: Long) { var hit = false; var missed = false; var ticked = false }
    private val notes = ArrayList<Note>()
    private var nextBeat = 0L
    private var beatNo = 0
    private var combo = 0
    private var lastZone = -1
    private val hands = Hands()
    private val lastHit = LongArray(4)
    private val pulse = LongArray(4)
    private val zoneX = floatArrayOf(0.2f, 0.4f, 0.6f, 0.8f)
    private val sample = intArrayOf(21, 22, 26, 28)
    private val zoneCols = intArrayOf(Color.rgb(255, 90, 90), Color.rgb(255, 205, 80), Color.rgb(90, 160, 255), Color.rgb(100, 230, 140))
    private val zoneNames = arrayOf("KICK", "SNARE", "TOM", "CRASH")
    private val lead = 1800L
    private val paint = fp(); private val line = lp(); private val txt = tp()

    override fun onReset(now: Long) {
        Sfx.loadInstruments()
        notes.clear(); nextBeat = 0L; beatNo = 0; combo = 0; lastZone = -1; hands.reset(); pulse.fill(0L); lastHit.fill(0L)
    }

    override fun update(now: Long, dt: Long, players: List<Player>, w: Float, h: Float) {
        val el = now - phaseStart
        val bpm = 100f + min(35f, el / 1500f)
        val beatMs = (60000f / bpm).toLong()
        if (nextBeat == 0L) nextBeat = now + lead
        while (nextBeat <= now + lead) {
            var z = Random.nextInt(4); if (z == lastZone) z = (z + 1 + Random.nextInt(3)) % 4
            lastZone = z
            notes.add(Note(z, nextBeat))
            if (beatNo % 8 == 7) notes.add(Note((z + 2) % 4, nextBeat))
            beatNo++; nextBeat += beatMs
        }
        val zy = h * 0.68f; val zr = h * 0.095f
        val iter = notes.iterator()
        while (iter.hasNext()) {
            val n = iter.next()
            if (!n.ticked && now >= n.hitAt) { n.ticked = true; Sfx.playInst(23, 0.3f) }
            if (!n.hit && !n.missed && now > n.hitAt + 260L) { n.missed = true; combo = 0; Fx.text(w * zoneX[n.zone], zy - zr * 1.5f, "MISS", Color.GRAY) }
            if (now > n.hitAt + 700L) iter.remove()
        }
        hands.each(players, w, h) { s, hx, hy, _, _, speed ->
            if (speed >= h * 0.0004f) {
                for (z in 0 until 4) {
                    val zx = w * zoneX[z]
                    if (hypot(hx - zx, hy - zy) < zr && now - lastHit[z] > 100L) {
                        lastHit[z] = now; pulse[z] = now
                        Sfx.playInst(sample[z], 0.9f)
                        val tgt = notes.filter { it.zone == z && !it.hit && !it.missed && abs(now - it.hitAt) <= 260L }.minByOrNull { abs(now - it.hitAt) }
                        if (tgt != null) {
                            tgt.hit = true
                            val dm = abs(now - tgt.hitAt)
                            val pts = if (dm <= 90L) 3 else if (dm <= 170L) 2 else 1
                            combo++
                            scores[s] += pts * (1 + min(3, combo / 8))
                            Fx.text(zx, zy - zr * 1.5f, if (pts == 3) "PERFECT" else if (pts == 2) "GOOD" else "OK", PLAYER_COLORS[s], pts == 3)
                            Fx.burst(zx, zy, zoneCols[z], 10, 0.4f, h * 0.008f)
                        }
                    }
                }
            }
        }
    }

    override fun draw(c: Canvas, w: Float, h: Float, players: List<Player>) {
        val now = GameClock.now()
        val zy = h * 0.68f; val zr = h * 0.095f
        for (z in 0 until 4) {
            val zx = w * zoneX[z]
            line.color = withAlpha(zoneCols[z], 60); line.strokeWidth = 2f; c.drawLine(zx, h * 0.12f, zx, zy - zr, line)
            val pu = max(0f, 1f - (now - pulse[z]) / 200f)
            paint.color = withAlpha(zoneCols[z], (70 + 120 * pu).toInt()); c.drawCircle(zx, zy, zr * (1f + 0.15f * pu), paint)
            line.color = zoneCols[z]; line.strokeWidth = 8f; c.drawCircle(zx, zy, zr, line)
            drawCenterText(c, txt, zoneNames[z], zx, zy + zr * 1.7f, h * 0.026f, withAlpha(Color.WHITE, 200))
        }
        for (n in notes) {
            if (n.hit) continue
            val k = (1f - (n.hitAt - now).toFloat() / lead).coerceIn(0f, 1.2f)
            val y = h * 0.12f + (zy - h * 0.12f) * k
            paint.color = withAlpha(zoneCols[n.zone], if (n.missed) 60 else 255); c.drawCircle(w * zoneX[n.zone], y, zr * 0.62f, paint)
            paint.color = withAlpha(Color.WHITE, if (n.missed) 30 else 130); c.drawCircle(w * zoneX[n.zone] - zr * 0.18f, y - zr * 0.2f, zr * 0.16f, paint)
        }
        if (combo >= 2) drawCenterText(c, txt, "$combo COMBO", w / 2, h * 0.14f, h * 0.06f * (1f + min(0.4f, combo / 60f)), Color.rgb(255, 235, 120))
    }

    override fun drawIcon(c: Canvas, cx: Float, cy: Float, s: Float) {
        for (k in 0 until 4) {
            paint.color = zoneCols[k]; c.drawCircle(cx + (k - 1.5f) * s * 0.5f, cy + s * 0.35f, s * 0.22f, paint)
            c.drawCircle(cx + (k - 1.5f) * s * 0.5f, cy - s * 0.4f + k * s * 0.18f, s * 0.14f, paint)
        }
    }
}
