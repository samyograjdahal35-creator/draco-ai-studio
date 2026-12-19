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
import kotlin.math.roundToInt

const val CF_TOKEN_KEY = "cf_token"
const val CF_ACCOUNT_KEY = "cf_account"
const val MAX_SCENES = 12

// गीतको लम्बाइ हेरेर कति दृश्य चाहिन्छ (लगभग हरेक २.५ सेकेन्डमा एउटा, ५ देखि १२)
fun sceneCountFor(file: File): Int {
    val sec = try {
        songDurationUs(file) / 1000000f
    } catch (e: Throwable) {
        24f
    }
    return (sec / 2.5f).roundToInt().coerceIn(5, MAX_SCENES)
}

fun planFromSong(key: String, file: File): String {
    if (file.length() > 12 * 1024 * 1024) throw Exception("The song audio is too big for now.")
    val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    val n = sceneCountFor(file)
    val prompt = "Listen to this song carefully. Reply in plain text with these parts, " +
        "numbered 1 to 12:\n" +
        "1) Language of the song.\n" +
        "2) Mood in three words.\n" +
        "3) The lyrics written in ROMAN letters (English alphabet, as people would type " +
        "them in a chat), never in Devanagari or any other script. " +
        "One line per row, each row starting with the start time in this format: " +
        "0:05 Lyric words here. Use minutes:seconds. Keep each lyric line short.\n" +
        "4) Whose feelings does the song express? Write exactly one line: " +
        "'Narrator: boy' or 'Narrator: girl' or 'Narrator: both'.\n" +
        "5) One boy and one girl for a story. Write exactly two lines, " +
        "one starting with 'Boy:' and one starting with 'Girl:', " +
        "each with hair, clothes and age.\n" +
        "6) Exactly " + n + " scenes for an anime music video, in the same order as the song. " +
        "Write exactly " + n + " lines, each starting with 'Scene 1:', 'Scene 2:' and so on " +
        "up to 'Scene " + n + ":'. " +
        "Each scene is one short English sentence for an image generator, " +
        "using the same boy and girl, with the characters in the centre of the picture. " +
        "Make each scene look different (place, light, pose). " +
        "If the narrator is the boy, most scenes must focus on the boy's face, feelings " +
        "and surroundings, and the girl appears only in memories or far away. " +
        "If the narrator is the girl, do the same for the girl. " +
        "If both, show both equally. Show emotion clearly in every scene.\n" +
        "7) The best look for the lyrics text. Write exactly one line: " +
        "'Font: word' where word is ONE of: romantic, sad, neon, retro, bold, elegant, fire. " +
        "romantic is for love songs, sad for heartbreak, neon for party or fast songs, " +
        "retro for old songs, bold for punchy hook songs, elegant for calm songs, " +
        "fire for intense passionate songs.\n" +
        "8) The best scene changes for this mood. Write exactly one line: " +
        "'Transitions: word, word, word, word, word, word' with 5 to 8 words chosen only from: " +
        "fade, heart, slide, train, zoom, whip, glitch, glow, flash, circle, wipe, blinds, " +
        "spin, dip, sparkle, pushup, doors, diamond, clock, burn. " +
        "Use heart, glow, sparkle, circle, diamond for love; " +
        "dip, fade, slide, doors for sadness; whip, glitch, flash, spin, burn for energy; " +
        "train, wipe, blinds, pushup, clock for journeys and separation.\n" +
        "9) The best effects laid over the video. Write exactly one line: " +
        "'Effects: word, word' with 1 to 3 words chosen only from: " +
        "rain, dust, grain, vignette, sakura, bokeh, lightleak, stars. " +
        "rain for rainy, monsoon or sad songs; dust for dreamy or romantic songs; " +
        "grain for old or nostalgic songs; vignette for dark or emotional songs; " +
        "sakura for gentle, spring or romantic songs; bokeh for night, city or dreamy songs; " +
        "lightleak for warm memories; stars for night and longing.\n" +
        "10) The colour mood. Write exactly one line: 'Grade: warm' or 'Grade: cool' " +
        "or 'Grade: none'. warm for love and nostalgia, cool for sadness and night.\n" +
        "11) Split the song into 3 to 8 sections (intro, verse, chorus, bridge, outro). " +
        "Write one line per section, exactly like this: 'Section 1: 0:00-0:20 calm'. " +
        "After the time range write ONE word: calm (soft, slow, sad or quiet part), " +
        "medium (steady part) or intense (loud, fast, emotional high point or chorus). " +
        "The sections must cover the whole song from 0:00 to the end.\n" +
        "12) Understand what the lyrics MEAN, then choose the one editing style that fits " +
        "the whole song. Write exactly one line: 'Edit: word' where word is ONE of: " +
        "dreamy, sad, hype, nostalgic, cinematic, playful. " +
        "dreamy is for love, romance and sweet longing; " +
        "sad is for heartbreak, loss, tears, separation and pain; " +
        "hype is for party, dance, confidence and fast energetic beats; " +
        "nostalgic is for memories, old days, home, village and old-style songs; " +
        "cinematic is for epic stories, journeys, devotion and serious powerful songs; " +
        "playful is for cheerful, fun, friendship and light flirting songs. " +
        "Choose by the meaning of the words and the feeling, not only by the speed."
    return askGemini(key, listOf(Msg(true, prompt)), Attach("audio/mp4", b64, "🎵 Song"))
}

fun findLine(text: String, word: String): String {
    val re = Regex("^[^A-Za-z]*" + word + "\\s*[:\\-]\\s*(.+)$", RegexOption.IGNORE_CASE)
    for (line in text.lines()) {
        val m = re.find(line.trim())
        if (m != null) return m.groupValues[1].replace("*", "").trim()
    }
    return ""
}

fun findScenes(text: String): List<String> {
    val re = Regex("^[^A-Za-z]*scene\\s*\\d+\\s*[:.\\-]\\s*(.+)$", RegexOption.IGNORE_CASE)
    val list = ArrayList<String>()
    for (line in text.lines()) {
        val m = re.find(line.trim())
        if (m != null) list.add(m.groupValues[1].replace("*", "").trim())
    }
    return list.take(MAX_SCENES)
}

fun findLook(text: String): String {
    val value = findLine(text, "font").lowercase()
    for (name in ALL_LOOKS) {
        if (value.contains(name)) return name
    }
    return "elegant"
}

// Gemini ले गीतको अर्थ बुझेर छानेको edit style (भेटिएन भने cinematic)
fun findEdit(text: String): String {
    val value = findLine(text, "edit").lowercase()
    for (name in ALL_EDITS) {
        if (value.contains(name)) return name
    }
    return "cinematic"
}

fun findStyles(text: String): List<String> {
    val value = findLine(text, "transitions").lowercase()
    val list = ArrayList<String>()
    for (part in value.split(",", " ", "/")) {
        val word = part.filter { it.isLetter() }
        if (word in ALL_STYLES && word !in list) list.add(word)
    }
    return list
}

fun findEffects(text: String): List<String> {
    val value = findLine(text, "effects").lowercase()
    val list = ArrayList<String>()
    for (part in value.split(",", " ", "/")) {
        val word = part.filter { it.isLetter() }
        if (word in ALL_EFFECTS && word !in list) list.add(word)
    }
    return list
}

fun findGrade(text: String): String {
    val value = findLine(text, "grade").lowercase()
    if (value.contains("warm")) return "warm"
    if (value.contains("cool")) return "cool"
    return "none"
}

fun findNarrator(text: String): String {
    val value = findLine(text, "narrator").lowercase()
    if (value.contains("both")) return "both"
    if (value.contains("girl")) return "girl"
    if (value.contains("boy")) return "boy"
    return "both"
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
    // भिडियोको आकार: false = उभो 9:16, true = चौडा 16:9
    var wide by remember { mutableStateOf(false) }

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
                    msg = "Done ✅ Edit style: " + findEdit(text) +
                        " · Scenes: " + findScenes(text).size +
                        " · Font: " + findLook(text) +
                        " · Narrator: " + findNarrator(text) +
                        " · Transitions: " + findStyles(text).size +
                        " · Effects: " + findEffects(text).joinToString(",") +
                        " · Grade: " + findGrade(text) +
                        " · Sections: " + parseSections(text).size +
                        ". Now press Make photos."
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
        val narrator = findNarrator(result)
        val focus = when (narrator) {
            "boy" -> " Main focus: the boy's face and feelings, the girl is less visible."
            "girl" -> " Main focus: the girl's face and feelings, the boy is less visible."
            else -> ""
        }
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
                        "Scene: " + scene + "." + focus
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
                msg = "All " + scenes.size + " photos ready ✅ Now press Make video."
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
        val styles = findStyles(result)
        val look = findLook(result)
        val effectNames = findEffects(result)
        val grade = findGrade(result)
        val sections = parseSections(result)
        val edit = findEdit(result)
        val isWide = wide
        busy = true
        Thread {
            var msg = ""
            try {
                val f = makeLyricsVideo(
                    context, list, song, lyrics, styles, look, effectNames, grade, sections, edit, isWide
                ) { s ->
                    handler.post { status = s }
                }
                val ok = saveVideo(context, f)
                f.delete()
                msg = if (ok) {
                    "Video ready ✅ (saved in Movies/Draco) · edit style: " + edit +
                        " · shape: " + (if (isWide) "16:9" else "9:16") + " · Full HD" +
                        " · photos: " + list.size +
                        " · lyrics: " + lyrics.size +
                        " · font: " + look + " · effects: " + effectNames.joinToString(",") +
                        " · sections: " + sections.size +
                        " · transitions: " + styles.joinToString(",")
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
        Text(
            "Video shape:",
            color = Color.White,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 12.dp)
        )
        Row(modifier = Modifier.padding(top = 4.dp)) {
            Button(
                onClick = { if (!busy) wide = false },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (!wide) Color(0xFFFF4D2E) else Color(0xFF3B1F6B)
                )
            ) { Text("9:16 Tall", color = Color.White) }
            Button(
                onClick = { if (!busy) wide = true },
                modifier = Modifier.padding(start = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (wide) Color(0xFFFF4D2E) else Color(0xFF3B1F6B)
                )
            ) { Text("16:9 Wide", color = Color.White) }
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
