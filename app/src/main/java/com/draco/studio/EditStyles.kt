package com.draco.studio

// गीतको अर्थ अनुसार edit को शैली। Gemini ले lyrics बुझेर एउटा छान्छ।
val ALL_EDITS = listOf("dreamy", "sad", "hype", "nostalgic", "cinematic", "playful")

class EditSpec(
    val name: String,
    // एउटा कट कति सेकेन्ड सम्म रहन सक्छ (लामो) र कति सेकेन्डभन्दा छोटो हुँदैन
    val maxCut: Float,
    val minCut: Float,
    // हरेक फोटो कति कटमा देखिन्छ (धेरै भए छिटो छिटो बदलिन्छ)
    val cutsPerPic: Float,
    // ढिलो zoom कति ठूलो (0.05 सानो, 0.2 ठूलो)
    val zoom: Float,
    // तालमा हुने झटका र कम्पनको बल (1.0 = सामान्य)
    val kick: Float,
    // हरेक कतिऔं कट सिधा कट हुन्छ (0 = कहिल्यै हुँदैन)
    val hardEvery: Int,
    // फोटो कति नजिकबाट देखाउने (चार तरिका: पूरा, अनुहार, छेउ, धेरै नजिक)
    val levels: FloatArray,
    // माथि र तलको कालो सिनेमा पट्टीको नाप
    val barFrac: Float,
    // यो शैलीले आफैं थप्ने effect
    val effects: List<String>,
    // यो शैलीको रङको मुड (warm, cool, none)
    val grade: String,
    // शान्त, मध्यम र तेज भागमा चल्ने transition
    val calm: List<String>,
    val mid: List<String>,
    val hard: List<String>
)

fun editSpec(name: String): EditSpec {
    return when (name.lowercase()) {
        // माया, सपना, मीठो भावना: हल्का, ढिलो, सकुरा र बोकेह
        "dreamy" -> EditSpec(
            name = "dreamy",
            maxCut = 2.2f,
            minCut = 0.9f,
            cutsPerPic = 1.3f,
            zoom = 0.10f,
            kick = 0.3f,
            hardEvery = 0,
            levels = floatArrayOf(1.0f, 1.15f, 1.1f, 1.3f),
            barFrac = 0.06f,
            effects = listOf("sakura", "bokeh"),
            grade = "warm",
            calm = listOf("fade", "glow", "dip", "circle"),
            mid = listOf("heart", "sparkle", "circle", "glow", "diamond"),
            hard = listOf("sparkle", "glow", "heart", "whip")
        )
        // दुःख, बिछोड, आँसु, पानी: धेरै ढिलो, आँखाको नजिकको क्रप, झरी
        "sad" -> EditSpec(
            name = "sad",
            maxCut = 3.0f,
            minCut = 1.2f,
            cutsPerPic = 1.0f,
            zoom = 0.14f,
            kick = 0.15f,
            hardEvery = 0,
            levels = floatArrayOf(1.0f, 1.25f, 1.15f, 1.6f),
            barFrac = 0.12f,
            effects = listOf("rain", "vignette"),
            grade = "cool",
            calm = listOf("dip", "fade", "slide", "doors"),
            mid = listOf("dip", "fade", "slide", "doors", "clock"),
            hard = listOf("dip", "fade", "flash", "slide")
        )
        // पार्टी, नाच, जोश: छिटो कट, ठूलो झटका, सिधा कट
        "hype" -> EditSpec(
            name = "hype",
            maxCut = 0.9f,
            minCut = 0.4f,
            cutsPerPic = 3.0f,
            zoom = 0.06f,
            kick = 1.4f,
            hardEvery = 2,
            levels = floatArrayOf(1.0f, 1.4f, 1.25f, 1.7f),
            barFrac = 0.03f,
            effects = listOf("grain", "lightleak"),
            grade = "none",
            calm = listOf("zoom", "whip", "wipe"),
            mid = listOf("whip", "glitch", "spin", "flash", "zoom"),
            hard = listOf("whip", "glitch", "flash", "spin", "burn", "train")
        )
        // याद, पुराना दिन, गाउँ, घर: film जस्तो दाना, धुलो, तातो रङ
        "nostalgic" -> EditSpec(
            name = "nostalgic",
            maxCut = 2.0f,
            minCut = 0.9f,
            cutsPerPic = 1.3f,
            zoom = 0.08f,
            kick = 0.3f,
            hardEvery = 4,
            levels = floatArrayOf(1.0f, 1.2f, 1.1f, 1.35f),
            barFrac = 0.10f,
            effects = listOf("grain", "dust", "vignette", "lightleak"),
            grade = "warm",
            calm = listOf("fade", "dip", "slide", "glow"),
            mid = listOf("slide", "fade", "wipe", "blinds", "pushup"),
            hard = listOf("wipe", "slide", "pushup", "blinds")
        )
        // भव्य, कथा, यात्रा, गम्भीर: सिनेमा जस्तो, मध्यम गति
        "cinematic" -> EditSpec(
            name = "cinematic",
            maxCut = 1.8f,
            minCut = 0.7f,
            cutsPerPic = 2.0f,
            zoom = 0.12f,
            kick = 1.0f,
            hardEvery = 4,
            levels = floatArrayOf(1.0f, 1.3f, 1.2f, 1.5f),
            barFrac = 0.12f,
            effects = listOf("vignette", "grain"),
            grade = "none",
            calm = listOf("fade", "dip", "slide", "glow", "circle", "doors"),
            mid = listOf("zoom", "heart", "wipe", "sparkle", "blinds", "diamond", "pushup", "clock"),
            hard = listOf("whip", "flash", "glitch", "spin", "train", "burn")
        )
        // हँसिलो, रमाइलो, साथीहरू, हल्का माया: चञ्चल, रङ्गीन
        "playful" -> EditSpec(
            name = "playful",
            maxCut = 1.2f,
            minCut = 0.5f,
            cutsPerPic = 2.0f,
            zoom = 0.08f,
            kick = 0.8f,
            hardEvery = 3,
            levels = floatArrayOf(1.0f, 1.3f, 1.2f, 1.5f),
            barFrac = 0.04f,
            effects = listOf("bokeh", "dust"),
            grade = "warm",
            calm = listOf("slide", "circle", "heart", "zoom"),
            mid = listOf("heart", "pushup", "circle", "wipe", "blinds", "spin", "diamond"),
            hard = listOf("spin", "whip", "flash", "pushup", "blinds")
        )
        else -> editSpec("cinematic")
    }
}
