@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.neonsong.app.features.lyrics

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.neonsong.app.ui.theme.LocalLiquidGlass
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.neonsong.app.R
import com.neonsong.app.data.local.LyricsTextStyle
import com.neonsong.app.data.local.LyricsUiVersion

/**
 * Resolved typography parameters shared across Modern and Classic (OG) lyrics views
 * as well as Settings previews. All [FontFamily] instances are cached once at file scope.
 */
data class LyricsTypographyProfile(
    val fontFamily: FontFamily,
    val primaryWeight: FontWeight,
    val accompanimentWeight: FontWeight,
    val fontStyle: FontStyle,
    val accompanimentFontStyle: FontStyle,
    val letterSpacingSp: Float,
    val plainWeight: FontWeight,
    val assistFontFamily: FontFamily,
)

private fun lyricsFlexFamily(
    width: Float = 100f,
    round: Float = 16f,
    opticalSize: Float = 28f,
    grade: Float = 0f,
    slant: Float = 0f,
): FontFamily = FontFamily(
    listOf(
        FontWeight.Normal to 420,
        FontWeight.Medium to 520,
        FontWeight.SemiBold to 620,
        FontWeight.Bold to 720,
        FontWeight.ExtraBold to 800,
        FontWeight.Black to 880,
    ).map { (fw, wght) ->
        Font(
            resId = R.font.google_sans_flex,
            weight = fw,
            variationSettings = FontVariation.Settings(
                FontVariation.weight(wght),
                FontVariation.width(width),
                FontVariation.Setting("ROND", round),
                FontVariation.Setting("opsz", opticalSize),
                FontVariation.Setting("GRAD", grade),
                FontVariation.Setting("slnt", slant),
            ),
        )
    },
)

private val AppleDisplayLyricsFont = lyricsFlexFamily(
    width = 102f,
    round = 22f,
    opticalSize = 28f,
    grade = 6f,
)

private val AuroraRoundedLyricsFont = lyricsFlexFamily(
    width = 112f,
    round = 96f,
    opticalSize = 28f,
    grade = 0f,
)

private val ClassicSharpLyricsFont = lyricsFlexFamily(
    width = 92f,
    round = 4f,
    opticalSize = 28f,
    grade = 16f,
)

private val ExpressiveSlantLyricsFont = lyricsFlexFamily(
    width = 103f,
    round = 28f,
    opticalSize = 28f,
    grade = 4f,
    slant = -9f,
)

private val AppleSansProfile = LyricsTypographyProfile(
    fontFamily = AppleDisplayLyricsFont,
    primaryWeight = FontWeight.ExtraBold,
    accompanimentWeight = FontWeight.Bold,
    fontStyle = FontStyle.Normal,
    accompanimentFontStyle = FontStyle.Normal,
    letterSpacingSp = -0.35f,
    plainWeight = FontWeight.SemiBold,
    assistFontFamily = AppleDisplayLyricsFont,
)

private val FocusReadingProfile = AppleSansProfile.copy(
    fontFamily = FontFamily.SansSerif,
    primaryWeight = FontWeight.SemiBold,
    accompanimentWeight = FontWeight.Medium,
    plainWeight = FontWeight.Normal,
    letterSpacingSp = 0f,
    assistFontFamily = FontFamily.SansSerif,
)

private val AuroraRoundedProfile = LyricsTypographyProfile(
    fontFamily = AuroraRoundedLyricsFont,
    primaryWeight = FontWeight.Bold,
    accompanimentWeight = FontWeight.SemiBold,
    fontStyle = FontStyle.Normal,
    accompanimentFontStyle = FontStyle.Normal,
    letterSpacingSp = 0.25f,
    plainWeight = FontWeight.Medium,
    assistFontFamily = AuroraRoundedLyricsFont,
)

private val EditorialSerifProfile = LyricsTypographyProfile(
    fontFamily = FontFamily.Serif,
    primaryWeight = FontWeight.Bold,
    accompanimentWeight = FontWeight.Medium,
    fontStyle = FontStyle.Normal,
    accompanimentFontStyle = FontStyle.Italic,
    letterSpacingSp = -0.30f,
    plainWeight = FontWeight.Medium,
    assistFontFamily = FontFamily.Serif,
)

private val ClassicSharpProfile = LyricsTypographyProfile(
    fontFamily = ClassicSharpLyricsFont,
    primaryWeight = FontWeight.Black,
    accompanimentWeight = FontWeight.SemiBold,
    fontStyle = FontStyle.Normal,
    accompanimentFontStyle = FontStyle.Normal,
    letterSpacingSp = -0.25f,
    plainWeight = FontWeight.Medium,
    assistFontFamily = ClassicSharpLyricsFont,
)

private val MonoStudioProfile = LyricsTypographyProfile(
    fontFamily = FontFamily.Monospace,
    primaryWeight = FontWeight.Bold,
    accompanimentWeight = FontWeight.Medium,
    fontStyle = FontStyle.Normal,
    accompanimentFontStyle = FontStyle.Italic,
    letterSpacingSp = -0.50f,
    plainWeight = FontWeight.Medium,
    assistFontFamily = FontFamily.Monospace,
)

private val SlantedScriptProfile = LyricsTypographyProfile(
    fontFamily = ExpressiveSlantLyricsFont,
    primaryWeight = FontWeight.Bold,
    accompanimentWeight = FontWeight.Medium,
    fontStyle = FontStyle.Normal,
    accompanimentFontStyle = FontStyle.Normal,
    letterSpacingSp = -0.15f,
    plainWeight = FontWeight.Medium,
    assistFontFamily = AppleDisplayLyricsFont,
)

fun resolveLyricsTypography(
    design: LyricsUiVersion,
    textStyle: LyricsTextStyle,
): LyricsTypographyProfile = when (textStyle) {
    LyricsTextStyle.MATCH_DESIGN -> when (design) {
        LyricsUiVersion.MODERN -> AppleSansProfile
        LyricsUiVersion.FOCUS_GLASS -> FocusReadingProfile
        LyricsUiVersion.AURORA_PILL -> AuroraRoundedProfile
        LyricsUiVersion.EDITORIAL_STAGE -> EditorialSerifProfile
        LyricsUiVersion.CLASSIC -> ClassicSharpProfile
    }
    LyricsTextStyle.APPLE_SANS -> AppleSansProfile
    LyricsTextStyle.AURORA_ROUNDED -> AuroraRoundedProfile
    LyricsTextStyle.EDITORIAL_SERIF -> EditorialSerifProfile
    LyricsTextStyle.MONO_STUDIO -> MonoStudioProfile
    LyricsTextStyle.SLANTED_SCRIPT -> SlantedScriptProfile
}

fun LyricsTypographyProfile.previewSpecimenStyle(sizeSp: Float = 15f): TextStyle = TextStyle(
    fontFamily = fontFamily,
    fontWeight = primaryWeight,
    fontStyle = fontStyle,
    fontSize = sizeSp.sp,
    letterSpacing = (letterSpacingSp * 0.6f).sp,
)

/** Paint directly into the glyphs, including the overlay clipped by the karaoke renderer. */
@Composable
internal fun LyricInkText(
    text: String,
    style: TextStyle,
    textAlign: TextAlign,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    BasicText(
        text = text,
        style = style.merge(TextStyle(textAlign = textAlign)),
        modifier = modifier,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = onTextLayout,
    )
}

@Composable
internal fun rememberLiquidGlassActiveInkBrush(
    accentColor: Color,
    lineHeight: TextUnit,
    tintMix: Float = 0.14f,
): Brush = rememberLyricInk(accentColor, lineHeight, tintMix, active = true)

@Composable
internal fun rememberLiquidGlassRestingInkBrush(accentColor: Color, lineHeight: TextUnit): Brush =
    rememberLyricInk(accentColor, lineHeight, tintMix = 0.10f, active = false)

@Composable
private fun rememberLyricInk(accent: Color, lineHeight: TextUnit, tintMix: Float, active: Boolean): Brush {
    val glass = LocalLiquidGlass.current
    val period = with(LocalDensity.current) { lineHeight.toPx().coerceAtLeast(1f) }
    return remember(glass, accent, period, tintMix, active) {
        if (!glass) {
            SolidColor(Color.White.copy(alpha = if (active) 1f else 0.82f))
        } else {
            // Repeat at the baseline interval so wrapped verses keep the same reflection on every line.
            val pearl = lerp(Color(0xFFE6EFF8), accent, tintMix)
            val lowerTint = lerp(Color(0xFF9DAFC2), accent, tintMix + 0.12f)
            val rim = Color.White.copy(alpha = if (active) 1f else 0.88f)
            val body = pearl.copy(alpha = if (active) 0.98f else 0.78f)
            val trough = lowerTint.copy(alpha = if (active) 0.96f else 0.73f)
            Brush.verticalGradient(
                0.00f to body, 0.25f to rim, 0.40f to body, 0.47f to rim,
                0.53f to trough, 0.70f to pearl.copy(alpha = if (active) 0.93f else 0.76f),
                0.83f to rim, 1.00f to body,
                endY = period,
                tileMode = TileMode.Repeated,
            )
        }
    }
}
