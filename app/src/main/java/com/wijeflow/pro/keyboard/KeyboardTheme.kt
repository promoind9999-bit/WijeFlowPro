package com.wijeflow.pro.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.wijeflow.pro.R

/**
 * Single source of truth for all 8 keyboard themes × 4 accents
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

data class ThemeOption(
    val id: String,
    val label: String,
    val swatchRes: Int
)

object KeyboardTheme {

    val allThemes: List<ThemeOption> = listOf(
        ThemeOption("graphite", "Slate", R.color.kb_dark_bg),
        ThemeOption("oled", "OLED", R.color.kb_oled_bg),
        ThemeOption("indigo", "Indigo", R.color.kb_indigo_bg),
        ThemeOption("forest", "Forest", R.color.kb_forest_bg),
        ThemeOption("ocean", "Ocean", R.color.kb_ocean_bg),
        ThemeOption("espresso", "Espresso", R.color.kb_espresso_bg),
        ThemeOption("plum", "Plum", R.color.kb_plum_bg),
        ThemeOption("light", "Light", R.color.kb_light_bg)
    )

    fun resolve(context: Context, themeId: String, accentId: String): KeyboardPalette {
        val isLight = themeId == "light"

        val bgRes: Int
        val barRes: Int
        val dividerRes: Int
        val spaceRes: Int
        val pressedRes: Int
        val cardRes: Int
        val textRes: Int
        val hintRes: Int

        when (themeId) {
            "oled" -> {
                bgRes = R.color.kb_oled_bg
                barRes = R.color.kb_oled_bar
                dividerRes = R.color.kb_oled_divider
                spaceRes = R.color.kb_oled_space
                pressedRes = R.color.kb_oled_key_pressed
                cardRes = R.color.kb_oled_card
                textRes = R.color.kb_oled_text
                hintRes = R.color.kb_oled_hint
            }
            "indigo" -> {
                bgRes = R.color.kb_indigo_bg
                barRes = R.color.kb_indigo_bar
                dividerRes = R.color.kb_indigo_divider
                spaceRes = R.color.kb_indigo_space
                pressedRes = R.color.kb_indigo_key_pressed
                cardRes = R.color.kb_indigo_card
                textRes = R.color.kb_indigo_text
                hintRes = R.color.kb_indigo_hint
            }
            "forest" -> {
                bgRes = R.color.kb_forest_bg
                barRes = R.color.kb_forest_bar
                dividerRes = R.color.kb_forest_divider
                spaceRes = R.color.kb_forest_space
                pressedRes = R.color.kb_forest_key_pressed
                cardRes = R.color.kb_forest_card
                textRes = R.color.kb_forest_text
                hintRes = R.color.kb_forest_hint
            }
            "ocean" -> {
                bgRes = R.color.kb_ocean_bg
                barRes = R.color.kb_ocean_bar
                dividerRes = R.color.kb_ocean_divider
                spaceRes = R.color.kb_ocean_space
                pressedRes = R.color.kb_ocean_key_pressed
                cardRes = R.color.kb_ocean_card
                textRes = R.color.kb_ocean_text
                hintRes = R.color.kb_ocean_hint
            }
            "espresso" -> {
                bgRes = R.color.kb_espresso_bg
                barRes = R.color.kb_espresso_bar
                dividerRes = R.color.kb_espresso_divider
                spaceRes = R.color.kb_espresso_space
                pressedRes = R.color.kb_espresso_key_pressed
                cardRes = R.color.kb_espresso_card
                textRes = R.color.kb_espresso_text
                hintRes = R.color.kb_espresso_hint
            }
            "plum" -> {
                bgRes = R.color.kb_plum_bg
                barRes = R.color.kb_plum_bar
                dividerRes = R.color.kb_plum_divider
                spaceRes = R.color.kb_plum_space
                pressedRes = R.color.kb_plum_key_pressed
                cardRes = R.color.kb_plum_card
                textRes = R.color.kb_plum_text
                hintRes = R.color.kb_plum_hint
            }
            "light" -> {
                bgRes = R.color.kb_light_bg
                barRes = R.color.kb_light_bar
                dividerRes = R.color.kb_light_divider
                spaceRes = R.color.kb_light_space
                pressedRes = R.color.kb_light_key_pressed
                cardRes = R.color.kb_light_card
                textRes = R.color.kb_light_text
                hintRes = R.color.kb_light_hint
            }
            else -> {
                bgRes = R.color.kb_dark_bg
                barRes = R.color.kb_dark_bar
                dividerRes = R.color.kb_dark_divider
                spaceRes = R.color.kb_dark_space
                pressedRes = R.color.kb_dark_key_pressed
                cardRes = R.color.kb_dark_card
                textRes = R.color.kb_dark_text
                hintRes = R.color.kb_dark_hint
            }
        }

        val bg = ContextCompat.getColor(context, bgRes)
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
        val rim = if (isLight) Color.argb(26, 26, 30, 38) else Color.argb(22, 255, 255, 255)

        return KeyboardPalette(
            themeId = themeId,
            isLight = isLight,
            bg = bg,
            bar = ContextCompat.getColor(context, barRes),
            divider = ContextCompat.getColor(context, dividerRes),
            activeTabBg = bg,
            space = ContextCompat.getColor(context, spaceRes),
            keyPressed = ContextCompat.getColor(context, pressedRes),
            card = ContextCompat.getColor(context, cardRes),
            text = ContextCompat.getColor(context, textRes),
            hint = ContextCompat.getColor(context, hintRes),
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

    // All 23 standalone Sinhala vowel/diacritic vector drawables (never use \u25CC).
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
