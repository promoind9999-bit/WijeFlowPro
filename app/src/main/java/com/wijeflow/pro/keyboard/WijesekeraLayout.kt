package com.wijeflow.pro.keyboard

object WijesekeraLayout {

    // Exact 10-10-8 Sinhala Wijesekera Normal layer
    val sinhalaNormal: List<List<String>> = listOf(
        listOf("ු", "අ", "ැ", "ර", "එ", "හ", "ම", "ස", "ද", "ච"),
        listOf("්", "ි", "ා", "ෙ", "ට", "ය", "ව", "න", "ක", "ත"),
        listOf("ං", "ජ", "ඩ", "ඉ", "බ", "ප", "ල", "ග")
    )

    // Exact 10-10-8 Sinhala Wijesekera Shift layer
    val sinhalaShift: List<List<String>> = listOf(
        listOf("ූ", "උ", "ෑ", "ඍ", "ඔ", "ශ", "ඹ", "ෂ", "ධ", "ඡ"),
        listOf("්‍ර", "ී", "ෘ", "ෆ", "ඨ", "ඤ", "්‍ය", "ණ", "ඛ", "ථ"),
        listOf("ඃ", "ඣ", "ඪ", "ඊ", "භ", "ඵ", "ළ", "ඝ")
    )

    // Visible top-right hints for Normal layer (sanyaka, vowel marks, rakaransaya)
    // Note: no extra ්‍ය hint above ය (්‍ය is directly on Shift row 2 and ් long-press).
    val longPressHints: Map<String, String> = mapOf(
        "හ" to "ඟ",
        "ද" to "ඳ",
        "ක" to "ඥ",
        "ජ" to "ඦ",
        "ඩ" to "ඬ",
        "ග" to "ඟ",
        "ං" to "ඃ",
        "්" to "්‍ර",
        "ා" to "ෟ",
        "ෙ" to "ේ"
    )

    // Visible top-right hints for Shift layer (matches Shift reference screenshot)
    val shiftLongPressHints: Map<String, String> = mapOf(
        "ඍ" to "ඎ",
        "්‍ර" to "\u0DBB\u0DCA\u200D",
        "ෘ" to "ෲ",
        "ළ" to "ළු"
    )

    val longPressAlternatives: Map<String, List<String>> = mapOf(
        "හ" to listOf("ඟ", "ශ", "ෂ"),
        "ද" to listOf("ඳ", "ධ"),
        "ක" to listOf("ඥ", "ඛ", "ක්‍ර", "ක්‍ය"),
        "ජ" to listOf("ඦ", "ඣ"),
        "ඩ" to listOf("ඬ", "ඪ"),
        "ග" to listOf("ඟ", "ඝ", "ග්‍ර"),
        "ං" to listOf("ඃ"),
        "්" to listOf("්‍ර", "්‍ය", "\u200D"),
        "ා" to listOf("ෟ", "ෳ", "ැ", "ෑ", "ෘ"),
        "ෟ" to listOf("ෳ"),
        "ෙ" to listOf("ේ", "ෛ", "ො", "ෝ", "ෞ"),
        "ෘ" to listOf("ෲ"),
        "ළ" to listOf("ළු", "ළූ"),
        "ර" to listOf("\u0DBB\u0DCA\u200D", "්‍ර", "රු", "රූ"),
        "්‍ර" to listOf("\u0DBB\u0DCA\u200D", "්‍ය"),
        "ඍ" to listOf("ඎ")
    )

    // English QWERTY layer
    val englishLower: List<List<String>> = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("z", "x", "c", "v", "b", "n", "m")
    )

    val englishUpper: List<List<String>> = englishLower.map { row ->
        row.map { it.uppercase() }
    }

    // Symbols Page 1
    val symbolsPage1: List<List<String>> = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("@", "#", "$", "%", "&", "*", "-", "=", "(", ")"),
        listOf("!", "\"", "'", ":", ";", "/", "?")
    )

    // Symbols Page 2
    val symbolsPage2: List<List<String>> = listOf(
        listOf("~", "±", "×", "÷", "•", "°", "`", "´", "{", "}"),
        listOf("©", "£", "€", "^", "®", "¥", "_", "+", "[", "]"),
        listOf("¡", "<", ">", "¢", "|", "\\", "¿")
    )

    // Business & Everyday Quick Emojis (deduplicated)
    val quickEmojis: List<String> = listOf(
        "👍", "🙏", "😊", "❤️", "🔥", "🎉", "✅", "📦",
        "💰", "📍", "📞", "⏰", "✨", "🤝", "👌", "💬",
        "😁", "🥰", "🤩", "💯", "🚀", "🛒", "💳", "🚚",
        "📌", "⚠️", "⭐", "😎", "🫶", "🙏🏽", "👋", "💡"
    )
}
