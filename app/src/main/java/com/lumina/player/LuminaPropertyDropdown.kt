package com.lumina.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Only multi-choice property strips use this control. No chevron, no horizontal scrolling. */
@Composable
internal fun LuminaPropertyDropdown(
    label: String,
    labels: List<String>,
    selected: Int,
    enabled: Boolean = true,
    unselectedLabel: String = "Custom",
    optionEnabled: (Int) -> Boolean = { true },
    leading: (@Composable (Int) -> Unit)? = null,
    onSelect: (Int) -> Unit,
) {
    var expanded by rememberSaveable(label) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val current = labels.getOrNull(selected) ?: unselectedLabel
    if (!enabled && expanded) LaunchedEffect(enabled) { expanded = false }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stack = maxWidth < 280.dp || LocalDensity.current.fontScale > 1.25f
        Surface(
            onClick = { expanded = true }, enabled = enabled && labels.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "Select $label"
                stateDescription = current
            },
            shape = RoundedCornerShape(12.dp),
            color = colors.surfaceVariant.copy(alpha = .38f),
            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .6f)),
        ) {
            val valueColor = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = .55f)
            val value: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (selected in labels.indices) leading?.invoke(selected)
                    Text(current, color = valueColor, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (stack) Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.Center) {
                Text(label, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                value()
            } else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(label, Modifier.weight(1f), color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { value() }
            }
        }
        DropdownMenu(
            expanded = expanded && enabled, onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(max = 400.dp).width(maxWidth.coerceAtMost(400.dp)).heightIn(max = 320.dp),
        ) {
            labels.forEachIndexed { index, item ->
                DropdownMenuItem(
                    text = { Text(item, style = MaterialTheme.typography.bodyMedium, color = when { !optionEnabled(index) -> colors.onSurface.copy(alpha = .38f); index == selected -> colors.primary; else -> colors.onSurface }) },
                    enabled = optionEnabled(index),
                    onClick = { expanded = false; onSelect(index) },
                    leadingIcon = if (leading == null) null else ({ leading(index) }),
                    trailingIcon = if (index == selected) ({ LuminaMark(Mark.Check, colors.primary, Modifier.size(20.dp)) }) else null,
                )
            }
        }
    }
}
