package com.pocket.assistant

/** English plus all 22 languages of India's Eighth Schedule. Voice support depends on your phone's speech and voice packs. */
object Languages {
    class Lang(val code: String, val name: String, val native: String)

    val INDIAN = listOf(
        Lang("as", "Assamese", "অসমীয়া"), Lang("bn", "Bengali", "বাংলা"), Lang("brx", "Bodo", "बड़ो"),
        Lang("doi", "Dogri", "डोगरी"), Lang("gu", "Gujarati", "ગુજરાતી"), Lang("hi", "Hindi", "हिन्दी"),
        Lang("kn", "Kannada", "ಕನ್ನಡ"), Lang("ks", "Kashmiri", "کٲشُر"), Lang("kok", "Konkani", "कोंकणी"),
        Lang("mai", "Maithili", "मैथिली"), Lang("ml", "Malayalam", "മലയാളം"), Lang("mni", "Manipuri", "ꯃꯤꯇꯩꯂꯣꯟ"),
        Lang("mr", "Marathi", "मराठी"), Lang("ne", "Nepali", "नेपाली"), Lang("or", "Odia", "ଓଡ଼ିଆ"),
        Lang("pa", "Punjabi", "ਪੰਜਾਬੀ"), Lang("sa", "Sanskrit", "संस्कृतम्"), Lang("sat", "Santali", "ᱥᱟᱱᱛᱟᱲᱤ"),
        Lang("sd", "Sindhi", "سنڌي"), Lang("ta", "Tamil", "தமிழ்"), Lang("te", "Telugu", "తెలుగు"),
        Lang("ur", "Urdu", "اردو")
    )

    /** Choices for the app language. */
    val APP = listOf(Lang("auto", "Auto (match how I write)", "Auto"), Lang("en", "English", "English"), Lang("hinglish", "Hinglish", "Hinglish")) + INDIAN

    fun name(code: String): String = APP.find { it.code == code }?.name ?: when (code) { "auto" -> "Auto"; else -> code }

    /** BCP-47 tag for speech recognition. */
    fun speechTag(code: String): String = when (code) {
        "auto", "en", "" -> "en-IN"
        "hinglish" -> "hi-IN"
        "ne" -> "ne-NP"
        else -> "$code-IN"
    }

    /** Translator list: English, the 22 Indian languages, then major world languages. */
    val TRANSLATOR: List<Pair<String, String>> = listOf("en-IN" to "English") +
        INDIAN.map { speechTag(it.code) to "${it.name} · ${it.native}" } +
        listOf("es-ES" to "Spanish", "fr-FR" to "French", "de-DE" to "German", "ar-SA" to "Arabic", "zh-CN" to "Chinese",
            "ja-JP" to "Japanese", "ru-RU" to "Russian", "pt-BR" to "Portuguese", "ko-KR" to "Korean", "it-IT" to "Italian")
}
