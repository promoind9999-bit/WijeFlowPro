package com.wijeflow.pro.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.wijeflow.pro.R

/**
 * Single source of truth for all 5 keyboard themes × 4 accents
 * so the live Settings preview and the Canvas keyboard always match.
 */
data class KeyboardPalette(
    val themeId: String,
    val isLight: Boolean,
    val bg: Int,
    val bar: Int,
    val divider: Int,
    val activeTabBg: Int,
    val space: Int,
    val keyPressed: Int,
    val card: Int,
    val text: Int,
    val hint: Int,
    val accent: Int,
    val onAccent: Int,
    val rim: Int
)

object KeyboardTheme {

    fun resolve(context: Context, themeId: String, accentId: String): KeyboardPalette {
        val isLight = themeId == "light"
        val isOled = themeId == "oled"
        val isIndigo = themeId == "indigo"
        val isForest = themeId == "forest"

        val bg = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_bg
                isOled -> R.color.kb_oled_bg
                isIndigo -> R.color.kb_indigo_bg
                isForest -> R.color.kb_forest_bg
                else -> R.color.kb_dark_bg
            }
        )
        val bar = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_bar
                isOled -> R.color.kb_oled_bar
                isIndigo -> R.color.kb_indigo_bar
                isForest -> R.color.kb_forest_bar
                else -> R.color.kb_dark_bar
            }
        )
        val divider = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_divider
                isOled -> R.color.kb_oled_divider
                isIndigo -> R.color.kb_indigo_divider
                isForest -> R.color.kb_forest_divider
                else -> R.color.kb_dark_divider
            }
        )
        val space = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_space
                isOled -> R.color.kb_oled_space
                isIndigo -> R.color.kb_indigo_space
                isForest -> R.color.kb_forest_space
                else -> R.color.kb_dark_space
            }
        )
        val keyPressed = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_key_pressed
                isOled -> R.color.kb_oled_key_pressed
                isIndigo -> R.color.kb_indigo_key_pressed
                isForest -> R.color.kb_forest_key_pressed
                else -> R.color.kb_dark_key_pressed
            }
        )
        val card = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_card
                isOled -> R.color.kb_oled_card
                isIndigo -> R.color.kb_indigo_card
                isForest -> R.color.kb_forest_card
                else -> R.color.kb_dark_card
            }
        )
        val text = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_text
                isOled -> R.color.kb_oled_text
                isIndigo -> R.color.kb_indigo_text
                isForest -> R.color.kb_forest_text
                else -> R.color.kb_dark_text
            }
        )
        val hint = ContextCompat.getColor(
            context,
            when {
                isLight -> R.color.kb_light_hint
                isOled -> R.color.kb_oled_hint
                isIndigo -> R.color.kb_indigo_hint
                isForest -> R.color.kb_forest_hint
                else -> R.color.kb_dark_hint
            }
        )

        val accent = when (accentId) {
            "emerald" -> Color.parseColor(if (isLight) "#059669" else "#34D399")
            "amber" -> Color.parseColor(if (isLight) "#D97706" else "#F5B041")
            "mono" -> Color.parseColor(if (isLight) "#1F2937" else "#E5E7EB")
            else -> ContextCompat.getColor(
                context,
                if (isLight) R.color.kb_light_enter else R.color.kb_dark_enter
            )
        }

        val onAccent = when (accentId) {
            "amber" -> Color.parseColor("#1F1300")
            "mono" -> Color.parseColor(if (isLight) "#FFFFFF" else "#111318")
            else -> ContextCompat.getColor(
                context,
                if (isLight) R.color.kb_light_enter_icon else R.color.kb_dark_enter_icon
            )
        }

        val activeTabBg = when {
            isLight -> R.color.kb_light_bg.let { ContextCompat.getColor(context, it) }
            else -> bg
        }

        val rim = if (isLight) Color.argb(26, 26, 30, 38) else Color.argb(22, 255, 255, 255)

        return KeyboardPalette(
            themeId = themeId,
            isLight = isLight,
            bg = bg,
            bar = bar,
            divider = divider,
            activeTabBg = activeTabBg,
            space = space,
            keyPressed = keyPressed,
            card = card,
            text = text,
            hint = hint,
            accent = accent,
            onAccent = onAccent,
            rim = rim
        )
    }

    fun loadSinhalaTypeface(context: Context): Typeface? = try {
        ResourcesCompat.getFont(context, R.font.noto_sans_sinhala_regular)
    } catch (_: Exception) {
        null
    }

    // All 20 standalone Sinhala vowel/diacritic vector drawables (never use \u25CC).
    val sinhalaVectorMap: Map<String, Int> = mapOf(
        "ු" to R.drawable.sym_si_u,
        "ූ" to R.drawable.sym_si_uu,
        "ැ" to R.drawable.sym_si_ae,
        "ෑ" to R.drawable.sym_si_aee,
        "්" to R.drawable.sym_si_al,
        "ි" to R.drawable.sym_si_i,
        "ී" to R.drawable.sym_si_ii,
        "ා" to R.drawable.sym_si_aa,
        "ෙ" to R.drawable.sym_si_e,
        "ේ" to R.drawable.sym_si_ee,
        "ෛ" to R.drawable.sym_si_ai,
        "ො" to R.drawable.sym_si_o,
        "ෝ" to R.drawable.sym_si_oo,
        "ෞ" to R.drawable.sym_si_au,
        "ෘ" to R.drawable.sym_si_ru,
        "ෲ" to R.drawable.sym_si_ruu,
        "ෟ" to R.drawable.sym_si_gayanukitta,
        "ෳ" to R.drawable.sym_si_diga_gayanukitta,
        "ං" to R.drawable.sym_si_anusvara,
        "ඃ" to R.drawable.sym_si_visarga,
        "්‍ර" to R.drawable.sym_si_rakar,
        "්‍ය" to R.drawable.sym_si_yans,
        "\u0DBB\u0DCA\u200D" to R.drawable.sym_si_repaya
    )
}
