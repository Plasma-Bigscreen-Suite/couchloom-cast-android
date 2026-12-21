package io.github.plasmabigscreensuite.couchloomcast.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Palette from the brief ("Dimensions and interaction"). */
object Cc {
    val Canvas = Color(0xFF0C1118)
    val Raised = Color(0xFF1C2630)
    val RaisedHigh = Color(0xFF243039)
    val Text = Color(0xFFF5F8FA)
    val Secondary = Color(0xFFB4C1CD)
    val Mint = Color(0xFF8AF0D3)
    val OnMint = Color(0xFF092920)
    val Lavender = Color(0xFFBAB5FF)
    val Warning = Color(0xFFFFCD99)
    val Hairline = Color(0x1FFFFFFF)
    val MintTint = Color(0xFF15302D)
    val MintEdge = Color(0x4D8AF0D3)
    val Scrim = Color(0xB30C1118)
    /** Navigation bar ground, one step above the canvas. */
    val Bar = Color(0xFF111A24)
    /** Selected navigation pill. */
    val NavActive = Color(0xFF1F3339)
    /** Hero icon disc and its halo. */
    val HeroDisc = Color(0xFF1C2F33)
    val HeroHalo = Color(0xFF121C23)

    val SideMargin = 20.dp
    val ButtonHeight = 52.dp
    val ButtonRadius = 14.dp
    val PanelRadius = 18.dp
    val Target = 48.dp
}

private val scheme: ColorScheme = darkColorScheme(
    primary = Cc.Mint,
    onPrimary = Cc.OnMint,
    primaryContainer = Cc.MintTint,
    onPrimaryContainer = Cc.Mint,
    secondary = Cc.Lavender,
    onSecondary = Cc.Canvas,
    tertiary = Cc.Warning,
    background = Cc.Canvas,
    onBackground = Cc.Text,
    surface = Cc.Canvas,
    onSurface = Cc.Text,
    surfaceVariant = Cc.Raised,
    onSurfaceVariant = Cc.Secondary,
    surfaceContainerLowest = Cc.Canvas,
    surfaceContainerLow = Cc.Raised,
    surfaceContainer = Cc.Raised,
    surfaceContainerHigh = Cc.RaisedHigh,
    surfaceContainerHighest = Cc.RaisedHigh,
    outline = Color(0xFF3A4753),
    outlineVariant = Cc.Hairline,
    error = Cc.Warning,
    onError = Cc.Canvas,
)

private val base = Typography()
val CcTypography = Typography(
    displaySmall = base.displaySmall.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineMedium = base.headlineMedium.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    // Measured against design/Phone at 390 × 844: the platform sans runs a little wider and lighter than
    // the reference face, so titles and body sit one step below the brief's upper bounds, carry no
    // Material letter spacing, and titles use the bold cut.
    headlineSmall = base.headlineSmall.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleLarge = base.titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = base.titleMedium.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.1).sp),
    titleSmall = base.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
    bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp, letterSpacing = 0.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
    bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
    labelLarge = base.labelLarge.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
    labelMedium = base.labelMedium.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp),
    labelSmall = base.labelSmall.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
)

val SectionLabel = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)

/** Reduced motion: system animator scale 0 or the accessibility setting. */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun CouchloomTheme(content: @Composable () -> Unit) {
    // The app is dark by design (TV companion); system dark mode is not required.
    @Suppress("UNUSED_VARIABLE") val dark = isSystemInDarkTheme()
    MaterialTheme(colorScheme = scheme, typography = CcTypography) {
        // Screens draw their own backgrounds rather than a Surface, so text needs the light content colour here.
        CompositionLocalProvider(LocalContentColor provides Cc.Text, content = content)
    }
}

/** The proposed Couchloom Cast loop mark (design/Artwork/couchloom-cast-mark.svg). */
val CouchloomMark: ImageVector by lazy {
    ImageVector.Builder(name = "CouchloomMark", defaultWidth = 48.dp, defaultHeight = 42.dp, viewportWidth = 48f, viewportHeight = 42f).apply {
        addPath(
            pathData = addPathNodes("M40 13Q37 7 31 7C20 7 19 25 10 25C5 25 3 22 3 18C3 12 8 7 15 7"),
            stroke = SolidColor(Cc.Mint), strokeLineWidth = 5.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        addPath(
            pathData = addPathNodes("M8 29Q11 35 17 35C28 35 29 17 38 17C43 17 45 20 45 24C45 30 40 35 33 35"),
            stroke = SolidColor(Cc.Lavender), strokeLineWidth = 5.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}
