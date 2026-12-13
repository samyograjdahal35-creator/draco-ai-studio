package com.draco.studio

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.sin
import kotlin.random.Random

val ALL_EFFECTS = listOf(
    "rain", "dust", "grain", "vignette", "sakura", "bokeh", "lightleak", "stars"
)

// फोटोमाथि राख्ने प्रभाव: झरी, चम्किला कण, फिल्म grain, किनारा कालो, सकुराका पात,
// बोके बत्ती, तातो उज्यालो, ताराहरू, र रङको मुड
class Effects(
    private val w: Int,
    private val h: Int,
    names: List<String>,
    private val grade: String
) {
    private val on: List<String> =
        names.filter { it in ALL_EFFECTS }.ifEmpty { listOf("grain", "vignette") }
    private val rainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dustPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val petalPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bokehPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leakPaint = Paint()
    private val oval = RectF()
    private val grainPaint = Paint()
    private val grainMatrix = Matrix()
    private val grainShader: BitmapShader =
        BitmapShader(makeNoise(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    private val vignettePaint = Paint()
    private val gradePaint = Paint()

    init {
        rainPaint.color = Color.WHITE
        rainPaint.strokeWidth = 2.5f
        dustPaint.color = Color.rgb(255, 240, 210)
        starPaint.color = Color.WHITE
        grainPaint.shader = grainShader
        grainPaint.alpha = 28
        vignettePaint.shader = RadialGradient(
            w / 2f, h / 2f, h * 0.75f,
            intArrayOf(
                Color.argb(0, 0, 0, 0),
                Color.argb(0, 0, 0, 0),
                Color.argb(170, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun makeNoise(): Bitmap {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rnd = Random(7)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val v = rnd.nextInt(256)
                bmp.setPixel(x, y, Color.argb(255, v, v, v))
            }
        }
        return bmp
    }

    fun draw(canvas: Canvas, frame: Int) {
        val full = Pair(w.toFloat(), h.toFloat())
        if (grade == "warm") {
            gradePaint.color = Color.argb(34, 255, 150, 60)
            canvas.drawRect(0f, 0f, full.first, full.second, gradePaint)
        } else if (grade == "cool") {
            gradePaint.color = Color.argb(34, 60, 110, 255)
            canvas.drawRect(0f, 0f, full.first, full.second, gradePaint)
        }
        if ("lightleak" in on) drawLeak(canvas, frame)
        if ("stars" in on) drawStars(canvas, frame)
        if ("bokeh" in on) drawBokeh(canvas, frame)
        if ("rain" in on) drawRain(canvas, frame)
        if ("dust" in on) drawDust(canvas, frame)
        if ("sakura" in on) drawSakura(canvas, frame)
        if ("vignette" in on) {
            canvas.drawRect(0f, 0f, full.first, full.second, vignettePaint)
        }
        if ("grain" in on) {
            grainMatrix.setTranslate(((frame * 37) % 128).toFloat(), ((frame * 91) % 128).toFloat())
            grainShader.setLocalMatrix(grainMatrix)
            canvas.drawRect(0f, 0f, full.first, full.second, grainPaint)
        }
    }

    private fun drawRain(canvas: Canvas, frame: Int) {
        for (k in 0 until 70) {
            val speed = 26 + (k % 7) * 6
            val len = 40 + (k % 5) * 14
            val x0 = (k * 137) % w
            val y = ((k * 263 + frame * speed) % (h + len)) - len
            val x = x0 - y * 0.15f
            rainPaint.alpha = 70 + (k % 4) * 20
            canvas.drawLine(x, y.toFloat(), x - len * 0.15f, (y + len).toFloat(), rainPaint)
        }
    }

    private fun drawDust(canvas: Canvas, frame: Int) {
        for (k in 0 until 30) {
            val x = ((k * 179) % w) + sin((frame + k * 13) * 0.05f) * 20f
            val y = h - ((k * 97 + frame * (1 + k % 3)) % h)
            val r = 2f + (k % 3)
            dustPaint.alpha = (60 + 100 * (0.5f + 0.5f * sin(frame * 0.1f + k))).toInt()
            canvas.drawCircle(x, y.toFloat(), r, dustPaint)
        }
    }

    // सकुराका गुलाबी पात: बिस्तारै झर्छन् र घुम्छन्
    private fun drawSakura(canvas: Canvas, frame: Int) {
        for (k in 0 until 22) {
            val speed = 2f + (k % 4)
            val y = ((k * 211 + frame * speed) % (h + 60f)) - 30f
            val x = ((k * 167) % w) + sin((frame + k * 17) * 0.04f) * 40f
            val size = 12f + (k % 4) * 4f
            petalPaint.color = Color.rgb(255, 190 + (k % 3) * 20, 210)
            petalPaint.alpha = 190
            canvas.save()
            canvas.rotate((frame * 2f + k * 40f) % 360f, x, y)
            oval.set(x - size, y - size * 0.55f, x + size, y + size * 0.55f)
            canvas.drawOval(oval, petalPaint)
            canvas.restore()
        }
    }

    // नरम चम्किला गोला (बोके बत्ती): माथितिर बिस्तारै उड्छन्
    private fun drawBokeh(canvas: Canvas, frame: Int) {
        for (k in 0 until 14) {
            val x = ((k * 233) % w) + sin((frame + k * 29) * 0.02f) * 30f
            val y = h - ((k * 151 + frame * (1 + k % 2)) % h)
            val r = 18f + (k % 5) * 12f
            bokehPaint.color = Color.rgb(255, 225, 170)
            bokehPaint.alpha = (30 + 40 * (0.5f + 0.5f * sin(frame * 0.05f + k))).toInt()
            canvas.drawCircle(x, y.toFloat(), r, bokehPaint)
        }
    }

    // तातो उज्यालोको छाया (light leak): बिस्तारै सर्छ
    private fun drawLeak(canvas: Canvas, frame: Int) {
        val pulse = 0.5f + 0.5f * sin(frame * 0.04f)
        val x = w * (0.1f + 0.5f * pulse)
        leakPaint.shader = LinearGradient(
            x - w * 0.6f, 0f, x + w * 0.2f, h * 0.3f,
            Color.argb(0, 255, 140, 60), Color.argb(70, 255, 170, 90),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), leakPaint)
    }

    // झिलमिल गर्ने ताराहरू: माथिल्लो आधा भागमा
    private fun drawStars(canvas: Canvas, frame: Int) {
        for (k in 0 until 26) {
            val x = ((k * 197) % w).toFloat()
            val y = ((k * 331) % (h / 2)).toFloat()
            val tw = 0.5f + 0.5f * sin(frame * 0.12f + k * 1.7f)
            starPaint.alpha = (40 + 200 * tw).toInt()
            canvas.drawCircle(x, y, 1.5f + 2f * tw, starPaint)
        }
    }
}
