package com.draco.studio

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.provider.MediaStore
import java.io.File
import kotlin.math.max
import kotlin.math.sin

fun makeVideo(context: Context, pic: Bitmap, seconds: Int): File {
    val w = 720
    val h = 1280
    val fps = 30
    val total = seconds * fps
    val file = File(context.cacheDir, "draco_video.mp4")
    if (file.exists()) file.delete()

    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
    format.setInteger(
        MediaFormat.KEY_COLOR_FORMAT,
        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
    )
    format.setInteger(MediaFormat.KEY_BIT_RATE, 4000000)
    format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
    format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    val surface = codec.createInputSurface()
    codec.start()
    val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var track = -1
    var muxing = false
    var outCount = 0L
    val info = MediaCodec.BufferInfo()

    fun drain(end: Boolean) {
        if (end) codec.signalEndOfInputStream()
        var waits = 0
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, 10000)
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                waits++
                if (!end || waits > 500) break
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
                muxing = true
            } else if (idx >= 0) {
                val buf = codec.getOutputBuffer(idx)
                if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                if (buf != null && info.size > 0 && muxing) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    info.presentationTimeUs = outCount * 1000000L / fps
                    outCount++
                    muxer.writeSampleData(track, buf, info)
                }
                codec.releaseOutputBuffer(idx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    val picPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val barPaint = Paint()
    barPaint.color = Color.BLACK
    val textSize = w * 0.06f
    val label = "DRACO"
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    textPaint.textSize = textSize
    textPaint.color = Color.WHITE
    textPaint.alpha = 150
    textPaint.isFakeBoldText = true
    textPaint.letterSpacing = 0.3f
    textPaint.setShadowLayer(textSize * 0.12f, 0f, 0f, Color.BLACK)
    val textX = (w - textPaint.measureText(label)) / 2f
    val base = max(w.toFloat() / pic.width, h.toFloat() / pic.height)
    val bar = h * 0.12f

    try {
        for (i in 0 until total) {
            val t = i.toFloat() / total
            val zoom = base * (1.0f + 0.15f * t)
            val dx = sin(t * 6.2832f * 2f) * 10f
            val canvas: Canvas = surface.lockCanvas(null)
            canvas.drawColor(Color.BLACK)
            canvas.save()
            canvas.translate(w / 2f + dx, h / 2f)
            canvas.scale(zoom, zoom)
            canvas.drawBitmap(pic, -pic.width / 2f, -pic.height / 2f, picPaint)
            canvas.restore()
            canvas.drawRect(0f, 0f, w.toFloat(), bar, barPaint)
            canvas.drawRect(0f, h - bar, w.toFloat(), h.toFloat(), barPaint)
            canvas.drawText(label, textX, h * 0.94f, textPaint)
            surface.unlockCanvasAndPost(canvas)
            drain(false)
        }
        drain(true)
    } finally {
        try { codec.stop() } catch (e: Throwable) { }
        codec.release()
        surface.release()
        try { if (muxing) muxer.stop() } catch (e: Throwable) { }
        muxer.release()
    }
    return file
}

fun saveVideo(context: Context, file: File): Boolean {
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, "draco_" + System.currentTimeMillis() + ".mp4")
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Draco")
        }
    }
    val uri = context.contentResolver.insert(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        values
    ) ?: return false
    context.contentResolver.openOutputStream(uri)?.use { out ->
        file.inputStream().use { input -> input.copyTo(out) }
    } ?: return false
    return true
}

fun makeAndSaveVideo(context: Context, pic: Bitmap): Boolean {
    val file = makeVideo(context, pic, 6)
    val ok = saveVideo(context, file)
    file.delete()
    return ok
}
