package io.github.watchlink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Scheme A ("森屿翠绿 · 轻盈版") semantic color tokens, status badges, and vector icons.
 * Pure Compose vector drawing with zero bitmaps or blur effects.
 */
internal data class HeroStyle(
    val brush: Brush,
    val content: Color,
    val subContent: Color,
    val iconContainer: Color,
    val iconTint: Color,
    val badgeContainer: Color,
    val badgeContent: Color,
)

internal object WatchLinkPalette {
    @Composable
    fun heroReadyRunning(): HeroStyle {
        val dark = LocalAppearanceDark.current
        val accent = LocalThemeAccent.current
        return if (dark) {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(accent.heroDarkStart, accent.heroDarkEnd)),
                content = Color(0xFFF3F6FA),
                subContent = Color(0xFFD2DCE8),
                iconContainer = accent.heroDarkTint.copy(alpha = 0.16f),
                iconTint = accent.heroDarkTint,
                badgeContainer = accent.heroDarkTint.copy(alpha = 0.18f),
                badgeContent = accent.heroDarkBadgeText,
            )
        } else {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(accent.heroLightStart, accent.heroLightEnd)),
                content = Color.White,
                subContent = Color.White.copy(alpha = 0.88f),
                iconContainer = Color.White.copy(alpha = 0.18f),
                iconTint = Color.White,
                badgeContainer = Color.White.copy(alpha = 0.20f),
                badgeContent = Color.White,
            )
        }
    }

    @Composable
    fun heroReadyIdle(): HeroStyle {
        val dark = LocalAppearanceDark.current
        return if (dark) {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFF132C4D), Color(0xFF1B3F6B))),
                content = Color(0xFFEAF2FF),
                subContent = Color(0xFFB9CFE8),
                iconContainer = Color(0xFF7AB3FF).copy(alpha = 0.16f),
                iconTint = Color(0xFF7AB3FF),
                badgeContainer = Color(0xFF7AB3FF).copy(alpha = 0.18f),
                badgeContent = Color(0xFF9AC5FF),
            )
        } else {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFF1B5CA8), Color(0xFF2B79D1))),
                content = Color.White,
                subContent = Color.White.copy(alpha = 0.88f),
                iconContainer = Color.White.copy(alpha = 0.18f),
                iconTint = Color.White,
                badgeContainer = Color.White.copy(alpha = 0.20f),
                badgeContent = Color.White,
            )
        }
    }

    @Composable
    fun heroAttention(): HeroStyle {
        val dark = LocalAppearanceDark.current
        return if (dark) {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFF362811), Color(0xFF453315))),
                content = Color(0xFFFFD873),
                subContent = Color(0xFFE5C470),
                iconContainer = Color(0xFFFFD166).copy(alpha = 0.16f),
                iconTint = Color(0xFFFFD166),
                badgeContainer = Color(0xFFFFD166).copy(alpha = 0.18f),
                badgeContent = Color(0xFFFFDE8A),
            )
        } else {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFFFFF2CC), Color(0xFFFFE59E))),
                content = Color(0xFF5C3B05),
                subContent = Color(0xFF754E0C),
                iconContainer = Color(0xFFD97706).copy(alpha = 0.16f),
                iconTint = Color(0xFFB45309),
                badgeContainer = Color(0xFFB45309).copy(alpha = 0.14f),
                badgeContent = Color(0xFF78350F),
            )
        }
    }

    @Composable
    fun heroMissingScope(): HeroStyle {
        val dark = LocalAppearanceDark.current
        return if (dark) {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFF3D1A20), Color(0xFF52222B))),
                content = Color(0xFFFF9AA3),
                subContent = Color(0xFFE6A5AC),
                iconContainer = Color(0xFFFF7A85).copy(alpha = 0.18f),
                iconTint = Color(0xFFFF7A85),
                badgeContainer = Color(0xFFFF7A85).copy(alpha = 0.20f),
                badgeContent = Color(0xFFFFA5AD),
            )
        } else {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFFC43140), Color(0xFFD94A59))),
                content = Color.White,
                subContent = Color.White.copy(alpha = 0.88f),
                iconContainer = Color.White.copy(alpha = 0.18f),
                iconTint = Color.White,
                badgeContainer = Color.White.copy(alpha = 0.20f),
                badgeContent = Color.White,
            )
        }
    }

    @Composable
    fun heroPending(): HeroStyle {
        val dark = LocalAppearanceDark.current
        return if (dark) {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFF282C32), Color(0xFF31363E))),
                content = Color(0xFFE5E8EC),
                subContent = Color(0xFFB0B7C0),
                iconContainer = Color.White.copy(alpha = 0.10f),
                iconTint = Color(0xFFD0D6DE),
                badgeContainer = Color.White.copy(alpha = 0.10f),
                badgeContent = Color(0xFFD0D6DE),
            )
        } else {
            HeroStyle(
                brush = Brush.horizontalGradient(listOf(Color(0xFFE9EDF1), Color(0xFFDFE5EB))),
                content = Color(0xFF2F353D),
                subContent = Color(0xFF57606A),
                iconContainer = Color(0xFF2F353D).copy(alpha = 0.08f),
                iconTint = Color(0xFF3E4650),
                badgeContainer = Color(0xFF2F353D).copy(alpha = 0.08f),
                badgeContent = Color(0xFF3E4650),
            )
        }
    }

    @Composable
    fun activePillColors(): Pair<Color, Color> {
        val accent = LocalThemeAccent.current
        return if (LocalAppearanceDark.current) {
            accent.pillDarkBg to accent.pillDarkText
        } else {
            accent.pillLightBg to accent.pillLightText
        }
    }

    @Composable
    fun infoPillColors(): Pair<Color, Color> = if (LocalAppearanceDark.current) {
        Color(0xFF1A2D4A) to Color(0xFF7AB3FF)
    } else {
        Color(0xFFE8F2FF) to Color(0xFF1D63C6)
    }

    @Composable
    fun experimentalPillColors(): Pair<Color, Color> = if (LocalAppearanceDark.current) {
        Color(0xFF26234A) to Color(0xFFA5B4FC)
    } else {
        Color(0xFFEEF2FF) to Color(0xFF4F46E5)
    }

    @Composable
    fun warningPillColors(): Pair<Color, Color> = if (LocalAppearanceDark.current) {
        Color(0xFF3B2D14) to Color(0xFFFCD34D)
    } else {
        Color(0xFFFEF3C7) to Color(0xFFB45309)
    }

    @Composable
    fun neutralPillColors(): Pair<Color, Color> = if (LocalAppearanceDark.current) {
        Color(0xFF2C3138) to Color(0xFFAAB2BC)
    } else {
        Color(0xFFEDF0F4) to Color(0xFF5A6472)
    }

    @Composable
    fun accentFor(page: WatchLinkPage): Color {
        val dark = LocalAppearanceDark.current
        return when (page) {
            WatchLinkPage.REMINDERS -> if (dark) Color(0xFFFFA057) else Color(0xFFF07A28)
            WatchLinkPage.LIVE -> if (dark) Color(0xFF58A6FF) else Color(0xFF2383F5)
            WatchLinkPage.NOTIFICATIONS -> if (dark) Color(0xFF818CF8) else Color(0xFF5563EB)
            WatchLinkPage.SLEEP -> if (dark) Color(0xFFA78BFA) else Color(0xFF735CEB)
            WatchLinkPage.BATTERY -> if (dark) Color(0xFF34D399) else Color(0xFF149E6A)
            WatchLinkPage.MY_DEVICES, WatchLinkPage.WIFI, WatchLinkPage.WIFI_SYNC ->
                if (dark) Color(0xFF38BDF8) else Color(0xFF0284C7)
            WatchLinkPage.PURIFICATION -> if (dark) Color(0xFF94A3B8) else Color(0xFF475569)
            WatchLinkPage.WATCH_FACE -> if (dark) Color(0xFF2DD4BF) else Color(0xFF0D9488)
            WatchLinkPage.APPEARANCE -> if (dark) Color(0xFFF472B6) else Color(0xFFDB2777)
            WatchLinkPage.GUIDE -> if (dark) Color(0xFFFBBF24) else Color(0xFFD97706)
            WatchLinkPage.HEALTH_SYNC -> if (dark) Color(0xFF34D399) else Color(0xFF10B981)
            WatchLinkPage.DIAGNOSTICS -> if (dark) Color(0xFF4ADE80) else Color(0xFF15803D)
            WatchLinkPage.ABOUT, WatchLinkPage.COMPATIBILITY, WatchLinkPage.HOME ->
                if (dark) Color(0xFF94A3B8) else Color(0xFF64748B)
        }
    }
}

@Composable
internal fun StatusPill(
    text: String,
    background: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun ActionChip(
    label: String,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    backgroundColor: Color = InterfaceColors.surfaceContainerHighest,
) {
    val labelColor = if (enabled) accentColor else InterfaceColors.onSurfaceVariantSummary.copy(alpha = 0.45f)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(backgroundColor)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = labelColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun FeatureIconBadge(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    containerSize: Dp = 36.dp,
    iconSize: Dp = 19.dp,
) {
    val bgAlpha = if (LocalAppearanceDark.current) 0.18f else 0.13f
    Box(
        modifier = modifier
            .size(containerSize)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = bgAlpha)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

internal object WatchLinkIcons {
    private fun strokeIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.strokePath(
        width: Float = 1.85f,
        block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit,
    ) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    val Reminders = strokeIcon("Reminders") {
        strokePath {
            moveTo(12f, 5f)
            curveTo(8.13f, 5f, 5f, 8.13f, 5f, 12f)
            curveTo(5f, 15.87f, 8.13f, 19f, 12f, 19f)
            curveTo(15.87f, 19f, 19f, 15.87f, 19f, 12f)
            curveTo(19f, 8.13f, 15.87f, 5f, 12f, 5f)
            close()
            moveTo(12f, 8.5f); verticalLineTo(12f); lineTo(14.5f, 13.5f)
            moveTo(5.5f, 4f); lineTo(3.5f, 6f)
            moveTo(18.5f, 4f); lineTo(20.5f, 6f)
        }
    }

    val Live = strokeIcon("Live") {
        strokePath {
            moveTo(4f, 12f); lineTo(7.5f, 12f); lineTo(9.8f, 7f)
            lineTo(13.5f, 17f); lineTo(16f, 12f); lineTo(20f, 12f)
        }
    }

    val Notifications = strokeIcon("Notifications") {
        strokePath {
            moveTo(6.5f, 10.5f)
            curveTo(6.5f, 7.2f, 8.9f, 4.8f, 12f, 4.8f)
            curveTo(15.1f, 4.8f, 17.5f, 7.2f, 17.5f, 10.5f)
            verticalLineTo(14.5f); lineTo(19.2f, 16.8f); lineTo(4.8f, 16.8f)
            lineTo(6.5f, 14.5f); close()
            moveTo(10f, 19.3f); curveTo(10.5f, 20.1f, 11.2f, 20.5f, 12f, 20.5f)
            curveTo(12.8f, 20.5f, 13.5f, 20.1f, 14f, 19.3f)
        }
    }

    val Sleep = strokeIcon("Sleep") {
        strokePath {
            moveTo(19.2f, 14.2f)
            curveTo(18.1f, 14.6f, 16.9f, 14.8f, 15.7f, 14.6f)
            curveTo(12.2f, 14.1f, 9.6f, 11.1f, 9.8f, 7.6f)
            curveTo(9.9f, 6.4f, 10.3f, 5.2f, 11f, 4.3f)
            curveTo(7.2f, 4.8f, 4.4f, 8.1f, 4.6f, 12.1f)
            curveTo(4.8f, 16.3f, 8.3f, 19.6f, 12.5f, 19.5f)
            curveTo(15.5f, 19.4f, 18.1f, 17.4f, 19.2f, 14.2f)
            close()
        }
    }

    val Battery = strokeIcon("Battery") {
        strokePath {
            moveTo(4f, 8.2f); lineTo(17.5f, 8.2f)
            curveTo(18.4f, 8.2f, 19f, 8.8f, 19f, 9.7f)
            verticalLineTo(14.3f)
            curveTo(19f, 15.2f, 18.4f, 15.8f, 17.5f, 15.8f)
            lineTo(4f, 15.8f)
            curveTo(3.1f, 15.8f, 2.5f, 15.2f, 2.5f, 14.3f)
            verticalLineTo(9.7f)
            curveTo(2.5f, 8.8f, 3.1f, 8.2f, 4f, 8.2f)
            close()
            moveTo(21.2f, 10.6f); verticalLineTo(13.4f)
            moveTo(11.3f, 9.8f); lineTo(9.6f, 12.1f); lineTo(11.6f, 12.1f); lineTo(10.1f, 14.3f)
        }
    }

    val Devices = strokeIcon("Devices") {
        strokePath {
            moveTo(8.5f, 6.5f); lineTo(15.5f, 6.5f)
            curveTo(16.6f, 6.5f, 17.5f, 7.4f, 17.5f, 8.5f)
            verticalLineTo(15.5f)
            curveTo(17.5f, 16.6f, 16.6f, 17.5f, 15.5f, 17.5f)
            lineTo(8.5f, 17.5f)
            curveTo(7.4f, 17.5f, 6.5f, 16.6f, 6.5f, 15.5f)
            verticalLineTo(8.5f)
            curveTo(6.5f, 7.4f, 7.4f, 6.5f, 8.5f, 6.5f)
            close()
            moveTo(9.5f, 3.5f); lineTo(14.5f, 3.5f)
            moveTo(9.5f, 20.5f); lineTo(14.5f, 20.5f)
            moveTo(10.2f, 12f); lineTo(11.5f, 13.3f); lineTo(14.2f, 10.5f)
        }
    }

    val Purification = strokeIcon("Purification") {
        strokePath {
            moveTo(18.5f, 5.5f)
            curveTo(12f, 5.5f, 6.8f, 8.5f, 5.5f, 14.5f)
            curveTo(5.1f, 16.4f, 6.5f, 18.5f, 9f, 18.5f)
            curveTo(14.8f, 18.5f, 18.5f, 13.5f, 18.5f, 5.5f)
            close()
            moveTo(6f, 18.5f); lineTo(13.5f, 11f)
        }
    }

    val WatchFace = strokeIcon("WatchFace") {
        strokePath {
            moveTo(12f, 4.5f)
            curveTo(7.86f, 4.5f, 4.5f, 7.86f, 4.5f, 12f)
            curveTo(4.5f, 16.14f, 7.86f, 19.5f, 12f, 19.5f)
            curveTo(16.14f, 19.5f, 19.5f, 16.14f, 19.5f, 12f)
            curveTo(19.5f, 7.86f, 16.14f, 4.5f, 12f, 4.5f)
            close()
            moveTo(12f, 7.2f); verticalLineTo(8.3f)
            moveTo(12f, 15.7f); verticalLineTo(16.8f)
            moveTo(7.2f, 12f); horizontalLineTo(8.3f)
            moveTo(15.7f, 12f); horizontalLineTo(16.8f)
            moveTo(12f, 12f); lineTo(14.3f, 9.8f)
        }
    }

    val Appearance = strokeIcon("Appearance") {
        strokePath {
            moveTo(12f, 4f)
            curveTo(7.58f, 4f, 4f, 7.36f, 4f, 11.5f)
            curveTo(4f, 15.64f, 7.36f, 19f, 11.5f, 19f)
            lineTo(13f, 19f)
            curveTo(14.38f, 19f, 15.5f, 17.88f, 15.5f, 16.5f)
            curveTo(15.5f, 15.8f, 15.2f, 15.2f, 14.8f, 14.8f)
            curveTo(14.4f, 14.4f, 14.5f, 13.7f, 15.1f, 13.5f)
            lineTo(16.8f, 13.5f)
            curveTo(18.6f, 13.5f, 20f, 12.1f, 20f, 10.3f)
            curveTo(20f, 6.8f, 16.4f, 4f, 12f, 4f)
            close()
            moveTo(8.5f, 10.5f); lineTo(8.6f, 10.5f)
            moveTo(11.5f, 8.2f); lineTo(11.6f, 8.2f)
            moveTo(15f, 9.2f); lineTo(15.1f, 9.2f)
        }
    }

    val Guide = strokeIcon("Guide") {
        strokePath {
            moveTo(4.5f, 6.2f)
            curveTo(4.5f, 5.5f, 5.1f, 5f, 5.8f, 5f)
            lineTo(10.5f, 5f)
            curveTo(11.3f, 5f, 12f, 5.7f, 12f, 6.5f)
            verticalLineTo(19f)
            curveTo(12f, 18.2f, 11.3f, 17.5f, 10.5f, 17.5f)
            lineTo(5.8f, 17.5f)
            curveTo(5.1f, 17.5f, 4.5f, 17f, 4.5f, 16.3f)
            close()
            moveTo(19.5f, 6.2f)
            curveTo(19.5f, 5.5f, 18.9f, 5f, 18.2f, 5f)
            lineTo(13.5f, 5f)
            curveTo(12.7f, 5f, 12f, 5.7f, 12f, 6.5f)
            verticalLineTo(19f)
            curveTo(12f, 18.2f, 12.7f, 17.5f, 13.5f, 17.5f)
            lineTo(18.2f, 17.5f)
            curveTo(18.9f, 17.5f, 19.5f, 17f, 19.5f, 16.3f)
            close()
        }
    }

    val Diagnostics = strokeIcon("Diagnostics") {
        strokePath {
            moveTo(4.5f, 5.5f); lineTo(19.5f, 5.5f)
            curveTo(20.1f, 5.5f, 20.5f, 5.9f, 20.5f, 6.5f)
            verticalLineTo(17.5f)
            curveTo(20.5f, 18.1f, 20.1f, 18.5f, 19.5f, 18.5f)
            lineTo(4.5f, 18.5f)
            curveTo(3.9f, 18.5f, 3.5f, 18.1f, 3.5f, 17.5f)
            verticalLineTo(6.5f)
            curveTo(3.5f, 5.9f, 3.9f, 5.5f, 4.5f, 5.5f)
            close()
            moveTo(7.5f, 10f); lineTo(9.8f, 12f); lineTo(7.5f, 14f)
            moveTo(12f, 14f); horizontalLineTo(16.5f)
        }
    }

    val About = strokeIcon("About") {
        strokePath {
            moveTo(12f, 4f)
            curveTo(7.58f, 4f, 4f, 7.58f, 4f, 12f)
            curveTo(4f, 16.42f, 7.58f, 20f, 12f, 20f)
            curveTo(16.42f, 20f, 20f, 16.42f, 20f, 12f)
            curveTo(20f, 7.58f, 16.42f, 4f, 12f, 4f)
            close()
            moveTo(12f, 11f); verticalLineTo(15.5f)
            moveTo(12f, 8.2f); verticalLineTo(8.3f)
        }
    }

    fun forPage(page: WatchLinkPage): ImageVector = when (page) {
        WatchLinkPage.REMINDERS -> Reminders
        WatchLinkPage.LIVE -> Live
        WatchLinkPage.NOTIFICATIONS -> Notifications
        WatchLinkPage.SLEEP -> Sleep
        WatchLinkPage.BATTERY -> Battery
        WatchLinkPage.MY_DEVICES, WatchLinkPage.WIFI, WatchLinkPage.WIFI_SYNC -> Devices
        WatchLinkPage.PURIFICATION -> Purification
        WatchLinkPage.WATCH_FACE -> WatchFace
        WatchLinkPage.APPEARANCE -> Appearance
        WatchLinkPage.GUIDE -> Guide
        WatchLinkPage.HEALTH_SYNC -> Live
        WatchLinkPage.DIAGNOSTICS -> Diagnostics
        WatchLinkPage.ABOUT, WatchLinkPage.COMPATIBILITY, WatchLinkPage.HOME -> About
    }
}
