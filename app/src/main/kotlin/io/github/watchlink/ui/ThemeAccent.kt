package io.github.watchlink.ui

import androidx.compose.ui.graphics.Color

/** Local accent palette for hero card and status pills; never sent to LSPosed hosts. */
internal enum class ThemeAccent(
    val preferenceValue: String,
    val title: String,
    val summary: String,
    val swatchLight: Color,
    val swatchDark: Color,
    val heroLightStart: Color,
    val heroLightEnd: Color,
    val heroDarkStart: Color,
    val heroDarkEnd: Color,
    val heroDarkTint: Color,
    val heroDarkBadgeText: Color,
    val pillLightBg: Color,
    val pillLightText: Color,
    val pillDarkBg: Color,
    val pillDarkText: Color,
) {
    EMERALD(
        preferenceValue = "emerald",
        title = "森屿翠绿",
        summary = "清新自然（默认）",
        swatchLight = Color(0xFF168A6B),
        swatchDark = Color(0xFF5CE0B8),
        heroLightStart = Color(0xFF127A5E),
        heroLightEnd = Color(0xFF1FA382),
        heroDarkStart = Color(0xFF103329),
        heroDarkEnd = Color(0xFF184A3B),
        heroDarkTint = Color(0xFF5CE0B8),
        heroDarkBadgeText = Color(0xFF7BEAC8),
        pillLightBg = Color(0xFFE6F6EF),
        pillLightText = Color(0xFF127A5E),
        pillDarkBg = Color(0xFF153A2F),
        pillDarkText = Color(0xFF5CE0B8),
    ),
    OCEAN(
        preferenceValue = "ocean",
        title = "曜石海蓝",
        summary = "沉稳通透",
        swatchLight = Color(0xFF2563EB),
        swatchDark = Color(0xFF60A5FA),
        heroLightStart = Color(0xFF1D4ED8),
        heroLightEnd = Color(0xFF2563EB),
        heroDarkStart = Color(0xFF122645),
        heroDarkEnd = Color(0xFF1B3A66),
        heroDarkTint = Color(0xFF7AB3FF),
        heroDarkBadgeText = Color(0xFF9AC5FF),
        pillLightBg = Color(0xFFE8F1FF),
        pillLightText = Color(0xFF1D4ED8),
        pillDarkBg = Color(0xFF162D4F),
        pillDarkText = Color(0xFF7AB3FF),
    ),
    AMBER(
        preferenceValue = "amber",
        title = "琥珀暖橙",
        summary = "温暖明快",
        swatchLight = Color(0xFFD97706),
        swatchDark = Color(0xFFFBBF24),
        heroLightStart = Color(0xFFC25E0A),
        heroLightEnd = Color(0xFFEA8A1A),
        heroDarkStart = Color(0xFF3E2610),
        heroDarkEnd = Color(0xFF593616),
        heroDarkTint = Color(0xFFFBBF24),
        heroDarkBadgeText = Color(0xFFFDE08D),
        pillLightBg = Color(0xFFFFF3E0),
        pillLightText = Color(0xFFB45309),
        pillDarkBg = Color(0xFF422A12),
        pillDarkText = Color(0xFFFBBF24),
    ),
    LAVENDER(
        preferenceValue = "lavender",
        title = "莫兰迪紫",
        summary = "柔和低饱和",
        swatchLight = Color(0xFF7C3AED),
        swatchDark = Color(0xFFC084FC),
        heroLightStart = Color(0xFF6343B8),
        heroLightEnd = Color(0xFF835FD8),
        heroDarkStart = Color(0xFF271B45),
        heroDarkEnd = Color(0xFF3A2766),
        heroDarkTint = Color(0xFFC4A1FF),
        heroDarkBadgeText = Color(0xFFDCC6FF),
        pillLightBg = Color(0xFFF2ECFF),
        pillLightText = Color(0xFF6343B8),
        pillDarkBg = Color(0xFF2E2052),
        pillDarkText = Color(0xFFC4A1FF),
    ),
    ;

    companion object {
        val Default = EMERALD

        fun fromPreference(value: String?): ThemeAccent =
            entries.firstOrNull { it.preferenceValue == value } ?: Default
    }
}
