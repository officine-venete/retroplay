package com.retroplay.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Analizzatore di spettro a barre con picchi, alimentato dall'FFT di android.media.audiofx.Visualizer. */
class SpectrumView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val bars = 16
    private val levels = FloatArray(bars)
    private val peaks = FloatArray(bars)
    private val barPaint = Paint()
    private val peakPaint = Paint().apply { color = 0xFFC9C9D6.toInt() }
    private val dimPaint = Paint().apply { color = 0xFF0A5A2A.toInt() }

    /** false = visualizzatore spento (tocco sul display per cambiare). */
    var showBars = true
        set(v) { field = v; invalidate() }

    /** Indica se il visualizzatore ha i dati (permesso concesso). */
    var available = false
        set(v) { field = v; invalidate() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        barPaint.shader = LinearGradient(
            0f, h.toFloat(), 0f, 0f,
            intArrayOf(0xFF00B84A.toInt(), 0xFFD8D000.toInt(), 0xFFFF3020.toInt()),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
    }

    fun setFft(fft: ByteArray) {
        val bins = fft.size / 2
        if (bins < 4) return
        for (i in 0 until bars) {
            val a = max(1, (bins * (i.toFloat() / bars).pow(1.8f)).toInt())
            val b = min(bins, max(a + 1, (bins * ((i + 1f) / bars).pow(1.8f)).toInt()))
            var m = 0f
            for (k in a until b) {
                val re = fft[2 * k].toFloat()
                val im = fft[2 * k + 1].toFloat()
                m = max(m, hypot(re, im))
            }
            val v = (20f * log10(m + 1f) / 45f).coerceIn(0f, 1f)
            levels[i] = max(v, levels[i] * 0.8f)
        }
        postInvalidateOnAnimation()
    }

    fun silence() {
        levels.fill(0f)
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val bw = w / bars
        if (!showBars) return
        if (!available) {
            // linea piatta: tocca il display per abilitare il visualizzatore
            canvas.drawRect(0f, h - 2f, w, h, dimPaint)
            return
        }
        var moving = false
        for (i in 0 until bars) {
            val bh = levels[i] * h
            canvas.drawRect(i * bw + 1, h - bh, (i + 1) * bw - 1, h, barPaint)
            peaks[i] = max(bh, peaks[i] - 0.8f)
            canvas.drawRect(i * bw + 1, h - peaks[i] - 2f, (i + 1) * bw - 1, h - peaks[i] - 1f, peakPaint)
            if (peaks[i] > 0.5f) moving = true
        }
        if (moving) postInvalidateOnAnimation()
    }
}
