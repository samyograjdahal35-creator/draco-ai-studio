package com.draco.studio

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

const val MODEL = "gemini-3.5-flash-lite"
const val MAX_BYTES = 10 * 1024 * 1024

data class Msg(
    val fromUser: Boolean,
    val text: String,
    val isError: Boolean = false,
    val tag: String? = null,
    val image: Bitmap? = null
)

data class Attach(
    val mime: String,
    val data: String,
    val tag: String
)

fun loadImage(context: Context, uri: Uri): Attach? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, opts)
    } ?: return null
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    return Attach("image/jpeg", b64, "📷 Photo")
}

fun loadMedia(context: Context, uri: Uri, kind: String): Attach {
    val type = context.contentResolver.getType(uri)
    val mime = if (type != null && type.startsWith(kind + "/")) {
        type
    } else if (kind == "video") {
        "video/mp4"
    } else {
        "audio/mpeg"
    }
    val out = ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    val stream = context.contentResolver.openInputStream(uri)
        ?: throw Exception("CANNOT_OPEN")
    stream.use { input ->
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) throw Exception("TOO_BIG")
        }
    }
    val tag = if (kind == "video") "🎬 Video" else "🎵 Song"
    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    return Attach(mime, b64, tag)
}

// Gemini लाई सोध्छ। 503 / 500 / 429 आए आफैं ३ पटकसम्म फेरि प्रयास गर्छ।
fun askGemini(key: String, history: List<Msg>, attach: Attach?): String {
    var lastError: Exception? = null
    for (attempt in 1..3) {
        try {
            return askGeminiOnce(key, history, attach)
        } catch (e: Exception) {
            lastError = e
            val msg = e.message ?: ""
            val retryable = msg.startsWith("Error 503") ||
                msg.startsWith("Error 500") ||
                msg.startsWith("Error 429")
            if (!retryable || attempt == 3) break
            Thread.sleep(attempt * 3000L)
        }
    }
    throw lastError ?: Exception("Unknown error")
}

fun askGeminiOnce(key: String, history: List<Msg>, attach: Attach?): String {
    val contents = JSONArray()
    for ((index, m) in history.withIndex()) {
        val parts = JSONArray()
        if (attach != null && index == history.lastIndex) {
            val data = JSONObject()
                .put("mimeType", attach.mime)
                .put("data", attach.data)
            parts.put(JSONObject().put("inlineData", data))
        }
        parts.put(JSONObject().put("text", m.text))
        val item = JSONObject()
            .put("role", if (m.fromUser) "user" else "model")
            .put("parts", parts)
        contents.put(item)
    }
    val body = JSONObject().put("contents", contents).toString()
    val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent")
    val conn = url.openConnection() as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.connectTimeout = 20000
        conn.readTimeout = 180000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key.trim())
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) {
            throw Exception("Error " + code + ": " + text.take(300))
        }
        val parts = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            sb.append(parts.getJSONObject(i).optString("text", ""))
        }
        return sb.toString().ifBlank { "(empty answer)" }
    } finally {
        conn.disconnect()
    }
}

fun englishPrompt(key: String, text: String): String {
    if (text.all { it.code < 128 }) return text
    val ask = listOf(
        Msg(
            true,
            "Translate this into one short English sentence for an image generator. " +
                "Reply with only that sentence: " + text
        )
    )
    return askGemini(key, ask, null).trim()
}

fun makeImage(prompt: String): Bitmap {
    val seed = (System.currentTimeMillis() % 100000).toInt()
    val q = URLEncoder.encode(prompt, "UTF-8").replace("+", "%20")
    val address = "https://image.pollinations.ai/prompt/" + q +
        "?width=1024&height=1024&model=flux&nologo=true&seed=" + seed
    val conn = URL(address).openConnection() as HttpURLConnection
    try {
        conn.connectTimeout = 20000
        conn.readTimeout = 120000
        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            throw Exception("Image error " + code + ": " + err.take(200))
        }
        val bytes = conn.inputStream.use { it.readBytes() }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw Exception("Could not read the picture.")
    } finally {
        conn.disconnect()
    }
}

fun savePicture(context: Context, bmp: Bitmap): Boolean {
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "draco_" + System.currentTimeMillis() + ".jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Draco")
        }
    }
    val uri = context.contentResolver.insert(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        values
    ) ?: return false
    val ok = context.contentResolver.openOutputStream(uri)?.use {
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, it)
    } ?: false
    return ok
}
