package com.draco.studio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// गीतको असली ताल: BPM, हरेक beat को समय, ठूला प्रहार (hit), र जोश (0..1)
class BeatInfo(
    val bpm: Float,
    val beats: List<Float>,
    val hits: List<Float>,
    val loud: FloatArray,
    val loudRate: Float
) {
    // यो समयमा गीत कति जोशिलो छ (0 = शान्त, 1 = धेरै ठूलो आवाज)
    fun loudAt(sec: Float): Float {
        if (loud.isEmpty()) return 0.5f
        val i = (sec * loudRate).toInt().coerceIn(0, loud.size - 1)
        return loud[i]
    }
}

// गीतको फाइल सुनेर ताल निकाल्ने। केही गडबड भए null फर्कन्छ (तब पुरानै तरिका चल्छ)
fun analyzeBeats(file: File): BeatInfo? {
    val fullL = ArrayList<Float>()
    val lowL = ArrayList<Float>()
    val highL = ArrayList<Float>()
    var fps = 100f
    val ex = MediaExtractor()
    var codec: MediaCodec? = null
    try {
        ex.setDataSource(file.absolutePath)
        var track = -1
        var found: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val m = f.getString(MediaFormat.KEY_MIME) ?: ""
            if (m.startsWith("audio/")) {
                track = i
                found = f
                break
            }
        }
        val fmt = found ?: return null
        if (track < 0) return null
        ex.selectTrack(track)
        val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return null
        val dec = MediaCodec.createDecoderByType(mime)
        codec = dec
        dec.configure(fmt, null, null, 0)
        dec.start()

        var sampleRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            44100
        }
        var channels = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            2
        }
        var hop = max(1, sampleRate / 100)
        var alpha = min(0.5f, (2.0 * Math.PI * 150.0 / sampleRate).toFloat())
        fps = sampleRate.toFloat() / hop

        var accAll = 0.0
        var accLow = 0.0
        var accHigh = 0.0
        var cnt = 0
        var lp = 0f
        var prev = 0f
        val maxFrames = 36000
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var guard = 0
        while (!outputDone && guard < 300000) {
            guard++
            if (fullL.size >= maxFrames) break
            if (!inputDone) {
                val inIdx = dec.dequeueInputBuffer(10000)
                if (inIdx >= 0) {
                    val ib = dec.getInputBuffer(inIdx)
                    val size = if (ib != null) ex.readSampleData(ib, 0) else -1
                    if (size < 0) {
                        dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        dec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val outIdx = dec.dequeueOutputBuffer(info, 10000)
            if (outIdx >= 0) {
                val ob = dec.getOutputBuffer(outIdx)
                if (ob != null && info.size > 0) {
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                    val total = sb.remaining()
                    var p = 0
                    while (p + channels <= total) {
                        var sum = 0f
                        for (c in 0 until channels) {
                            sum += sb.get(p + c).toFloat()
                        }
                        p += channels
                        val x = sum / channels / 32768f
                        lp += alpha * (x - lp)
                        val hi = x - prev
                        prev = x
                        accAll += (x * x).toDouble()
                        accLow += (lp * lp).toDouble()
                        accHigh += (hi * hi).toDouble()
                        cnt++
                        if (cnt >= hop) {
                            fullL.add(sqrt(accAll / cnt).toFloat())
                            lowL.add(sqrt(accLow / cnt).toFloat())
                            highL.add(sqrt(accHigh / cnt).toFloat())
                            accAll = 0.0
                            accLow = 0.0
                            accHigh = 0.0
                            cnt = 0
                        }
                    }
                }
                dec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val of = dec.outputFormat
                if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                hop = max(1, sampleRate / 100)
                alpha = min(0.5f, (2.0 * Math.PI * 150.0 / sampleRate).toFloat())
                fps = sampleRate.toFloat() / hop
            }
        }
    } catch (e: Throwable) {
        return null
    } finally {
        try { codec?.stop() } catch (e: Throwable) { }
        try { codec?.release() } catch (e: Throwable) { }
        ex.release()
    }
    if (fullL.size < 300) return null
    return try {
        buildBeatInfo(fullL.toFloatArray(), lowL.toFloatArray(), highL.toFloatArray(), fps)
    } catch (e: Throwable) {
        null
    }
}

private fun normalize(a: FloatArray): FloatArray {
    var m = 0f
    for (v in a) if (v > m) m = v
    if (m <= 0f) return a
    return FloatArray(a.size) { a[it] / m }
}

private fun buildBeatInfo(
    fullRaw: FloatArray,
    lowRaw: FloatArray,
    highRaw: FloatArray,
    fps: Float
): BeatInfo {
    val n = fullRaw.size
    val full = normalize(fullRaw)
    val low = normalize(lowRaw)
    val high = normalize(highRaw)

    // हरेक क्षणमा "नयाँ आवाज सुरु भयो" भन्ने बल (onset)
    val onset = FloatArray(n)
    for (i in 1 until n) {
        onset[i] = max(0f, low[i] - low[i - 1]) +
            0.7f * max(0f, high[i] - high[i - 1]) +
            0.8f * max(0f, full[i] - full[i - 1])
    }
    val sm = FloatArray(n)
    for (i in 0 until n) {
        var s = 0f
        var c = 0
        for (k in -1..1) {
            val j = i + k
            if (j in 0 until n) {
                s += onset[j]
                c++
            }
        }
        sm[i] = s / c
    }

    // BPM: ६० देखि १८० को बीचमा सबैभन्दा मिल्ने दोहोरिने दूरी
    val lagMin = max(2, (fps * 60f / 180f).toInt())
    val lagMax = max(lagMin + 2, (fps * 60f / 60f).toInt())
    val ac = FloatArray(lagMax + 2)
    for (lag in (lagMin - 1)..(lagMax + 1)) {
        var s = 0f
        var i = 0
        while (i + lag < n) {
            s += sm[i] * sm[i + lag]
            i++
        }
        ac[lag] = s
    }
    var bestLag = lagMin
    var bestScore = -1f
    for (lag in lagMin..lagMax) {
        val bpmHere = 60f * fps / lag
        val r = ln(bpmHere / 120f) / 0.6f
        val score = ac[lag] * exp(-0.5f * r * r)
        if (score > bestScore) {
            bestScore = score
            bestLag = lag
        }
    }
    var period = bestLag.toFloat()
    if (bestLag > lagMin && bestLag < lagMax) {
        val a = ac[bestLag - 1]
        val b = ac[bestLag]
        val c = ac[bestLag + 1]
        val den = a - 2f * b + c
        if (abs(den) > 0.000001f) period = bestLag + 0.5f * (a - c) / den
    }
    period = period.coerceIn(lagMin.toFloat(), lagMax.toFloat())
    val bpm = 60f * fps / period

    // beat को सुरुको स्थान (phase) र हरेक beat
    val p0 = max(1, ceil(period).toInt())
    var bestPhase = 0
    var bestPhaseScore = -1f
    for (ph in 0 until p0) {
        var s = 0f
        var pos = ph.toFloat()
        while (pos < n) {
            s += sm[pos.toInt()]
            pos += period
        }
        if (s > bestPhaseScore) {
            bestPhaseScore = s
            bestPhase = ph
        }
    }
    val beats = ArrayList<Float>()
    val win = max(2, (period * 0.12f).toInt())
    var expect = bestPhase.toFloat()
    while (expect < n) {
        val c = expect.toInt()
        var bi = c
        var bv = -1f
        for (j in max(0, c - win)..min(n - 1, c + win)) {
            if (sm[j] > bv) {
                bv = sm[j]
                bi = j
            }
        }
        val pos = (expect + bi) / 2f
        beats.add(pos / fps)
        expect = pos + period
    }

    // ठूला प्रहार (drum hit / bass drop)
    var mean = 0f
    for (v in sm) mean += v
    mean /= n
    var variance = 0f
    for (v in sm) variance += (v - mean) * (v - mean)
    val std = sqrt(variance / n)
    val threshold = mean + 2.0f * std
    val hits = ArrayList<Float>()
    var lastHit = -10f
    for (i in 1 until n - 1) {
        if (sm[i] > threshold && sm[i] >= sm[i - 1] && sm[i] >= sm[i + 1]) {
            val t = i / fps
            if (t - lastHit >= 0.35f) {
                hits.add(t)
                lastHit = t
            }
        }
    }

    // हरेक आधा सेकेन्डको जोश (आवाजको ठूलोपन)
    val step = max(1, (fps / 2f).toInt())
    val cnt = max(1, n / step)
    val raw = FloatArray(cnt)
    for (k in 0 until cnt) {
        var s = 0f
        var c = 0
        for (i in (k * step) until min(n, (k + 1) * step)) {
            s += fullRaw[i]
            c++
        }
        raw[k] = if (c > 0) s / c else 0f
    }
    val sorted = raw.sortedArray()
    val ref = sorted[min(cnt - 1, (cnt * 0.95f).toInt())]
    val rough = FloatArray(cnt) {
        if (ref > 0f) (raw[it] / ref).coerceIn(0f, 1f) else 0.5f
    }
    val loud = FloatArray(cnt)
    for (k in 0 until cnt) {
        var s = 0f
        var c = 0
        for (d in -1..1) {
            val j = k + d
            if (j in 0 until cnt) {
                s += rough[j]
                c++
            }
        }
        loud[k] = s / c
    }
    return BeatInfo(bpm, beats, hits, loud, fps / step)
}
