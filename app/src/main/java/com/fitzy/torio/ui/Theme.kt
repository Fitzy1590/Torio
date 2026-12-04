package com.fitzy.torio.ui

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.fitzy.torio.R
import androidx.compose.ui.unit.dp

/** The four selectable looks. Stored by name in Settings.uiTheme. Fonts are system families (no bundled fonts yet). */
enum class TorioTheme(val label: String, val blurb: String) {
    Editorial("Editorial Library", "Warm black, serif titles, gold accents"),
    Cinematic("Cinematic Cover", "Blurred cover background, frosted surfaces"),
    Matte("Quiet Matte", "Pure black, flat, one gold accent"),
    Vinyl("Vinyl & Brass", "Brown-black, cream text, brass, soft serif");
    companion object { fun of(name: String) = entries.firstOrNull { it.name == name } ?: Editorial }
}

private fun scheme(bg: Long, surface: Long, high: Long, text: Long, muted: Long, accent: Long) = darkColorScheme(
    primary = Color(accent), onPrimary = Color(0xFF0A0A0B), secondary = Color(accent), onSecondary = Color(0xFF0A0A0B),
    background = Color(bg), onBackground = Color(text), surface = Color(bg), onSurface = Color(text),
    surfaceVariant = Color(surface), onSurfaceVariant = Color(muted), surfaceContainer = Color(surface),
    surfaceContainerHigh = Color(high), surfaceContainerHighest = Color(high), outline = Color(muted), outlineVariant = Color(surface),
    secondaryContainer = Color(high), onSecondaryContainer = Color(accent),
)

private fun TorioTheme.colors() = when (this) {
    TorioTheme.Editorial -> scheme(0xFF0A0A0B, 0xFF17171A, 0xFF202024, 0xFFF2EEE6, 0xFF8E8A82, 0xFFD4AF37)
    TorioTheme.Cinematic -> scheme(0xFF07090D, 0xFF141A22, 0xFF1D2530, 0xFFFFFFFF, 0xFFB6BDC9, 0xFFE8C45A)
    TorioTheme.Matte -> scheme(0xFF000000, 0xFF111111, 0xFF1A1A1A, 0xFFEDEDED, 0xFF777777, 0xFFD4AF37)
    TorioTheme.Vinyl -> scheme(0xFF15110C, 0xFF241C13, 0xFF30261A, 0xFFF1E6D0, 0xFFA39475, 0xFFC79A4A)
}

/** Bundled variable fonts (SIL OFL 1.1, latin subset; licences in assets/licenses). Needs API 26+ (minSdk). */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun variable(res: Int) = FontFamily(listOf(400, 500, 600, 700).map {
    Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})
private val Inter = variable(R.font.inter_var)
private val Fraunces = variable(R.font.fraunces_var)
private val Lora = variable(R.font.lora_var)
private val Outfit = variable(R.font.outfit_var)

private fun TorioTheme.titleFont() = when (this) { TorioTheme.Editorial -> Fraunces; TorioTheme.Vinyl -> Lora; TorioTheme.Cinematic -> Outfit; TorioTheme.Matte -> Inter }

private fun TorioTheme.shapes() = when (this) {
    TorioTheme.Editorial -> Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp))
    TorioTheme.Cinematic -> Shapes(RoundedCornerShape(16.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp), RoundedCornerShape(24.dp), RoundedCornerShape(32.dp))
    TorioTheme.Matte -> Shapes(RoundedCornerShape(4.dp), RoundedCornerShape(4.dp), RoundedCornerShape(8.dp), RoundedCornerShape(8.dp), RoundedCornerShape(12.dp))
    TorioTheme.Vinyl -> Shapes(RoundedCornerShape(12.dp), RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp), RoundedCornerShape(32.dp))
}

val LocalTorioTheme = androidx.compose.runtime.staticCompositionLocalOf { TorioTheme.Editorial }

@Composable
fun TorioMaterialTheme(theme: TorioTheme, content: @Composable () -> Unit) {
    val base = Typography()
    val f = theme.titleFont()
    fun TextStyle.b() = copy(fontFamily = Inter)
    fun TextStyle.t() = copy(fontFamily = f)
    val typo = base.copy(displayLarge = base.displayLarge.t(), displayMedium = base.displayMedium.t(), displaySmall = base.displaySmall.t(),
        headlineLarge = base.headlineLarge.t(), headlineMedium = base.headlineMedium.t(), headlineSmall = base.headlineSmall.t(),
        titleLarge = base.titleLarge.t(), titleMedium = base.titleMedium.t(), titleSmall = base.titleSmall.t(),
        bodyLarge = base.bodyLarge.b(), bodyMedium = base.bodyMedium.b(), bodySmall = base.bodySmall.b(),
        labelLarge = base.labelLarge.b(), labelMedium = base.labelMedium.b(), labelSmall = base.labelSmall.b())
    MaterialTheme(colorScheme = theme.colors(), shapes = theme.shapes(), typography = typo) {
        androidx.compose.runtime.CompositionLocalProvider(LocalTorioTheme provides theme, content = content)
    }
}
