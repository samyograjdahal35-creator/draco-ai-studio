package com.draco.studio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

fun extractAudio(context: Context, uri: Uri): File {
    val ex = MediaExtractor()
    ex.setDataSource(context, uri, null)
    var audioIndex = -1
    for (i in 0 until ex.trackCount) {
        val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
        if (mime.startsWith("audio/")) {
            audioIndex = i
            break
        }
    }
    if (audioIndex < 0) {
        ex.release()
        throw Exception("NO_AUDIO")
    }
    val format = ex.getTrackFormat(audioIndex)
    ex.selectTrack(audioIndex)
    val file = File(context.cacheDir, "draco_song.m4a")
    if (file.exists()) file.delete()
    val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        val track = muxer.addTrack(format)
        muxer.start()
        val buf = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buf.clear()
            val size = ex.readSampleData(buf, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = ex.sampleTime
            info.flags = ex.sampleFlags
            muxer.writeSampleData(track, buf, info)
            ex.advance()
        }
        muxer.stop()
    } finally {
        muxer.release()
        ex.release()
    }
    return file
}
