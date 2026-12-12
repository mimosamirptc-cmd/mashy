package com.mashy.walkers.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mashy.walkers.R

/**
 * IBM Plex Sans Arabic + IBM Plex Sans (OFL, licence in
 * assets/licenses/IBM_Plex_OFL.txt). One family per UI language so
 * Arabic glyphs always come from Plex Sans Arabic and Latin from
 * Plex Sans. Weights: Regular / Medium / SemiBold / Bold.
 */
val PlexSansArabic = FontFamily(
    Font(R.font.ibm_plex_sans_arabic_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_arabic_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_arabic_semi_bold, FontWeight.SemiBold),
    Font(R.font.ibm_plex_sans_arabic_bold, FontWeight.Bold)
)

val PlexSans = FontFamily(
    Font(R.font.ibm_plex_sans_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_semi_bold, FontWeight.SemiBold),
    Font(R.font.ibm_plex_sans_bold, FontWeight.Bold)
)

/**
 * Section 4 type scale. Arabic gets longer line heights.
 * displayNumber (44 Bold, tabular numbers) maps to displayLarge;
 * headline 24 SemiBold -> headlineMedium; title 18 SemiBold ->
 * titleLarge; body 16 -> bodyLarge; label 14 Medium -> labelLarge;
 * caption 12 -> bodySmall. Remaining M3 slots are filled from the
 * same scale so no screen falls back to the default font.
 */
fun mashyTypography(arabic: Boolean): Typography {
    val family = if (arabic) PlexSansArabic else PlexSans
    fun style(size: Int, lineEn: Int, lineAr: Int, weight: FontWeight) = TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = (if (arabic) lineAr else lineEn).sp
    )
    val displayNumber = style(44, 52, 56, FontWeight.Bold)
        .copy(fontFeatureSettings = "tnum")
    val headline = style(24, 32, 36, FontWeight.SemiBold)
    val title = style(18, 26, 28, FontWeight.SemiBold)
    val body = style(16, 24, 26, FontWeight.Normal)
    val label = style(14, 20, 22, FontWeight.Medium)
    val caption = style(12, 16, 18, FontWeight.Normal)
    return Typography(
        displayLarge = displayNumber,
        displayMedium = displayNumber,
        displaySmall = headline,
        headlineLarge = headline,
        headlineMedium = headline,
        headlineSmall = title,
        titleLarge = title,
        titleMedium = style(16, 24, 26, FontWeight.SemiBold),
        titleSmall = label.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = body,
        bodyMedium = style(14, 20, 22, FontWeight.Normal),
        bodySmall = caption,
        labelLarge = label,
        labelMedium = caption.copy(fontWeight = FontWeight.Medium),
        labelSmall = caption.copy(fontWeight = FontWeight.Medium)
    )
}

/** The hero-number style (44 Bold, tabular) for MetricHero. */
fun displayNumberStyle(arabic: Boolean): TextStyle = TextStyle(
    fontFamily = if (arabic) PlexSansArabic else PlexSans,
    fontWeight = FontWeight.Bold,
    fontSize = 44.sp,
    lineHeight = (if (arabic) 56 else 52).sp,
    fontFeatureSettings = "tnum"
)
