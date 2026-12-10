package com.draco.studio

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

const val CF_TOKEN_KEY = "cf_token"
const val CF_ACCOUNT_KEY = "cf_account"

fun planFromSong(key: String, file: File): String {
    if (file.length() > 12 * 1024 * 1024) throw Exception("The song audio is too big for now.")
    val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    val prompt = "Listen to this song carefully. Reply in plain text with these parts:\n" +
        "1) Language of the song.\n" +
        "2) Mood in three words.\n" +
        "3) The lyrics written in ROMAN letters (English alphabet, as people would type " +
        "them in a chat), never in Devanagari or any other script. " +
        "One line per row, each row starting with the start time in this format: " +
        "0:05 Lyric words here. Use minutes:seconds. Keep each lyric line short.\n" +
        "4) One boy and one girl for a story. Write exactly two lines, " +
        "one starting with 'Boy:' and one starting with 'Girl:', " +
        "each with hair, clothes and age.\n" +
        "5) Eight scenes for an anime music video. Write exactly eight lines, " +
        "each starting with 'Scene 1:', 'Scene 2:' and so on up to 'Scene 8:'. " +
        "Each scene is one short English sentence for an image generator, " +
        "using the same boy and girl, with the characters in the centre of the picture.\n" +
        "6) The best font style for this mood, in a few words."
    return askGemini(key, listOf(Msg(true, prompt)), Attach("audio/mp4", b64, "🎵 Song"))
}

fun findLine(text: String, word: String): String {
    val re = Regex("^\\W*" + word + "\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)
    for (line in text.lines()) {
        val m = re.find(line.trim())
        if (m != null) return m.groupValues[1].trim()
    }
    return ""
}

fun findScenes(text: String): List<String> {
    val re = Regex("^\\W*scene\\s*\\d+\\s*[:.\\-]\\s*(.+)$", RegexOption.IGNORE_CASE)
    val list = ArrayList<String>()
    for (line in text.lines()) {
        val m = re.find(line.trim())
        if (m != null) list.add(m.groupValues[1].trim())
    }
    return list
}

fun parseLyrics(text: String): List<LyricLine> {
    val re = Regex("^\\W*(\\d{1,2}):(\\d{2})(?:[.,]\\d+)?\\W*\\s*(.*\\S)\\s*$")
    val list = ArrayList<LyricLine>()
    for (line in text.lines()) {
        val m = re.find(line.trim())
        if (m != null) {
            val mins = m.groupValues[1].toInt()
            val secs = m.groupValues[2].toInt()
            val words = m.groupValues[3].trim()
            if (words.any { it.isLetter() }) {
                list.add(LyricLine(mins * 60f + secs, words))
            }
        }
    }
    return list.sortedBy { it.startSec }
}

@Composable
fun LyricsPanel(prefs: SharedPreferences, onClose: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("Choose a video that has your song in it.") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var songFile by remember { mutableStateOf<File?>(null) }
    val pictures = remember { mutableStateListOf<Bitmap>() }
    val handler = remember { Handler(Looper.getMainLooper()) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null && !busy) {
            busy = true
            result = ""
            songFile = null
            pictures.clear()
            status = "Taking the song out of the video..."
            val key = prefs.getString("key", "") ?: ""
            Thread {
                var text = ""
                var msg = ""
                var song: File? = null
                try {
                    val file = extractAudio(context, uri)
                    song = file
                    val mb = file.length() / 1024 / 1024
                    handler.post {
                        status = "Song ready ($mb MB). Draco is listening... (wait 1-2 minutes)"
                    }
                    text = planFromSong(key, file)
                    msg = "Done ✅ Now press Make photos."
                } catch (e: Throwable) {
                    msg = if (e.message == "NO_AUDIO") {
                        "This video has no sound."
                    } else {
                        "Error: " + (e.message ?: e.toString())
                    }
                }
                handler.post {
                    result = text
                    songFile = song
                    status = msg
                    busy = false
                }
            }.start()
        }
    }

    fun makePhotos() {
        if (busy || result.isEmpty()) return
        val token = prefs.getString(CF_TOKEN_KEY, "") ?: ""
        val account = prefs.getString(CF_ACCOUNT_KEY, "") ?: ""
        if (token.isBlank() || account.isBlank()) {
            status = "Cloudflare token or ID not found. Fill the ☁ box first."
            return
        }
        val scenes = findScenes(result)
        if (scenes.isEmpty()) {
            status = "No scenes found in the plan. Choose the video again."
            return
        }
        val boy = findLine(result, "boy")
        val girl = findLine(result, "girl")
        busy = true
        pictures.clear()
        Thread {
            var msg = ""
            try {
                for ((i, scene) in scenes.withIndex()) {
                    handler.post { status = "Making photo ${i + 1} of ${scenes.size}..." }
                    val prompt = "high quality anime style illustration, 2D cel shading, " +
                        "clean line art, vibrant colors, cinematic lighting, " +
                        "detailed painted background, Japanese anime movie look, " +
                        "not photorealistic, not a photo, characters in the centre. " +
                        "Characters: a boy (" + boy + ") and a girl (" + girl + "). " +
                        "Scene: " + scene
                    var bmp: Bitmap? = null
                    var last: Exception? = null
                    for (attempt in 1..2) {
                        try {
                            bmp = makeImageCloudflare(token, account, prompt)
                            break
                        } catch (e: Exception) {
                            last = e
                        }
                    }
                    if (bmp == null) throw last ?: Exception("Photo failed")
                    savePicture(context, bmp)
                    val done = bmp
                    handler.post { pictures.add(done) }
                }
                msg = "All photos ready ✅ Now press Make video."
            } catch (e: Throwable) {
                msg = "Error: " + (e.message ?: e.toString())
            }
            handler.post {
                status = msg
                busy = false
            }
        }.start()
    }

    fun makeVideoNow() {
        val song = songFile
        if (busy || song == null || pictures.isEmpty()) return
        val list = pictures.toList()
        val lyrics = parseLyrics(result)
        busy = true
        Thread {
            var msg = ""
            try {
                val f = makeLyricsVideo(context, list, song, lyrics) { s ->
                    handler.post { status = s }
                }
                val ok = saveVideo(context, f)
                f.delete()
                msg = if (ok) {
                    "Video ready ✅ (saved in Movies/Draco) · lyrics lines: " + lyrics.size
                } else {
                    "Video was made but could not be saved."
                }
            } catch (e: Throwable) {
                msg = "Error: " + (e.message ?: e.toString())
            }
            handler.post {
                status = msg
                busy = false
            }
        }.start()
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
            Row(modifier = Modifier.padding(top = 8.dp)) {
                Button(
                    onClick = { makePhotos() },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7B4DFF))
                ) { Text("Make photos", color = Color.White) }
                if (pictures.isNotEmpty() && songFile != null) {
                    Button(
                        onClick = { makeVideoNow() },
                        enabled = !busy,
                        modifier = Modifier.padding(start = 8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1FA85A))
                    ) { Text("Make video", color = Color.White) }
                }
            }
        }
        for (p in pictures) {
            Image(
                bitmap = p.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            )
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
