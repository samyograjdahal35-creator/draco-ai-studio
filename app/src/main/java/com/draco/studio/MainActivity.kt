package com.draco.studio

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val MODEL = "gemini-4-hydrogen"
private const val MAX_BYTES = 10 * 1024 * 1024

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

private fun loadImage(context: Context, uri: Uri): Attach? {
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

private fun loadMedia(context: Context, uri: Uri, kind: String): Attach {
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

private fun askGemini(key: String, history: List<Msg>, attach: Attach?): String {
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
        conn.setRequestProperty("x-goog-api-key", key)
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

private fun englishPrompt(key: String, text: String): String {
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

private fun makeImage(prompt: String): Bitmap {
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

private fun savePicture(context: Context, bmp: Bitmap): Boolean {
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("draco", Context.MODE_PRIVATE)
        setContent { ChatScreen(prefs) }
    }
}

@Composable
fun fieldColors() = TextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedContainerColor = Color(0xFF1E1E1E),
    unfocusedContainerColor = Color(0xFF1E1E1E),
    cursorColor = Color(0xFFFF4D2E),
    focusedIndicatorColor = Color(0xFFB48CFF),
    unfocusedIndicatorColor = Color(0xFF444444),
    focusedPlaceholderColor = Color(0xFF888888),
    unfocusedPlaceholderColor = Color(0xFF888888)
)

@Composable
fun Bubble(m: Msg, onSave: (Bitmap) -> Unit) {
    val bg = when {
        m.isError -> Color(0xFF4A1515)
        m.fromUser -> Color(0xFF3B1F6B)
        else -> Color(0xFF1E1E1E)
    }
    val shown = (if (m.tag != null) m.tag + " " else "") + m.text
    val img = m.image
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .padding(12.dp)
        ) {
            if (img != null) {
                Image(
                    bitmap = img.asImageBitmap(),
                    contentDescription = "Picture",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
            Text(text = shown, color = Color.White, fontSize = 16.sp)
            if (img != null) {
                TextButton(onClick = { onSave(img) }) {
                    Text("💾 Save", color = Color(0xFFFF4D2E), fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
fun ChatScreen(prefs: SharedPreferences) {
    val context = LocalContext.current
    var apiKey by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var keyInput by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var busyText by remember { mutableStateOf("Draco is thinking...") }
    var attach by remember { mutableStateOf<Attach?>(null) }
    var attachLoading by remember { mutableStateOf(false) }
    var attachError by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<Msg>() }
    val listState = rememberLazyListState()

    fun prepare(uri: Uri?, kind: String) {
        if (uri == null) return
        attachLoading = true
        attachError = ""
        Thread {
            var result: Attach? = null
            var err = ""
            try {
                result = if (kind == "image") loadImage(context, uri) else loadMedia(context, uri, kind)
                if (result == null) err = "Could not open this file."
            } catch (e: Throwable) {
                err = if (e.message == "TOO_BIG") {
                    "File is too big. Please use a file under 10 MB."
                } else {
                    "Could not open this file."
                }
            }
            Handler(Looper.getMainLooper()).post {
                attach = result
                attachError = err
                attachLoading = false
            }
        }.start()
    }

    fun save(bmp: Bitmap) {
        notice = "Saving..."
        Thread {
            val ok = try {
                savePicture(context, bmp)
            } catch (e: Throwable) {
                false
            }
            Handler(Looper.getMainLooper()).post {
                notice = if (ok) {
                    "Saved ✅ Open Gallery → Pictures → Draco"
                } else {
                    "Could not save the picture."
                }
            }
        }.start()
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        prepare(uri, "image")
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        prepare(uri, "video")
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        prepare(uri, "audio")
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    fun send() {
        val text = input.trim()
        val a = attach
        if ((text.isEmpty() && a == null) || loading || attachLoading) return
        val shown = if (text.isEmpty() && a != null) {
            when (a.mime.substringBefore("/")) {
                "video" -> "Describe this video."
                "audio" -> "Listen to this song and tell me about it."
                else -> "Describe this photo."
            }
        } else {
            text
        }
        messages.add(Msg(true, shown, false, a?.tag))
        input = ""
        attach = null
        attachError = ""
        notice = ""
        busyText = "Draco is thinking..."
        loading = true
        val history = messages.filter { !it.isError }.toList()
        val key = apiKey
        Thread {
            val reply = try {
                Msg(false, askGemini(key, history, a))
            } catch (e: Throwable) {
                Msg(false, e.message ?: "Something went wrong. Is the internet on?", true)
            }
            Handler(Looper.getMainLooper()).post {
                messages.add(reply)
                loading = false
            }
        }.start()
    }

    fun draw() {
        val text = input.trim()
        if (loading || attachLoading) return
        if (text.isEmpty()) {
            attachError = "First write what picture you want, then press 🎨."
            return
        }
        attachError = ""
        notice = ""
        messages.add(Msg(true, text, false, "🎨"))
        input = ""
        busyText = "Draco is drawing... (wait a little)"
        loading = true
        val key = apiKey
        Thread {
            val reply = try {
                val eng = englishPrompt(key, text)
                Msg(false, "Here is your picture.", false, null, makeImage(eng))
            } catch (e: Throwable) {
                Msg(false, e.message ?: "Could not make the picture. Is the internet on?", true)
            }
            Handler(Looper.getMainLooper()).post {
                messages.add(reply)
                loading = false
            }
        }.start()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0A))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "🐉 DRACO AI STUDIO", color = Color(0xFFFF4D2E), fontSize = 20.sp)
            if (apiKey.isNotEmpty()) {
                TextButton(onClick = {
                    prefs.edit().remove("key").apply()
                    apiKey = ""
                }) { Text("Change key", color = Color(0xFFB48CFF)) }
            }
        }

        if (apiKey.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.Center
            ) {
                Text("Paste your Gemini key here.", color = Color.White, fontSize = 16.sp)
                Text(
                    "It stays only on this phone.",
                    color = Color(0xFF888888),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                TextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    placeholder = { Text("API key") },
                    singleLine = true,
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val k = keyInput.trim()
                        if (k.isNotEmpty()) {
                            prefs.edit().putString("key", k).apply()
                            apiKey = k
                            keyInput = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4D2E)),
                    modifier = Modifier.padding(top = 12.dp)
                ) { Text("Save key", color = Color.White) }
            }
        } else {
            if (messages.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Say hi to Draco 🐉", color = Color(0xFF888888), fontSize = 16.sp)
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    items(messages) { m -> Bubble(m) { bmp -> save(bmp) } }
                }
            }
            if (loading) {
                Text(
                    busyText,
                    color = Color(0xFFB48CFF),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            if (attachLoading) {
                Text(
                    "Getting your file ready...",
                    color = Color(0xFFB48CFF),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            if (attachError.isNotEmpty()) {
                Text(
                    attachError,
                    color = Color(0xFFFF4D2E),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            if (notice.isNotEmpty()) {
                Text(
                    notice,
                    color = Color(0xFF7CFC9A),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            val ready = attach
            if (ready != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(ready.tag + " ready to send", color = Color(0xFFB48CFF), fontSize = 14.sp)
                    TextButton(onClick = { attach = null }) {
                        Text("Remove", color = Color(0xFFFF4D2E))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { imagePicker.launch("image/*") }) {
                    Text("📎", fontSize = 24.sp)
                }                 ) { Text("Send", color = Color.White) }
            }
        }
    }
}
                
