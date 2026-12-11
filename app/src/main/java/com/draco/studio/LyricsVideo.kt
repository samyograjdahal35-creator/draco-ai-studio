package com.draco.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class LyricLine(val startSec: Float, val text: String)

val ALL_STYLES = listOf(
    "fade", "heart", "slide", "train", "zoom", "whip", "glitch", "glow", "flash"
)

fun songDurationUs(file: File): Long {
    val ex = MediaExtractor()
    ex.setDataSource(file.absolutePath)
    try {
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                if (f.containsKey(MediaFormat.KEY_DURATION)) {
                    return f.getLong(MediaFormat.KEY_DURATION)
                }
                ex.selectTrack(i)
                var last = 0L
                val buf = ByteBuffer.allocate(1024 * 1024)
                while (true) {
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) break
                    last = ex.sampleTime
                    ex.advance()
                }
                return last
            }
        }
    } finally {
        ex.release()
    }
    throw Exception("NO_AUDIO")
}

fun makeLyricsVideo(
    context: Context,
    pics: List<Bitmap>,
    song: File,
    lyrics: List<LyricLine>,
    styles: List<String> = emptyList(),
    progress: (String) -> Unit
): File {
    if (pics.isEmpty()) throw Exception("No photos to use.")
    val chosen = styles.filter { it in ALL_STYLES }
    val names = if (chosen.isEmpty()) ALL_STYLES else chosen
    val w = 720
    val h = 1280
    val fps = 24
    val durUs = songDurationUs(song)
    val total = max(fps, (durUs * fps / 1000000L).toInt())
    val cuts = max(1, pics.size * 2)
    val perCut = max(1, total / cuts)
    val file = File(context.cacheDir, "draco_lyrics_video.mp4")
    if (file.exists()) file.delete()

    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
    format.setInteger(
        MediaFormat.KEY_COLOR_FORMAT,
        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
    )
    format.setInteger(MediaFormat.KEY_BIT_RATE, 4000000)
    format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
    format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

    val audioEx = MediaExtractor()
    audioEx.setDataSource(song.absolutePath)
    var aIndex = -1
    for (i in 0 until audioEx.trackCount) {
        val mime = audioEx.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
        if (mime.startsWith("audio/")) {
            aIndex = i
            break
        }
    }
    if (aIndex < 0) {
        audioEx.release()
        throw Exception("NO_AUDIO")
    }
    audioEx.selectTrack(aIndex)

    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    val surface = codec.createInputSurface()
    codec.start()
    val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    val audioTrack = muxer.addTrack(audioEx.getTrackFormat(aIndex))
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
    val flashPaint = Paint()
    flashPaint.color = Color.WHITE
    val tintPaint = Paint()
    val trainPaint = Paint()
    val heartStroke = Paint(Paint.ANTI_ALIAS_FLAG)
    heartStroke.style = Paint.Style.STROKE
    heartStroke.strokeWidth = 10f
    heartStroke.color = Color.rgb(255, 92, 138)
    val bar = h * 0.12f

    // मुटुको आकार (एकाइ नाप, केन्द्र 0,0)
    val heart = Path()
    heart.moveTo(0f, 0.9f)
    heart.cubicTo(-1.2f, 0.1f, -0.9f, -0.9f, 0f, -0.35f)
    heart.cubicTo(0.9f, -0.9f, 1.2f, 0.1f, 0f, 0.9f)
    heart.close()
    val heartDraw = Path()
    val heartMatrix = Matrix()

    // DRACO (फोटोभित्र, तल्लो कालो पट्टीको ठीक माथि)
    val markSize = w * 0.06f
    val label = "DRACO"
    val markPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    markPaint.textSize = markSize
    markPaint.color = Color.WHITE
    markPaint.alpha = 170
    markPaint.isFakeBoldText = true
    markPaint.letterSpacing = 0.3f
    markPaint.setShadowLayer(markSize * 0.15f, 0f, 0f, Color.BLACK)
    val markX = (w - markPaint.measureText(label)) / 2f
    val markY = h - bar - h * 0.018f

    // Lyrics (तल-बायाँ, सेतो, छायाँसहित)
    val lyricPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    lyricPaint.color = Color.WHITE
    lyricPaint.typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
    val lyricX = w * 0.07f
    val lyricY = h - bar - h * 0.085f
    val maxLyricWidth = w * 0.86f

    // एउटा कट: cut = 0,1,2.. फोटो = cut/2, जोर संख्या = पूरा दृश्य, बिजोर = close-up
    fun drawPic(
        canvas: Canvas,
        cut: Int,
        t: Float,
        alpha: Int,
        extraScale: Float,
        offsetX: Float
    ) {
        val pic = pics[min(cut / 2, pics.size - 1)]
        val close = cut % 2 == 1
        val base = max(w.toFloat() / pic.width, h.toFloat() / pic.height)
        val z = if (cut % 2 == 0) t else 1f - t
        val level = if (close) 1.65f else 1f
        val zoom = base * level * (1.0f + 0.12f * z) * extraScale
        val sh = pic.height * zoom
        var cy = if (close) (0.5f - 0.38f) * sh else 0f
        val maxY = max(0f, (sh - h) / 2f)
        if (cy > maxY) cy = maxY
        if (cy < -maxY) cy = -maxY
        val dx = sin(t * 6.2832f) * 10f + offsetX
        picPaint.alpha = alpha
        canvas.save()
        canvas.translate(w / 2f + dx, h / 2f + cy)
        canvas.scale(zoom, zoom)
        canvas.drawBitmap(pic, -pic.width / 2f, -pic.height / 2f, picPaint)
        canvas.restore()
        picPaint.alpha = 255
    }

    // रेलको डिब्बा (दायाँबाट बायाँ गुज्रिन्छ)
    fun drawTrain(canvas: Canvas, p: Float) {
        val len = w * 2.6f
        val left = w - p * (w + len)
        trainPaint.color = Color.rgb(90, 20, 22)
        canvas.drawRect(left, 0f, left + len, h.toFloat(), trainPaint)
        trainPaint.color = Color.rgb(230, 215, 180)
        canvas.drawRect(left, h * 0.22f, left + len, h * 0.25f, trainPaint)
        canvas.drawRect(left, h * 0.72f, left + len, h * 0.75f, trainPaint)
        trainPaint.color = Color.rgb(255, 210, 120)
        var x = left + w * 0.05f
        while (x < left + len) {
            canvas.drawRect(x, h * 0.32f, x + w * 0.2f, h * 0.6f, trainPaint)
            x += w * 0.3f
        }
        trainPaint.color = Color.rgb(25, 8, 8)
        var k = 1
        while (k < 3) {
            val gx = left + k * w * 0.87f
            canvas.drawRect(gx, 0f, gx + 16f, h.toFloat(), trainPaint)
            k++
        }
    }

    fun styleLength(name: String): Int {
        return if (name == "heart" || name == "train" || name == "glitch") {
            fps
        } else {
            (fps * 0.6f).toInt()
        }
    }

    // दृश्य बदल्ने: s = नयाँ कट, p = 0..1, t = नयाँ कटको समय
    fun drawTransition(canvas: Canvas, name: String, s: Int, t: Float, p: Float, frame: Int) {
        val prev = s - 1
        when (name) {
            "fade" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                drawPic(canvas, s, t, (255 * p).toInt(), 1f, 0f)
            }
            "slide" -> {
                drawPic(canvas, prev, 1f, 255, 1f, -p * w * 0.3f)
                drawPic(canvas, s, t, 255, 1f, (1f - p) * w)
            }
            "zoom" -> {
                drawPic(canvas, s, t, 255, 1f, 0f)
                drawPic(canvas, prev, 1f, (255 * (1f - p)).toInt(), 1f + p * 0.5f, 0f)
            }
            "flash" -> {
                if (p < 0.5f) {
                    drawPic(canvas, prev, 1f, 255, 1f, 0f)
                } else {
                    drawPic(canvas, s, t, 255, 1f, 0f)
                }
                val f = 1f - abs(2f * p - 1f)
                flashPaint.alpha = (200 * f).toInt()
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), flashPaint)
            }
            "glow" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                drawPic(canvas, s, t, (255 * p).toInt(), 1f, 0f)
                tintPaint.color = Color.rgb(255, 170, 90)
                tintPaint.alpha = (190 * sin(p * 3.1416f)).toInt()
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
            }
            "heart" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                val size = 2600f * p
                if (size > 1f) {
                    heartMatrix.reset()
                    heartMatrix.setScale(size, size)
                    heartMatrix.postTranslate(w / 2f, h / 2f - 0.15f * size)
                    heart.transform(heartMatrix, heartDraw)
                    canvas.save()
                    canvas.clipPath(heartDraw)
                    drawPic(canvas, s, t, 255, 1f, 0f)
                    canvas.restore()
                    heartStroke.alpha = (255 * (1f - p)).toInt()
                    canvas.drawPath(heartDraw, heartStroke)
                }
            }
            "train" -> {
                if (p < 0.5f) {
                    drawPic(canvas, prev, 1f, 255, 1f, 0f)
                } else {
                    drawPic(canvas, s, t, 255, 1f, 0f)
                }
                drawTrain(canvas, p)
            }
            "whip" -> {
                if (p < 0.5f) {
                    val off = -(p * 2f) * w * 0.9f
                    drawPic(canvas, prev, 1f, 255, 1f, off)
                    for (k in 1..5) {
                        drawPic(canvas, prev, 1f, 60, 1f, off + k * w * 0.05f)
                    }
                } else {
                    val off = (1f - (p - 0.5f) * 2f) * w * 0.9f
                    drawPic(canvas, s, t, 255, 1f, off)
                    for (k in 1..5) {
                        drawPic(canvas, s, t, 60, 1f, off - k * w * 0.05f)
                    }
                }
            }
            else -> {
                // glitch
                val amp = 70f * sin(p * 3.1416f)
                val strips = 8
                val useNew = p >= 0.5f
                for (k in 0 until strips) {
                    val y0 = (h * k / strips).toFloat()
                    val y1 = (h * (k + 1) / strips).toFloat()
                    val r = (((frame * 37 + k * 91) % 21) - 10) / 10f
                    canvas.save()
                    canvas.clipRect(0f, y0, w.toFloat(), y1)
                    if (useNew) {
                        drawPic(canvas, s, t, 255, 1f, r * amp)
                    } else {
                        drawPic(canvas, prev, 1f, 255, 1f, r * amp)
                    }
                    canvas.restore()
                }
                tintPaint.color = Color.MAGENTA
                tintPaint.alpha = (70 * sin(p * 3.1416f)).toInt()
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
            }
        }
    }

    try {
        for (i in 0 until total) {
            val s = min(i / perCut, cuts - 1)
            val cutStart = s * perCut
            val cutLen = if (s == cuts - 1) total - cutStart else perCut
            val local = i - cutStart
            val t = local.toFloat() / max(1, cutLen)
            val sec = i.toFloat() / fps

            val canvas: Canvas = surface.lockCanvas(null)
            canvas.drawColor(Color.BLACK)

            val name = if (s > 0) names[(s - 1) % names.size] else "fade"
            val tf = max(1, min(styleLength(name), cutLen / 2))

            if (s > 0 && local < tf) {
                val raw = local.toFloat() / tf
                val p = if (name == "train") raw else raw * raw * (3f - 2f * raw)
                drawTransition(canvas, name, s, t, p, i)
            } else {
                drawPic(canvas, s, t, 255, 1f, 0f)
            }

            if (i < fps) {
                tintPaint.color = Color.BLACK
                tintPaint.alpha = 255 - (255 * i / fps)
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
            }

            // Lyrics
            for ((li, line) in lyrics.withIndex()) {
                val start = line.startSec
                val next = if (li + 1 < lyrics.size) lyrics[li + 1].startSec else start + 4f
                val end = min(next, start + 5f)
                if (sec >= start && sec < end) {
                    val fadeIn = min(1f, (sec - start) / 0.25f)
                    val fadeOut = min(1f, (end - sec) / 0.25f)
                    val a = max(0f, min(fadeIn, fadeOut))
                    var size = w * 0.058f
                    lyricPaint.textSize = size
                    while (lyricPaint.measureText(line.text) > maxLyricWidth && size > 20f) {
                        size -= 2f
                        lyricPaint.textSize = size
                    }
                    lyricPaint.alpha = (255 * a).toInt()
                    lyricPaint.setShadowLayer(size * 0.15f, 0f, size * 0.05f, Color.BLACK)
                    canvas.drawText(line.text, lyricX, lyricY, lyricPaint)
                    break
                }
            }

            canvas.drawRect(0f, 0f, w.toFloat(), bar, barPaint)
            canvas.drawRect(0f, h - bar, w.toFloat(), h.toFloat(), barPaint)
            canvas.drawText(label, markX, markY, markPaint)
            surface.unlockCanvasAndPost(canvas)
            drain(false)
            if (i % fps == 0) {
                progress("Making video... " + (i * 100 / total) + "%")
            }
        }
        drain(true)
        if (!muxing) throw Exception("Video encoder did not start.")
        progress("Adding the song...")
        val abuf = ByteBuffer.allocate(1024 * 1024)
        val ainfo = MediaCodec.BufferInfo()
        while (true) {
            abuf.clear()
            val size = audioEx.readSampleData(abuf, 0)
            if (size < 0) break
            ainfo.offset = 0
            ainfo.size = size
            ainfo.presentationTimeUs = audioEx.sampleTime
            ainfo.flags = audioEx.sampleFlags
            muxer.writeSampleData(audioTrack, abuf, ainfo)
            audioEx.advance()
        }
    } finally {
        try { codec.stop() } catch (e: Throwable) { }
        codec.release()
        surface.release()
        try { if (muxing) muxer.stop() } catch (e: Throwable) { }
        muxer.release()
        audioEx.release()
    }
    return file
}
