package com.lumina.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Reference navigation: a compact floating three-destination pill.
 * Library and Settings are destinations, not secondary actions mixed into the dock.
 */
@Composable
internal fun HomeDock(
    selected: Int,
    onHome: () -> Unit,
    onLibrary: () -> Unit,
    onSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val destinations = listOf(
        Triple("Home", Mark.Home, onHome),
        Triple("Library", Mark.Folder, onLibrary),
        Triple("Settings", Mark.Settings, onSettings),
    )
    Surface(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(30.dp),
        color = colors.surfaceContainer.copy(alpha = .96f),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f)),
        shadowElevation = 8.dp,
    ) {
        Row(
            Modifier.selectableGroup().padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEachIndexed { index, (label, icon, action) ->
                val active = selected == index
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .selectable(active, role = Role.Tab, onClick = action)
                        .semantics { contentDescription = "$label tab" },
                    shape = RoundedCornerShape(24.dp),
                    color = if (active) colors.primaryContainer else Color.Transparent,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LuminaMark(icon, if (active) colors.onPrimaryContainer else colors.onSurfaceVariant, Modifier.size(21.dp))
                        if (active) {
                            Spacer(Modifier.width(7.dp))
                            Text(label, color = colors.onPrimaryContainer, style = MaterialTheme.typography.labelLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** Preserves the adaptive sizing rule used by library layout tests and accessibility scaling. */
internal fun luminaHomeFolderColumns(widthDp: Float, fontScale: Float): Int =
    if (widthDp >= 296f && fontScale <= 1.25f) 2 else 1

/** Folder rows follow the reference's simple icon + name + video-count hierarchy. */
@Composable
internal fun HomeFolderStrip(groups: List<Pair<String,List<Video>>>, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.forEach { (id, videos) ->
            Surface(
                onClick = { onOpen(id) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = colors.surfaceContainer,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        LuminaMark(Mark.Folder, colors.primary, Modifier.size(24.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(videos.first().folder, style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (videos.size == 1) "1 video" else "${videos.size} videos",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    LuminaMark(Mark.ChevronRight, colors.onSurfaceVariant, Modifier.size(18.dp))
                }
            }
        }
    }
}
