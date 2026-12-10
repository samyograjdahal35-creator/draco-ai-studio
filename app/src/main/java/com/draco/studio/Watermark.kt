package com.draco.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

fun addWatermark(src: Bitmap): Bitmap {
    val out = src.copy(Bitmap.Config.ARGB_8888, true) ?: return src
    val canvas = Canvas(out)
    val size = out.width * 0.06f
    val label = "DRACO"
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.textSize = size
    paint.color = Color.WHITE
    paint.alpha = 150
    paint.isFakeBoldText = true
    paint.letterSpacing = 0.3f
    paint.setShadowLayer(size * 0.12f, 0f, 0f, Color.BLACK)
    val x = (out.width - paint.measureText(label)) / 2f
    val y = out.height * 0.93f
    canvas.drawText(label, x, y, paint)
    return out
}
