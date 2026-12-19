package com.draco.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class LyricLine(val startSec: Float, val text: String)

val ALL_STYLES = listOf(
    "fade", "heart", "slide", "train", "zoom", "whip", "glitch", "glow", "flash",
    "circle", "wipe", "blinds", "spin", "dip", "sparkle",
    "pushup", "doors", "diamond", "clock", "burn"
)

// गीतको एउटा भाग: सुरु, अन्त्य र जोश (0 = शान्त, 1 = मध्यम, 2 = तेज)
data class Section(val startSec: Float, val endSec: Float, val energy: Int)

fun parseSections(text: String): List<Section> {
    val re = Regex(
        "^[^A-Za-z]*section\\s*\\d*\\s*[:.\\-]?\\s*(\\d{1,2}):(\\d{2})\\s*[-\u2013\u2014]\\s*(\\d{1,2}):(\\d{2})\\D+?(calm|medium|intense)",
        RegexOption.IGNORE_CASE
    )
    val list = ArrayList<Section>()
    for (line in text.lines()) {
        val m = re.find(line.trim())
        if (m != null) {
            val a = m.groupValues[1].toInt() * 60f + m.groupValues[2].toInt()
            val b = m.groupValues[3].toInt() * 60f + m.groupValues[4].toInt()
            val word = m.groupValues[5].lowercase()
            val e = if (word == "calm") 0 else if (word == "intense") 2 else 1
            if (b > a) list.add(Section(a, b, e))
        }
    }
    return list.sortedBy { it.startSec }
}

// इन समयमा गीत कति जोशिलो छ (भाग भेटिएन भने मध्यम)
fun energyAt(sections: List<Section>, sec: Float): Int {
    for (s in sections) {
        if (sec >= s.startSec && sec < s.endSec) return s.energy
    }
    if (sections.isNotEmpty() && sec >= sections.last().endSec) return sections.last().energy
    return 1
}

// edit style को आफ्नै transition सूचीबाट छान्ने। Gemini ले मनपराएका भए तिनलाई प्राथमिकता
fun pickTransition(spec: EditSpec, energy: Int, aiNames: List<String>, cut: Int): String {
    val pool = when (energy) {
        0 -> spec.calm
        2 -> spec.hard
        else -> spec.mid
    }
    val liked = pool.filter { it in aiNames }
    val list = if (liked.size >= 2) liked else pool
    return list[(cut + cut / list.size) % list.size]
}

// सिधा कट: शान्त भागमा कहिल्यै हुँदैन, तेज भागमा धेरै हुन्छ। hardEvery = 0 भए कहिल्यै हुँदैन
fun isHardCut(spec: EditSpec, energy: Int, cut: Int): Boolean {
    if (spec.hardEvery <= 0 || energy == 0) return false
    val n = if (energy == 2) max(2, spec.hardEvery / 2) else spec.hardEvery
    return cut % n == 0
}

// झटकाको बल: शान्तमा कम, तेजमा धेरै
fun kickPower(energy: Int): Float {
    return when (energy) {
        0 -> 0.15f
        2 -> 1.0f
        else -> 0.6f
    }
}

val ALL_LOOKS = listOf("romantic", "sad", "neon", "retro", "bold", "elegant", "fire")

class LookSpec(
    val typeface: Typeface,
    val color: Int,
    val glow: Int,
    val glowSize: Float,
    val sizeFactor: Float,
    val spacing: Float,
    val upper: Boolean,
    val outline: Boolean,
    val anim: String,
    val center: Boolean
)

fun lookSpec(name: String): LookSpec {
    return when (name.lowercase()) {
        "romantic" -> LookSpec(
            Typeface.create("cursive", Typeface.NORMAL),
            Color.WHITE, Color.rgb(255, 120, 170), 0.35f, 0.075f, 0f,
            false, false, "rise", false
        )
        "sad" -> LookSpec(
            Typeface.create(Typeface.SERIF, Typeface.ITALIC),
            Color.rgb(225, 232, 245), Color.rgb(120, 150, 210), 0.25f, 0.058f, 0.02f,
            false, false, "fade", false
        )
        "neon" -> LookSpec(
            Typeface.create("sans-serif-black", Typeface.NORMAL),
            Color.WHITE, Color.rgb(0, 230, 255), 0.5f, 0.05f, 0.12f,
            true, false, "pop", true
        )
        "retro" -> LookSpec(
            Typeface.create("casual", Typeface.NORMAL),
            Color.rgb(255, 226, 140), Color.rgb(255, 150, 60), 0.2f, 0.062f, 0f,
            false, false, "type", false
        )
        "bold" -> LookSpec(
            Typeface.create("sans-serif-condensed", Typeface.BOLD),
            Color.WHITE, Color.BLACK, 0.1f, 0.075f, 0.05f,
            true, true, "pop", true
        )
        "fire" -> LookSpec(
            Typeface.create("sans-serif-black", Typeface.NORMAL),
            Color.rgb(255, 235, 200), Color.rgb(255, 90, 20), 0.45f, 0.058f, 0.04f,
            true, false, "rise", true
        )
        else -> LookSpec(
            Typeface.create("sans-serif-light", Typeface.NORMAL),
            Color.WHITE, Color.WHITE, 0.15f, 0.054f, 0.15f,
            false, false, "fade", false
        )
    }
}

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

// कट कहाँ-कहाँ हुन्छन्: गीतको हरेक पङ्क्ति सुरु हुँदा, लामो भाग edit style अनुसार टुक्र्याएर
fun buildCutStarts(
    durSec: Float,
    lyricStarts: List<Float>,
    picCount: Int,
    spec: EditSpec
): List<Float> {
    val minLen = spec.minCut
    val kept = ArrayList<Float>()
    kept.add(0f)
    for (x in lyricStarts.sorted()) {
        if (x > 0.3f && x < durSec - 0.5f && x - kept.last() >= minLen) kept.add(x)
    }
    val need = max(picCount, (picCount * spec.cutsPerPic).toInt())
    var maxLen = spec.maxCut
    var out = ArrayList<Float>()
    while (true) {
        out = ArrayList()
        for (idx in kept.indices) {
            val start = kept[idx]
            val end = if (idx + 1 < kept.size) kept[idx + 1] else durSec
            val len = end - start
            val byMax = ceil(len / maxLen).toInt()
            val byMin = max(1, (len / minLen).toInt())
            val parts = max(1, min(byMax, byMin))
            for (k in 0 until parts) out.add(start + len * k / parts)
        }
        if (out.size >= need || maxLen <= minLen) break
        maxLen -= 0.1f
    }
    return out
}

// सबैभन्दा नजिकको beat को समय
private fun nearestBeat(beats: List<Float>, x: Float): Float {
    var best = beats[0]
    var bd = abs(best - x)
    for (b in beats) {
        val d = abs(b - x)
        if (d < bd) {
            bd = d
            best = b
        }
    }
    return best
}

// कट सधैं beat मा पर्छ। आवाज ठूलो भए छिटो-छिटो, शान्त भए ढिलो। पङ्क्ति सुरु हुने ठाउँ नजिकै भए त्यहीँ
fun buildBeatCuts(
    durSec: Float,
    lyricStarts: List<Float>,
    picCount: Int,
    spec: EditSpec,
    beat: BeatInfo
): List<Float> {
    val beats = beat.beats.filter { it >= 0f && it < durSec - 0.4f }
    if (beats.size < 8) return buildCutStarts(durSec, lyricStarts, picCount, spec)
    val period = 60f / max(40f, beat.bpm)
    val need = max(picCount, (picCount * spec.cutsPerPic).toInt())
    var scale = 1.0f
    var out = ArrayList<Float>()
    while (true) {
        out = ArrayList()
        out.add(0f)
        var t = 0f
        while (true) {
            val loud = beat.loudAt(t)
            val target = (spec.maxCut - (spec.maxCut - spec.minCut) * loud) * scale
            val want = t + max(spec.minCut, target)
            if (want >= durSec - 0.5f) break
            var cut = nearestBeat(beats, want)
            for (ls in lyricStarts) {
                if (ls > t + spec.minCut && ls <= cut + period * 0.5f) {
                    val nb = nearestBeat(beats, ls)
                    if (abs(nb - ls) < 0.25f && nb > t + spec.minCut * 0.8f) {
                        cut = nb
                        break
                    }
                }
            }
            if (cut <= t + 0.2f) cut = want
            out.add(cut)
            t = cut
        }
        if (out.size >= need || scale <= 0.5f) break
        scale -= 0.1f
    }
    return out
}

fun makeLyricsVideo(
    context: Context,
    pics: List<Bitmap>,
    song: File,
    lyrics: List<LyricLine>,
    styles: List<String> = emptyList(),
    look: String = "elegant",
    effectNames: List<String> = emptyList(),
    grade: String = "none",
    sections: List<Section> = emptyList(),
    edit: String = "cinematic",
    landscape: Boolean = false,
    progress: (String) -> Unit
): File {
    if (pics.isEmpty()) throw Exception("No photos to use.")
    val chosen = styles.filter { it in ALL_STYLES }
    val names = if (chosen.isEmpty()) ALL_STYLES else chosen
    val lk = lookSpec(look)
    val spec = editSpec(edit)
    // Full HD: उभो 1080x1920 वा चौडा 1920x1080
    val w = if (landscape) 1920 else 1080
    val h = if (landscape) 1080 else 1920
    val fps = 24
    // नाप अनुसार हरेक कुरा ठूलो/सानो हुन्छ (720 = पुरानो आधार)
    val sc = min(w, h) / 720f
    val u = min(w, h).toFloat()
    // edit style को आफ्नै effect पहिले, अनि Gemini ले छानेका (जम्मा ४ वटासम्म)
    val effectList = (spec.effects + effectNames).filter { it in ALL_EFFECTS }.distinct().take(4)
    val gradeUse = if (grade == "none") spec.grade else grade
    val effects = Effects(w, h, effectList, gradeUse)
    val durUs = songDurationUs(song)
    val total = max(fps, (durUs * fps / 1000000L).toInt())
    val durSec = total.toFloat() / fps
    val lyricStarts = lyrics.map { it.startSec }
    // गीतको असली ताल सुन्ने (नपाए पुरानै तरिका चल्छ)
    progress("Listening to the beat...")
    val beat: BeatInfo? = try {
        analyzeBeats(song)
    } catch (e: Throwable) {
        null
    }
    val beatNote = if (beat != null) " · " + beat.bpm.toInt() + " BPM" else " · no beat found"
    val starts = if (beat != null) {
        buildBeatCuts(durSec, lyricStarts, pics.size, spec, beat)
    } else {
        buildCutStarts(durSec, lyricStarts, pics.size, spec)
    }
    val cuts = starts.size
    // जोश: गीतको असली आवाजलाई बढी वजन, Gemini को अन्दाजलाई कम
    val cutEnergy = IntArray(cuts) {
        val g = energyAt(sections, starts[it])
        if (beat == null) {
            g
        } else {
            val l = beat.loudAt(starts[it])
            val e = if (l < 0.4f) 0 else if (l < 0.72f) 1 else 2
            (e * 2 + g + 1) / 3
        }
    }
    // कुन कट ठूलो प्रहार (drum / bass hit) मा परेको छ
    val cutIsHit = BooleanArray(cuts) { c ->
        var near = false
        if (beat != null) {
            for (ht in beat.hits) {
                if (abs(ht - starts[c]) < 0.12f) {
                    near = true
                    break
                }
            }
        }
        near
    }
    val beatTimes: List<Float> = beat?.beats ?: emptyList()
    val hitTimes: List<Float> = beat?.hits ?: emptyList()
    val cutStartFrame = IntArray(cuts) { (starts[it] * fps).toInt() }
    // हरेक कटमा कुन फोटो र फोटोको कुन क्रप
    val picOf = IntArray(cuts)
    val variantOf = IntArray(cuts)
    var lastPic = -1
    var vcount = 0
    for (c in 0 until cuts) {
        val p = min(pics.size - 1, c * pics.size / cuts)
        if (p == lastPic) {
            vcount++
        } else {
            vcount = 0
            lastPic = p
        }
        picOf[c] = p
        variantOf[c] = vcount % 4
    }
    val file = File(context.cacheDir, "draco_lyrics_video.mp4")
    if (file.exists()) file.delete()

    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
    format.setInteger(
        MediaFormat.KEY_COLOR_FORMAT,
        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
    )
    format.setInteger(MediaFormat.KEY_BIT_RATE, 8000000)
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
    val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val trainPaint = Paint()
    val heartStroke = Paint(Paint.ANTI_ALIAS_FLAG)
    heartStroke.style = Paint.Style.STROKE
    heartStroke.strokeWidth = 10f * sc
    heartStroke.color = Color.rgb(255, 92, 138)
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    ringPaint.style = Paint.Style.STROKE
    ringPaint.strokeWidth = 8f * sc
    ringPaint.color = Color.WHITE
    val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    edgePaint.style = Paint.Style.STROKE
    edgePaint.strokeWidth = 6f * sc
    edgePaint.color = Color.WHITE
    val circlePath = Path()
    val wipePath = Path()
    // माथि र तलको कालो पट्टी: edit style अनुसार
    val bar = h * spec.barFrac

    // तल हल्का कालो छाया, ताकि lyrics सजिलै पढिन्छ
    val scrimTop = h - bar - h * 0.28f
    val scrimPaint = Paint()
    scrimPaint.shader = LinearGradient(
        0f, scrimTop, 0f, h - bar,
        Color.argb(0, 0, 0, 0), Color.argb(170, 0, 0, 0),
        Shader.TileMode.CLAMP
    )

    // मुटुको आकार (एकाइ नाप, केन्द्र 0,0)
    val heart = Path()
    heart.moveTo(0f, 0.9f)
    heart.cubicTo(-1.2f, 0.1f, -0.9f, -0.9f, 0f, -0.35f)
    heart.cubicTo(0.9f, -0.9f, 1.2f, 0.1f, 0f, 0.9f)
    heart.close()
    val heartDraw = Path()
    val heartMatrix = Matrix()

    // DRACO (फोटोभित्र, तल्लो कालो पट्टीको ठीक माथि)
    val markSize = u * 0.06f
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

    // अन्तिम DRACO कार्ड
    val outroPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    outroPaint.textSize = u * 0.13f
    outroPaint.color = Color.rgb(255, 80, 80)
    outroPaint.isFakeBoldText = true
    outroPaint.letterSpacing = 0.35f
    outroPaint.setShadowLayer(u * 0.05f, 0f, 0f, Color.rgb(255, 30, 30))

    // Lyrics: गीतको look अनुसार
    val lyricPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    lyricPaint.color = lk.color
    lyricPaint.typeface = lk.typeface
    lyricPaint.letterSpacing = lk.spacing
    val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    outlinePaint.style = Paint.Style.STROKE
    outlinePaint.color = Color.BLACK
    outlinePaint.typeface = lk.typeface
    outlinePaint.letterSpacing = lk.spacing
    val lyricX = w * 0.07f
    val lyricY = h - bar - h * 0.085f
    val maxLyricWidth = w * 0.86f

    // क्रपका चार तरिका: पूरा, अनुहार क्लोज-अप, छेउको भाग, धेरै नजिकको क्लोज-अप
    // (कति नजिक भन्ने edit style ले तय गर्छ)
    val levels = spec.levels
    val calmCap = if (spec.name == "sad") 1.6f else 1.2f
    val fys = floatArrayOf(0.5f, 0.38f, 0.5f, 0.33f)

    // एउटा कट: फोटो = picOf[cut], क्रपको तरिका = variantOf[cut]
    fun drawPic(
        canvas: Canvas,
        cut: Int,
        t: Float,
        alpha: Int,
        extraScale: Float,
        offsetX: Float
    ) {
        val picIndex = picOf[cut]
        val variant = variantOf[cut]
        val pic = pics[picIndex]
        val base = max(w.toFloat() / pic.width, h.toFloat() / pic.height)
        val tt = t * t * (3f - 2f * t)
        val z = if (cut % 2 == 0) tt else 1f - tt
        val lvl = if (cutEnergy[cut] == 0) min(levels[variant], calmCap) else levels[variant]
        val zoom = base * lvl * (1.0f + spec.zoom * z) * extraScale
        val sw = pic.width * zoom
        val sh = pic.height * zoom
        val fx = if (variant == 2) (if (picIndex % 2 == 0) 0.3f else 0.7f) else 0.5f
        var cx = (0.5f - fx) * sw
        var cy = (0.5f - fys[variant]) * sh
        val maxX = max(0f, (sw - w) / 2f)
        val maxY = max(0f, (sh - h) / 2f)
        if (cx > maxX) cx = maxX
        if (cx < -maxX) cx = -maxX
        if (cy > maxY) cy = maxY
        if (cy < -maxY) cy = -maxY
        val dx = sin(t * 6.2832f) * 10f * sc + offsetX
        picPaint.alpha = alpha
        canvas.save()
        canvas.translate(w / 2f + dx + cx, h / 2f + cy)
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
            canvas.drawRect(gx, 0f, gx + 16f * sc, h.toFloat(), trainPaint)
            k++
        }
    }

    fun styleLength(name: String): Int {
        return when (name) {
            "heart", "train", "glitch", "circle", "spin", "doors", "clock", "burn", "diamond" -> fps
            "dip" -> (fps * 0.9f).toInt()
            else -> (fps * 0.6f).toInt()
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
                val size = 2600f * sc * p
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
            "circle" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                val r = 780f * sc * p
                if (r > 1f) {
                    circlePath.reset()
                    circlePath.addCircle(w / 2f, h / 2f, r, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(circlePath)
                    drawPic(canvas, s, t, 255, 1f, 0f)
                    canvas.restore()
                    ringPaint.alpha = (255 * (1f - p)).toInt()
                    canvas.drawCircle(w / 2f, h / 2f, r, ringPaint)
                }
            }
            "wipe" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                val slant = h * 0.4f
                val d = p * (w + slant)
                wipePath.reset()
                wipePath.moveTo(0f, 0f)
                wipePath.lineTo(d, 0f)
                wipePath.lineTo(d - slant, h.toFloat())
                wipePath.lineTo(0f, h.toFloat())
                wipePath.close()
                canvas.save()
                canvas.clipPath(wipePath)
                drawPic(canvas, s, t, 255, 1f, 0f)
                canvas.restore()
                edgePaint.alpha = (220 * (1f - p)).toInt()
                canvas.drawLine(d, 0f, d - slant, h.toFloat(), edgePaint)
            }
            "blinds" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                val n = 8
                val stripH = h / n
                for (k in 0 until n) {
                    val y0 = (k * stripH).toFloat()
                    canvas.save()
                    canvas.clipRect(0f, y0, w.toFloat(), y0 + stripH * p)
                    drawPic(canvas, s, t, 255, 1f, 0f)
                    canvas.restore()
                }
            }
            "spin" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                canvas.save()
                canvas.rotate((1f - p) * -20f, w / 2f, h / 2f)
                drawPic(canvas, s, t, (255 * p).toInt(), 1f + (1f - p) * 0.5f, 0f)
                canvas.restore()
            }
            "dip" -> {
                if (p < 0.5f) {
                    drawPic(canvas, prev, 1f, (255 * (1f - 2f * p)).toInt(), 1f, 0f)
                } else {
                    drawPic(canvas, s, t, (255 * (2f * p - 1f)).toInt(), 1f, 0f)
                }
            }
            "pushup" -> {
                val dy = p * h
                canvas.save()
                canvas.translate(0f, -dy)
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                canvas.restore()
                canvas.save()
                canvas.translate(0f, h - dy)
                drawPic(canvas, s, t, 255, 1f, 0f)
                canvas.restore()
            }
            "doors" -> {
                drawPic(canvas, s, t, 255, 1f, 0f)
                val half = w / 2f
                val open = p * half
                canvas.save()
                canvas.clipRect(0f, 0f, half, h.toFloat())
                canvas.translate(-open, 0f)
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                canvas.restore()
                canvas.save()
                canvas.clipRect(half, 0f, w.toFloat(), h.toFloat())
                canvas.translate(open, 0f)
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                canvas.restore()
            }
            "diamond" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                val r = (w + h) * 0.55f * p
                if (r > 1f) {
                    wipePath.reset()
                    wipePath.moveTo(w / 2f, h / 2f - r)
                    wipePath.lineTo(w / 2f + r, h / 2f)
                    wipePath.lineTo(w / 2f, h / 2f + r)
                    wipePath.lineTo(w / 2f - r, h / 2f)
                    wipePath.close()
                    canvas.save()
                    canvas.clipPath(wipePath)
                    drawPic(canvas, s, t, 255, 1f, 0f)
                    canvas.restore()
                    edgePaint.alpha = (220 * (1f - p)).toInt()
                    canvas.drawPath(wipePath, edgePaint)
                }
            }
            "clock" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                if (p > 0.001f) {
                    val big = (w + h).toFloat()
                    circlePath.reset()
                    circlePath.moveTo(w / 2f, h / 2f)
                    circlePath.arcTo(
                        w / 2f - big, h / 2f - big, w / 2f + big, h / 2f + big,
                        -90f, 360f * p, false
                    )
                    circlePath.close()
                    canvas.save()
                    canvas.clipPath(circlePath)
                    drawPic(canvas, s, t, 255, 1f, 0f)
                    canvas.restore()
                }
            }
            "burn" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                drawPic(canvas, s, t, (255 * p).toInt(), 1f, 0f)
                val amp = sin(p * 3.1416f)
                tintPaint.color = Color.rgb(255, 120, 30)
                tintPaint.alpha = (200 * amp).toInt()
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
                flashPaint.alpha = (150 * amp * amp).toInt()
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), flashPaint)
            }
            "sparkle" -> {
                drawPic(canvas, prev, 1f, 255, 1f, 0f)
                drawPic(canvas, s, t, (255 * p).toInt(), 1f, 0f)
                val amp = sin(p * 3.1416f)
                tintPaint.color = Color.rgb(255, 240, 200)
                tintPaint.alpha = (230 * amp).toInt()
                for (k in 0 until 40) {
                    val x = ((k * 7919) % w).toFloat()
                    val y0 = ((k * 5393) % h).toFloat() - p * h * 0.4f
                    val y = if (y0 < 0f) y0 + h else y0
                    val r = ((3f + (k % 4) * 2f) * amp + 1f) * sc
                    canvas.drawCircle(x, y, r, tintPaint)
                }
            }
            else -> {
                // glitch
                val amp = 70f * sc * sin(p * 3.1416f)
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

    // झटकाको असर: समय बित्दै जाँदा ० तिर घट्छ
    fun kickOf(seconds: Float): Float {
        if (seconds < 0f || seconds >= 0.22f) return 0f
        val x = 1f - seconds / 0.22f
        return x * x
    }

    try {
        var s = 0
        var bi = 0
        var hi = 0
        for (i in 0 until total) {
            while (s + 1 < cuts && cutStartFrame[s + 1] <= i) s++
            val cutStart = cutStartFrame[s]
            val cutEnd = if (s + 1 < cuts) cutStartFrame[s + 1] else total
            val cutLen = max(1, cutEnd - cutStart)
            val local = i - cutStart
            val t = local.toFloat() / cutLen
            val sec = i.toFloat() / fps

            val canvas: Canvas = surface.lockCanvas(null)
            canvas.drawColor(Color.BLACK)

            // झटका: पङ्क्ति सुरु हुँदा र कट बदल्दा सानो zoom र कम्पन (बल edit style अनुसार)
            var sinceLyric = 99f
            for (ls in lyricStarts) {
                val d = sec - ls
                if (d >= 0f && d < sinceLyric) sinceLyric = d
            }
            // असली ताल: अन्तिम beat र अन्तिम ठूलो प्रहारपछि कति समय भयो
            while (bi + 1 < beatTimes.size && beatTimes[bi + 1] <= sec) bi++
            while (hi + 1 < hitTimes.size && hitTimes[hi + 1] <= sec) hi++
            val sinceBeat =
                if (beatTimes.isNotEmpty() && beatTimes[bi] <= sec) sec - beatTimes[bi] else 99f
            val sinceHit =
                if (hitTimes.isNotEmpty() && hitTimes[hi] <= sec) sec - hitTimes[hi] else 99f
            val energy = cutEnergy[s]
            val punchBase = if (beat != null) {
                max(0.55f * kickOf(sinceBeat), kickOf(sinceHit))
            } else {
                max(kickOf(sinceLyric), 0.6f * kickOf(local.toFloat() / fps))
            }
            val kick = punchBase * kickPower(energy) * spec.kick
            val punch = 1f + 0.05f * kick
            val shakeX = sin(i * 2.1f) * 5f * sc * kick
            val shakeY = sin(i * 1.7f + 1f) * 5f * sc * kick

            canvas.save()
            canvas.translate(shakeX, shakeY)
            canvas.scale(punch, punch, w / 2f, h / 2f)

            // सिधा कट कति हुन्छ भन्ने edit style ले तय गर्छ, बाँकीमा transition
            val hard = isHardCut(spec, energy, s)
            // ठूलो प्रहारमा परेको कटमा तेज transition
            val pickEnergy = if (cutIsHit[s] && energy >= 1) 2 else energy
            val name = if (s > 0 && !hard) pickTransition(spec, pickEnergy, names, s) else "cut"
            var tf = if (name == "cut") 0 else max(1, min(styleLength(name), cutLen / 2))
            // तेज भागमा transition छिटो (०.३ सेकेन्डभित्र)
            if (tf > 0 && energy == 2) tf = max(1, min(tf, (fps * 0.3f).toInt()))

            if (s > 0 && local < tf) {
                val raw = local.toFloat() / tf
                val p = if (name == "train") raw else raw * raw * (3f - 2f * raw)
                drawTransition(canvas, name, s, t, p, i)
            } else {
                drawPic(canvas, s, t, 255, 1f, 0f)
            }
            canvas.restore()

            // ठूलो प्रहारमा सेतो झल्को (तेज भागमा मात्र)
            if (beat != null && energy == 2 && spec.kick >= 0.8f) {
                val fl = kickOf(sinceHit)
                if (fl > 0f) {
                    flashPaint.alpha = (90 * fl).toInt()
                    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), flashPaint)
                }
            }

            if (i < fps) {
                tintPaint.color = Color.BLACK
                tintPaint.alpha = 255 - (255 * i / fps)
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
            }

            effects.draw(canvas, i)

            canvas.drawRect(0f, scrimTop, w.toFloat(), h - bar, scrimPaint)

            // Lyrics
            for ((li, line) in lyrics.withIndex()) {
                val start = line.startSec
                val next = if (li + 1 < lyrics.size) lyrics[li + 1].startSec else start + 4f
                val end = min(next, start + 5f)
                if (sec >= start && sec < end) {
                    val fadeIn = min(1f, (sec - start) / 0.3f)
                    val fadeOut = min(1f, (end - sec) / 0.25f)
                    val a = max(0f, min(fadeIn, fadeOut))
                    val full = if (lk.upper) line.text.uppercase() else line.text
                    var size = u * lk.sizeFactor
                    lyricPaint.textSize = size
                    while (lyricPaint.measureText(full) > maxLyricWidth && size > 20f) {
                        size -= 2f
                        lyricPaint.textSize = size
                    }
                    val shown = if (lk.anim == "type") {
                        val n = (full.length * min(1f, (sec - start) / 0.9f)).toInt()
                        full.substring(0, max(0, min(n, full.length)))
                    } else {
                        full
                    }
                    val tw = lyricPaint.measureText(full)
                    val x = if (lk.center) (w - tw) / 2f else lyricX
                    val rise = if (lk.anim == "rise") (1f - fadeIn) * 36f * sc else 0f
                    val pop = if (lk.anim == "pop") 1f + 0.3f * (1f - fadeIn) else 1f
                    canvas.save()
                    canvas.scale(pop, pop, x + tw / 2f, lyricY)
                    if (lk.outline) {
                        outlinePaint.textSize = size
                        outlinePaint.strokeWidth = size * 0.14f
                        outlinePaint.alpha = (255 * a).toInt()
                        canvas.drawText(shown, x, lyricY + rise, outlinePaint)
                    }
                    lyricPaint.alpha = (255 * a).toInt()
                    lyricPaint.setShadowLayer(size * lk.glowSize, 0f, 0f, lk.glow)
                    canvas.drawText(shown, x, lyricY + rise, lyricPaint)
                    lyricPaint.setShadowLayer(size * 0.08f, 0f, size * 0.04f, Color.BLACK)
                    canvas.drawText(shown, x, lyricY + rise, lyricPaint)
                    canvas.restore()
                    break
                }
            }

            canvas.drawRect(0f, 0f, w.toFloat(), bar, barPaint)
            canvas.drawRect(0f, h - bar, w.toFloat(), h.toFloat(), barPaint)
            canvas.drawText(label, markX, markY, markPaint)

            // अन्तिम १ सेकेन्ड: कालो हुँदै DRACO कार्ड
            if (i >= total - fps) {
                val q = (i - (total - fps)).toFloat() / fps
                tintPaint.color = Color.BLACK
                tintPaint.alpha = min(255, (q * 3f * 255).toInt())
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tintPaint)
                outroPaint.alpha = (255 * min(1f, q * 2f)).toInt()
                val jitter = if (i % 5 == 0) 6f else 0f
                val ow = outroPaint.measureText(label)
                canvas.drawText(label, (w - ow) / 2f + jitter, h / 2f, outroPaint)
            }

            surface.unlockCanvasAndPost(canvas)
            drain(false)
            if (i % fps == 0) {
                progress("Making video... " + (i * 100 / total) + "%" + beatNote)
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
