package com.draco.studio

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val MODEL = "gemini-4-hydrogen"

data class Msg(
    val fromUser: Boolean,
    val text: String,
    val isError: Boolean = false,
    val photo: String? = null
)

private fun loadPhoto(context: Context, uri: Uri): String? {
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
    return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

private fun askGemini(key: String, history: List<Msg>): String {
    val contents = JSONArray()
    for ((index, m) in history.withIndex()) {
        val parts = JSONArray()
        if (m.photo != null && index == history.lastIndex) {
            val data = JSONObject()
                .put("mimeType", "image/jpeg")
                .put("data", m.photo)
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
        conn.readTimeout = 90000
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
fun Bubble(m: Msg) {
    val bg = when {
        m.isError -> Color(0xFF4A1515)
        m.fromUser -> Color(0xFF3B1F6B)
        else -> Color(0xFF1E1E1E)
    }
    val shown = (if (m.photo != null) "📷 " else "") + m.text
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = if (m.fromUser) Arrangement.End else Arrangement.Start
    ) {
        Text(
            text = shown,
            color = Color.White,
            fontSize = 16.sp,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(bg)
                .padding(12.dp)
        )
    }
}

@Composable
fun ChatScreen(prefs: SharedPreferences) {
    val context = LocalContext.current
    var apiKey by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
    var keyInput by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf<String?>(null) }
    var photoLoading by remember { mutableStateOf(false) }
    val messages = remember { mutableStateListOf<Msg>() }
    val listState = rememberLazyListState()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            photoLoading = true
            Thread {
                val result = try {
                    loadPhoto(context, uri)
                } catch (e: Exception) {
                    null
                }
                Handler(Looper.getMainLooper()).post {
                    photo = result
                    photoLoading = false
                }
            }.start()
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    fun send() {
        val text = input.trim()
        val p = photo
        if ((text.isEmpty() && p == null) || loading || photoLoading) return
        val shown = if (text.isEmpty()) "Describe this photo." else text
        messages.add(Msg(true, shown, false, p))
        input = ""
        photo = null
        loading = true
        val history = messages.filter { !it.isError }.toList()
        val key = apiKey
        Thread {
            val reply = try {
                Msg(false, askGemini(key, history))
            } catch (e: Exception) {
                Msg(false, e.message ?: "Something went wrong. Is the internet on?", true)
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
                    items(messages) { m -> Bubble(m) }
                }
            }
            if (loading) {
                Text(
                    "Draco is thinking...",
                    color = Color(0xFFB48CFF),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            if (photoLoading) {
                Text(
                    "Getting your photo ready...",
                    color = Color(0xFFB48CFF),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            }
            if (photo != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("📷 Photo ready to send", color = Color(0xFFB48CFF), fontSize = 14.sp)
                    TextButton(onClick = { photo = null }) {
                        Text("Remove", color = Color(0xFFFF4D2E))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { picker.launch("image/*") }) {
                    Text("📎", fontSize = 24.sp)
                }
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Message Draco") },
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { send() },
                    enabled = !loading && !photoLoading,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4D2E)),
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("Send", color = Color.White) }
            }
        }
    }
}
