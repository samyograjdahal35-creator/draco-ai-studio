package com.draco.studio

import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

fun planFromSong(key: String, file: File): String {
    if (file.length() > 12 * 1024 * 1024) throw Exception("The song audio is too big for now.")
    val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    val prompt = "Listen to this song carefully. Reply in plain text with these parts:\n" +
        "1) Language of the song.\n" +
        "2) Mood in three words.\n" +
        "3) The lyrics, one line per row, each row starting with the start time in seconds. " +
        "Write the lyrics in the original script.\n" +
        "4) One boy and one girl for a story, each described in one line " +
        "(hair, clothes, age).\n" +
        "5) Eight scenes for an anime music video, each one short English sentence " +
        "for an image generator, using the same boy and girl.\n" +
        "6) The best font style for this mood, in a few words."
    return askGemini(key, listOf(Msg(true, prompt)), Attach("audio/mp4", b64, "🎵 Song"))
}

@Composable
fun LyricsPanel(prefs: SharedPreferences, onClose: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("Choose a video that has your song in it.") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null && !busy) {
            busy = true
            result = ""
            status = "Taking the song out of the video..."
            val key = prefs.getString("key", "") ?: ""
            Thread {
                var text = ""
                var msg = ""
                try {
                    val file = extractAudio(context, uri)
                    val mb = file.length() / 1024 / 1024
                    Handler(Looper.getMainLooper()).post {
                        status = "Song ready ($mb MB). Draco is listening... (wait 1-2 minutes)"
                    }
                    text = planFromSong(key, file)
                    msg = "Done ✅"
                } catch (e: Throwable) {
                    msg = if (e.message == "NO_AUDIO") {
                        "This video has no sound."
                    } else {
                        "Error: " + (e.message ?: e.toString())
                    }
                }
                Handler(Looper.getMainLooper()).post {
                    result = text
                    status = msg
                    busy = false
                }
            }.start()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 12.dp)
    ) {
        Text("🎼 Lyrics Video", color = Color.White, fontSize = 18.sp)
        Text(
            status,
            color = Color(0xFFB48CFF),
            fontSize = 14.sp,
            modifier = Modifier.padding(vertical = 8.dp)
        )
        Row {
            Button(
                onClick = { if (!busy) picker.launch("video/*") },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF4D2E))
            ) { Text("Choose video", color = Color.White) }
            TextButton(onClick = { onClose() }) {
                Text("Close", color = Color(0xFFB48CFF))
            }
        }
        if (result.isNotEmpty()) {
            Text(
                result,
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
    }
}
