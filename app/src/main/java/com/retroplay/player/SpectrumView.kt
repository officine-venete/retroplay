package com.retroplay.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Visualizzatore con 7 stili (tocco per cambiare):
 * LED, NEON, SPECCHIO, ONDA, MONTAGNE, PARTICELLE, SPENTO.
 * Dati da android.media.audiofx.Visualizer (FFT e forma d'onda).
 */
class SpectrumView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    companion object {
        val STYLES = arrayOf("LED", "NEON", "SPECCHIO", "ONDA", "MONTAGNE", "PARTICELLE", "SPENTO")
        private const val BINS = 48
    }

    var visStyle = 0
        set(v) { field = v.coerceIn(0, STYLES.size - 1); particles.clear(); invalidate() }

    /** true quando il permesso audio è concesso e arrivano i dati. */
    var available = false
        set(v) { field = v; invalidate() }

    private val target = FloatArray(BINS)
    private val level = FloatArray(BINS)
    private val peaks = FloatArray(BINS)
    private val smooth = FloatArray(BINS)
    private var wave: ByteArray? = null
    private var hue = 140f
    private var labelUntil = 0L
    private val dp = resources.displayMetrics.density

    private class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val color: Int, val r: Float)
    private val particles = ArrayList<Particle>()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2BF07A.toInt(); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val rect = RectF()
    private val path = Path()

    init {
        // Il bagliore (ombra colorata) richiede il disegno software su Android 8–9
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        labelPaint.textSize = 12f * dp
    }

    fun nextStyle() {
        visStyle = (visStyle + 1) % STYLES.size
        labelUntil = SystemClock.uptimeMillis() + 1500
        invalidate()
    }

    fun setFft(fft: ByteArray) {
        val bins = fft.size / 2
        if (bins < 4) return
        for (i in 0 until BINS) {
            val a = max(1, (bins * (i.toFloat() / BINS).pow(1.8f)).toInt())
            val b = min(bins, max(a + 1, (bins * ((i + 1f) / BINS).pow(1.8f)).toInt()))
            var m = 0f
            for (k in a until b) m = max(m, hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat()))
            val v = (20f * log10(m + 1f) / 45f).coerceIn(0f, 1f)
            target[i] = max(v, target[i] * 0.8f)
            level[i] = target[i]
        }
        postInvalidateOnAnimation()
    }

    fun setWave(w: ByteArray) {
        wave = w.copyOf()
        postInvalidateOnAnimation()
    }

    fun silence() {
        target.fill(0f)
        level.fill(0f)
        wave = null
        postInvalidateOnAnimation()
    }

    /** Valore della barra i su n: il massimo delle bande che raccoglie. */
    private fun band(i: Int, n: Int): Float {
        val a = i * BINS / n
        val b = max(a + 1, (i + 1) * BINS / n).coerceAtMost(BINS)
        var m = 0f
        for (k in a until b) m = max(m, level[k])
        return m
    }

    private fun hsv(h: Float, s: Float = 1f, v: Float = 1f, a: Int = 255) =
        Color.HSVToColor(a, floatArrayOf(((h % 360f) + 360f) % 360f, s, v))

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        var moving = false
        for (i in 0 until BINS) {
            level[i] = target[i]
            if (level[i] > 0.005f) moving = true
        }
        hue = (hue + 0.6f) % 360f

        if (!available) {
            fill.shader = null; fill.color = 0xFF11602F.toInt(); fill.clearShadowLayer()
            canvas.drawRect(0f, h - 2 * dp, w, h, fill)
        } else when (visStyle) {
            0 -> drawLed(canvas, w, h)
            1 -> drawNeon(canvas, w, h)
            2 -> drawMirror(canvas, w, h)
            3 -> drawWave(canvas, w, h)
            4 -> drawMountains(canvas, w, h)
            5 -> moving = drawParticles(canvas, w, h) || moving
        }

        if (SystemClock.uptimeMillis() < labelUntil) {
            val t = STYLES[visStyle]
            val tw = labelPaint.measureText(t)
            fill.shader = null; fill.clearShadowLayer(); fill.color = Color.BLACK
            canvas.drawRect(w - tw - 14 * dp, 0f, w, 18 * dp, fill)
            canvas.drawText(t, w - tw - 7 * dp, 13 * dp, labelPaint)
            moving = true
        }
        if (moving || peaks.any { it > 0.5f }) postInvalidateOnAnimation()
    }

    // 0 · LED a blocchi, colori pieni
    private fun drawLed(c: Canvas, w: Float, h: Float) {
        val n = 16
        val bw = w / n
        val seg = 4 * dp
        val gap = 2 * dp
        fill.shader = null; fill.clearShadowLayer()
        for (i in 0 until n) {
            val bh = band(i, n) * h
            val blocks = (bh / (seg + gap)).toInt()
            for (k in 0 until blocks) {
                val y = h - (k + 1) * (seg + gap) + gap
                val f = (h - y) / h
                fill.color = when {
                    f > 0.85f -> 0xFFFF3020.toInt()
                    f > 0.6f -> 0xFFE8D000.toInt()
                    else -> 0xFF00C850.toInt()
                }
                c.drawRect(i * bw + 2 * dp, y, (i + 1) * bw - 2 * dp, y + seg, fill)
            }
            peaks[i] = max(bh, peaks[i] - 0.8f)
            if (peaks[i] > dp) {
                fill.color = 0xFFD4D4DE.toInt()
                c.drawRect(i * bw + 2 * dp, h - peaks[i] - 2 * dp, (i + 1) * bw - 2 * dp, h - peaks[i], fill)
            }
        }
    }

    // 1 · Neon: barre arrotondate con sfumatura e bagliore
    private fun drawNeon(c: Canvas, w: Float, h: Float) {
        val n = 32
        val bw = w / n
        for (i in 0 until n) {
            val bh = max(2 * dp, band(i, n) * h * 0.92f)
            val c1 = hsv(hue + i * 6, 0.8f, 1f)
            val c2 = hsv(hue + i * 6 + 60, 1f, 1f)
            fill.shader = LinearGradient(0f, h, 0f, h - bh, c2, c1, Shader.TileMode.CLAMP)
            fill.setShadowLayer(8 * dp, 0f, 0f, c1)
            val x0 = i * bw + bw * 0.2f
            rect.set(x0, h - bh, x0 + bw * 0.6f, h)
            c.drawRoundRect(rect, bw * 0.3f, bw * 0.3f, fill)
        }
        fill.shader = null; fill.clearShadowLayer()
    }

    // 2 · Specchio: barre che crescono dal centro
    private fun drawMirror(c: Canvas, w: Float, h: Float) {
        val n = 40
        val bw = w / n
        val mid = h / 2
        fill.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFFFF3CAC.toInt(), 0xFF784BA0.toInt(), 0xFF2B86C5.toInt()), null, Shader.TileMode.CLAMP)
        fill.setShadowLayer(6 * dp, 0f, 0f, 0xFFB04BFF.toInt())
        for (i in 0 until n) {
            val bh = max(dp, band(i, n) * mid * 0.95f)
            c.drawRect(i * bw + dp * 0.5f, mid - bh, (i + 1) * bw - dp * 0.5f, mid + bh, fill)
        }
        fill.shader = null; fill.clearShadowLayer()
        fill.color = 0x59FFFFFF
        c.drawRect(0f, mid, w, mid + 1, fill)
    }

    // 3 · Onda: oscilloscopio luminoso
    private fun drawWave(c: Canvas, w: Float, h: Float) {
        val data = wave
        path.reset()
        if (data == null || data.isEmpty()) {
            path.moveTo(0f, h / 2); path.lineTo(w, h / 2)
        } else {
            for (i in data.indices) {
                val v = (data[i].toInt() and 0xFF) / 255f
                val x = i * w / (data.size - 1)
                val y = v * h
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
        }
        stroke.strokeWidth = 2 * dp
        stroke.shader = LinearGradient(0f, 0f, 0f, h, 0xFF00FFC8.toInt(), 0xFF00A2FF.toInt(), Shader.TileMode.CLAMP)
        stroke.setShadowLayer(8 * dp, 0f, 0f, 0xFF00FFC8.toInt())
        c.drawPath(path, stroke)
        stroke.shader = null; stroke.clearShadowLayer()
    }

    // 4 · Montagne: curva morbida riempita
    private fun drawMountains(c: Canvas, w: Float, h: Float) {
        val n = BINS
        for (i in 0 until n) smooth[i] = smooth[i] * 0.6f + level[i] * 0.4f
        fun px(i: Int) = i * w / (n - 1)
        fun py(i: Int) = h - smooth[i] * h * 0.92f - 1
        path.reset()
        path.moveTo(0f, h)
        path.lineTo(px(0), py(0))
        for (i in 1 until n) {
            val mx = (px(i - 1) + px(i)) / 2
            path.cubicTo(mx, py(i - 1), mx, py(i), px(i), py(i))
        }
        val ridge = Path(path)
        path.lineTo(w, h); path.close()
        fill.shader = LinearGradient(0f, 0f, 0f, h,
            intArrayOf(0xE6FFAA00.toInt(), 0x8CFF3C5A.toInt(), 0x265A008C), null, Shader.TileMode.CLAMP)
        fill.clearShadowLayer()
        c.drawPath(path, fill)
        fill.shader = null
        stroke.strokeWidth = 2 * dp
        stroke.color = 0xFFFFD36B.toInt()
        stroke.setShadowLayer(6 * dp, 0f, 0f, 0xFFFFB000.toInt())
        c.drawPath(ridge, stroke)
        stroke.clearShadowLayer()
    }

    // 5 · Particelle: scintille dalle frequenze più forti
    private fun drawParticles(c: Canvas, w: Float, h: Float): Boolean {
        val n = 24
        val bw = w / n
        fill.shader = null; fill.clearShadowLayer()
        for (i in 0 until n) {
            val x = band(i, n)
            fill.color = hsv(hue + i * 12, 1f, 0.9f, (40 + x * 150).toInt())
            c.drawRect(i * bw + dp, h - x * h * 0.35f, (i + 1) * bw - dp, h, fill)
            if (x > 0.35f && Random.nextFloat() < x * 0.35f && particles.size < 300) {
                particles.add(Particle(i * bw + bw / 2 + (Random.nextFloat() - 0.5f) * bw, h,
                    (Random.nextFloat() - 0.5f) * 0.8f * dp, -(1f + x * 4f) * dp, 1f,
                    hsv(hue + i * 12, 0.75f, 1f), (1f + x * 2.5f) * dp))
            }
        }
        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.x += p.vx; p.y += p.vy; p.vy += 0.03f * dp; p.life -= 0.015f
            if (p.life <= 0f || p.y < -5 * dp) { it.remove(); continue }
            fill.color = p.color
            fill.alpha = (p.life * 255).toInt().coerceIn(0, 255)
            fill.setShadowLayer(5 * dp, 0f, 0f, p.color)
            c.drawCircle(p.x, p.y, p.r, fill)
        }
        fill.clearShadowLayer(); fill.alpha = 255
        return particles.isNotEmpty()
    }
}
