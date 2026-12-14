package dev.kryvanta.olyvexis.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kryvanta.suite.SuiteColors

/**
 * App palette for the setup and phone controller, built on the shared Kryvanta suite palette.
 */
object DeskColors {
    val Background = Color(SuiteColors.Bg)
    val Surface = Color(SuiteColors.Surface)
    val SurfaceElevated = Color(SuiteColors.SurfaceElevated)
    val SurfaceInteractive = Color(SuiteColors.SurfaceInteractive)

    val BorderSubtle = Color(0x1AFFFFFF)
    val BorderMedium = Color(0x2EFFFFFF)

    val Accent = Color(SuiteColors.Accent)
    val OnAccent = Color(SuiteColors.OnAccent)
    val AccentBright = Color(SuiteColors.AccentBright)
    val AccentContainer = Color(SuiteColors.SurfaceSelected)

    val Success = Color(SuiteColors.Success)
    val Warning = Color(SuiteColors.Warn)
    val WarningContainer = Color(SuiteColors.WarnBg)
    val Error = Color(SuiteColors.Error)
    val ErrorContainer = Color(SuiteColors.ErrorBg)

    val TextPrimary = Color(SuiteColors.TextPrimary)
    val TextSecondary = Color(SuiteColors.TextMuted)
    val TextMuted = Color(SuiteColors.TextSubtle)

    val OverlayScrim = Color(0x80000000)
    val IconMuted = Color.White.copy(alpha = 0.75f)
    val TextCaption = Color.White.copy(alpha = 0.6f)
    val TextHint = Color.White.copy(alpha = 0.3f)
    val TextHintFaint = Color.White.copy(alpha = 0.22f)
}

/** Shared corner radius scale for setup and controller UI. */
object DeskRadius {
    val Small = 8.dp
    val Control = 12.dp
    val Card = 22.dp
}

private val OlyvexisColorScheme = darkColorScheme(
    primary = DeskColors.Accent,
    onPrimary = DeskColors.OnAccent,
    primaryContainer = DeskColors.AccentContainer,
    onPrimaryContainer = DeskColors.AccentBright,
    secondary = DeskColors.AccentBright,
    onSecondary = DeskColors.OnAccent,
    background = DeskColors.Background,
    onBackground = DeskColors.TextPrimary,
    surface = DeskColors.Surface,
    onSurface = DeskColors.TextPrimary,
    surfaceVariant = DeskColors.SurfaceElevated,
    onSurfaceVariant = DeskColors.TextSecondary,
    outline = DeskColors.BorderMedium,
    outlineVariant = DeskColors.BorderSubtle,
    error = DeskColors.Error,
    onError = Color.White,
)

private val OlyvexisTypography = Typography(
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
        color = DeskColors.TextPrimary,
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
        color = DeskColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        color = DeskColors.TextPrimary,
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        color = DeskColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = DeskColors.TextSecondary,
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = DeskColors.TextSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = DeskColors.TextSecondary,
    ),
)

@Composable
fun OlyvexisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = OlyvexisColorScheme,
        typography = OlyvexisTypography,
        content = content,
    )
}

/** Primary action button for setup and connection screens. */
@Composable
fun PrimaryActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val bg = if (enabled) DeskColors.Accent else DeskColors.SurfaceInteractive
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(DeskRadius.Control))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 18.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) DeskColors.OnAccent else DeskColors.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = text,
                color = if (enabled) DeskColors.OnAccent else DeskColors.TextMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Secondary dark button with subtle border. */
@Composable
fun SecondaryActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    tint: Color = DeskColors.TextPrimary,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(46.dp),
        shape = RoundedCornerShape(DeskRadius.Control),
        border = BorderStroke(1.dp, if (enabled) DeskColors.BorderMedium else DeskColors.BorderSubtle),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = DeskColors.SurfaceElevated,
            contentColor = tint,
            disabledContainerColor = DeskColors.Surface,
            disabledContentColor = DeskColors.TextMuted,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
