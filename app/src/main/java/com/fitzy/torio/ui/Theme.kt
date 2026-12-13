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

/** The selectable looks. Stored by name in Settings.uiTheme; unknown or retired names (e.g. "Cinematic") fall back as in `of`. Fonts are bundled (res/font). */
enum class TorioTheme(val label: String, val blurb: String) {
    Vinyl("Vinyl & Brass", "Brown-black, cream text, brass accent, soft serif, round cover"),
    Glass("Frosted Glass", "Blurred cover fills the screen, frosted panels, champagne accent"),
    Slate("Tactical Slate", "Deep slate, muted teal, mono metrics, no neon"),
    Editorial("Editorial Library", "Warm black, serif titles, gold accents"),
    Matte("Quiet Matte", "Pure black, flat, one gold accent");
    companion object {
        fun of(name: String) = if (name == "Cinematic") Glass else entries.firstOrNull { it.name == name } ?: Vinyl
    }
}

private fun scheme(bg: Long, surface: Long, high: Long, text: Long, muted: Long, accent: Long, onAccent: Long = 0xFF0A0A0B) = darkColorScheme(
    primary = Color(accent), onPrimary = Color(onAccent), secondary = Color(accent), onSecondary = Color(onAccent),
    background = Color(bg), onBackground = Color(text), surface = Color(bg), onSurface = Color(text),
    surfaceVariant = Color(surface), onSurfaceVariant = Color(muted), surfaceContainer = Color(surface),
    surfaceContainerHigh = Color(high), surfaceContainerHighest = Color(high), outline = Color(muted), outlineVariant = Color(surface),
    secondaryContainer = Color(high), onSecondaryContainer = Color(accent),
)

private fun TorioTheme.colors() = when (this) {
    TorioTheme.Editorial -> scheme(0xFF0A0A0B, 0xFF17171A, 0xFF202024, 0xFFF2EEE6, 0xFF8E8A82, 0xFFD4AF37)
    // Frosted Glass: translucent panels over the blurred cover (see TorioRoot); bg is the fallback when there is no cover.
    TorioTheme.Glass -> scheme(0xFF0A0F18, 0x14FFFFFF, 0x24FFFFFF, 0xFFFFFFFF, 0xFFB9C2D0, 0xFFEAD9A4, 0xFF1A1608)
    TorioTheme.Slate -> scheme(0xFF0F172A, 0xFF162036, 0xFF1F2B47, 0xFFE6EBF5, 0xFF93A0BA, 0xFF3DBFB1, 0xFF04211E)
    TorioTheme.Matte -> scheme(0xFF000000, 0xFF111111, 0xFF1A1A1A, 0xFFEDEDED, 0xFF777777, 0xFFD4AF37)
    TorioTheme.Vinyl -> scheme(0xFF14100B, 0xFF211A12, 0xFF2E2418, 0xFFF3E8D2, 0xFFA8997B, 0xFFD1A24F, 0xFF1B130A)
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
private val JetBrainsMono = FontFamily(Font(R.font.jetbrains_mono_regular, FontWeight.Normal), Font(R.font.jetbrains_mono_medium, FontWeight.Medium))

private fun TorioTheme.titleFont() = when (this) { TorioTheme.Editorial -> Fraunces; TorioTheme.Vinyl -> Fraunces; TorioTheme.Glass -> Outfit; TorioTheme.Slate -> Outfit; TorioTheme.Matte -> Inter }

private fun TorioTheme.shapes() = when (this) {
    TorioTheme.Editorial -> Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp))
    TorioTheme.Glass -> Shapes(RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp), RoundedCornerShape(28.dp), RoundedCornerShape(32.dp))
    TorioTheme.Slate -> Shapes(RoundedCornerShape(6.dp), RoundedCornerShape(10.dp), RoundedCornerShape(12.dp), RoundedCornerShape(16.dp), RoundedCornerShape(24.dp))
    TorioTheme.Matte -> Shapes(RoundedCornerShape(4.dp), RoundedCornerShape(4.dp), RoundedCornerShape(8.dp), RoundedCornerShape(8.dp), RoundedCornerShape(12.dp))
    TorioTheme.Vinyl -> Shapes(RoundedCornerShape(8.dp), RoundedCornerShape(12.dp), RoundedCornerShape(20.dp), RoundedCornerShape(28.dp), RoundedCornerShape(32.dp))
}

val LocalTorioTheme = androidx.compose.runtime.staticCompositionLocalOf { TorioTheme.Vinyl }
/** Font for numbers and file metrics (times, codec, size): mono in Tactical Slate, body font elsewhere. */
val LocalMetricFont = androidx.compose.runtime.staticCompositionLocalOf<FontFamily> { Inter }

/** Theme colours for previews such as the Settings theme picker. */
internal fun TorioTheme.previewColors() = colors()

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
        androidx.compose.runtime.CompositionLocalProvider(LocalTorioTheme provides theme, LocalMetricFont provides (if (theme == TorioTheme.Slate) JetBrainsMono else Inter), content = content)
    }
}
