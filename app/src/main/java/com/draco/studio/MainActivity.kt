package com.draco.studio

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    var showCf by remember { mutableStateOf(false) }
    var showLv by remember { mutableStateOf(false) }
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
                Msg(false, "Here is your picture.", false, null, drawPicture(prefs, eng))
            } catch (e: Throwable) {
                Msg(false, e.message ?: "Could not make the picture. Is the internet on?", true)
            }
            Handler(Looper.getMainLooper()).post {
                messages.add(reply)
                loading = false
            }
        }.start()
    }

    fun makeVid() {
        if (loading || attachLoading) return
        val pic = messages.lastOrNull { it.image != null }?.image
        if (pic == null) {
            attachError = "First make a picture with 🎨, then press 🎞."
            return
        }
        attachError = ""
        notice = ""
        busyText = "Draco is making the video... (wait a little)"
        loading = true
        Thread {
            var ok = false
            var err = ""
            try {
                ok = makeAndSaveVideo(context, pic)
                if (!ok) err = "Could not save the video."
            } catch (e: Throwable) {
                err = "Video error: " + (e.message ?: e.toString())
            }
            Handler(Looper.getMainLooper()).post {
                if (ok) notice = "Video saved ✅ Open Gallery → Movies → Draco"
                if (err.isNotEmpty()) attachError = err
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
        } else if (showCf) {
            CloudflarePanel(prefs) { showCf = false }
        } else if (showLv) {
            LyricsPanel(prefs) { showLv = false }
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
                }
                TextButton(onClick = { videoPicker.launch("video/*") }) {
                    Text("🎬", fontSize = 24.sp)
                }
                TextButton(onClick = { audioPicker.launch("audio/*") }) {
                    Text("🎵", fontSize = 24.sp)
                }
                TextButton(onClick = { draw() }) {
                    Text("🎨", fontSize = 24.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { makeVid() }) {
                    Text("🎞", fontSize = 24.sp)
                }
                TextButton(onClick = { showLv = true }) {
                    Text("🎼", fontSize = 24.sp)
                }
                TextButton(onClick = { showCf = true }) {
                    Text("☁", fontSize = 24.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("Message Draco") },
                    colors = fieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { send() },
                    enabled = !loading && !attachLoading,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4D2E)),
                    modifier = Modifier.padding(start = 8.dp)
                ) { Text("Send", color = Color.White) }
            }
        }
    }
}
