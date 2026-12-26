package io.github.watchlink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal fun LazyListScope.appearancePage(
    selected: InterfaceStyle,
    onSelect: (InterfaceStyle) -> Unit,
    mode: AppearanceMode,
    onModeSelect: (AppearanceMode) -> Unit,
    accent: ThemeAccent = ThemeAccent.Default,
    onAccentSelect: (ThemeAccent) -> Unit = {},
) {
    item("interface-style") {
        Card(Modifier.fillMaxWidth().selectableGroup()) {
            InterfaceStyle.entries.forEachIndexed { index, style ->
                if (index > 0) HorizontalDivider()
                BasicComponent(
                    title = style.title,
                    summary = when (style) {
                        InterfaceStyle.MIUIX -> "MIUI 风格"
                        InterfaceStyle.COUI -> "ColorOS 风格"
                    },
                    modifier = Modifier.selectable(
                        selected = selected == style,
                        role = Role.RadioButton,
                        onClick = { onSelect(style) },
                    ),
                    endActions = { RadioIndicator(selected == style) },
                )
            }
        }
    }
    item("appearance-mode-title") { SectionTitle("深浅色模式") }
    item("appearance-mode") {
        Card(Modifier.fillMaxWidth().selectableGroup()) {
            AppearanceMode.entries.forEachIndexed { index, choice ->
                if (index > 0) HorizontalDivider()
                BasicComponent(
                    title = choice.title,
                    modifier = Modifier.selectable(
                        selected = mode == choice, role = Role.RadioButton,
                        onClick = { onModeSelect(choice) },
                    ),
                    endActions = { RadioIndicator(mode == choice) },
                )
            }
        }
    }
    item("theme-accent-title") { SectionTitle("主题配色") }
    item("theme-accent") {
        Card(Modifier.fillMaxWidth().selectableGroup()) {
            ThemeAccent.entries.forEachIndexed { index, choice ->
                if (index > 0) HorizontalDivider()
                BasicComponent(
                    title = choice.title,
                    summary = choice.summary,
                    modifier = Modifier.selectable(
                        selected = accent == choice,
                        role = Role.RadioButton,
                        onClick = { onAccentSelect(choice) },
                    ),
                    endActions = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(if (LocalAppearanceDark.current) choice.swatchDark else choice.swatchLight),
                            )
                            RadioIndicator(accent == choice)
                        }
                    },
                )
            }
        }
    }
}
