package com.wijeflow.pro.keyboard

object WijesekeraLayout {

    // Exact 10-10-8 Sinhala Wijesekera Normal layer matching user's screenshots
    val sinhalaNormal: List<List<String>> = listOf(
        listOf("ු", "අ", "ැ", "ර", "එ", "හ", "ම", "ස", "ද", "ච"),
        listOf("්", "ි", "ා", "ෙ", "ට", "ය", "ව", "න", "ක", "ත"),
        listOf("ං", "ජ", "ඩ", "ඉ", "බ", "ප", "ල", "ග")
    )

    // Sinhala Wijesekera Shift layer (edit any key here if your preferred mobile variant differs)
    val sinhalaShift: List<List<String>> = listOf(
        listOf("ූ", "උ", "ෑ", "ඍ", "ඔ", "ශ", "ඹ", "ෂ", "ධ", "ඡ"),
        listOf("්‍ර", "ී", "ෘ", "ෆ", "ඨ", "ඤ", "්‍ය", "ණ", "ඛ", "ථ"),
        listOf("ඃ", "ඣ", "ඪ", "ඊ", "භ", "ඵ", "ළ", "ඝ")
    )

    // Long-press popup hints (sanyaka, conjuncts, special Sinhala signs)
    val longPressHints: Map<String, String> = mapOf(
        "හ" to "ඟ",
        "ද" to "ඳ",
        "ක" to "ඥ",
        "ජ" to "ඦ",
        "ඩ" to "ඬ",
        "ග" to "ඟ",
        "ං" to "ඃ",
        "්" to "්‍ර",
        "ය" to "්‍ය"
    )

    val longPressAlternatives: Map<String, List<String>> = mapOf(
        "හ" to listOf("ඟ", "ශ", "ෂ"),
        "ද" to listOf("ඳ", "ධ"),
        "ක" to listOf("ඥ", "ඛ", "ක්‍ර", "ක්‍ය"),
        "ජ" to listOf("ඦ", "ඣ"),
        "ඩ" to listOf("ඬ", "ඪ"),
        "ග" to listOf("ඟ", "ඝ", "ග්‍ර"),
        "ං" to listOf("ඃ", "ඃ"),
        "්" to listOf("්‍ර", "්‍ය", "‍"),
        "ය" to listOf("්‍ය", "යු"),
        "ා" to listOf("ැ", "ෑ", "ෟ", "ෘ"),
        "ෙ" to listOf("ේ", "ෛ", "ො", "ෝ", "ෞ")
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

    // Symbols Page 1 (exact match to screenshot #3)
    val symbolsPage1: List<List<String>> = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
        listOf("@", "#", "$", "%", "&", "*", "-", "=", "(", ")"),
        listOf("!", "\"", "'", ":", ";", "/", "?")
    )

    // Symbols Page 2 (exact match to screenshot #4)
    val symbolsPage2: List<List<String>> = listOf(
        listOf("~", "±", "×", "÷", "•", "°", "`", "´", "{", "}"),
        listOf("©", "£", "€", "^", "®", "¥", "_", "+", "[", "]"),
        listOf("¡", "<", ">", "¢", "|", "\\", "¿")
    )

    // Business & Everyday Quick Emojis
    val quickEmojis: List<String> = listOf(
        "👍", "🙏", "😊", "❤️", "🔥", "🎉", "✅", "📦",
        "💰", "📍", "📞", "⏰", "✨", "🤝", "👌", "💬",
        "😁", "🥰", "🤩", "🙏", "💯", "🚀", "🛒", "💳",
        "🚚", "📌", "⚠️", "⭐", "😎", "🫶", "🙏🏽", "👋"
    )
}
