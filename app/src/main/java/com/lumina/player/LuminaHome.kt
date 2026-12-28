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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun HomeDock(onHome: () -> Unit, onCollections: () -> Unit, onShare: () -> Unit, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = RoundedCornerShape(24.dp), color = colors.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(5.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf("Home" to Mark.Home, "Saved" to Mark.Queue, "Share" to Mark.Share, "Settings" to Mark.Settings).forEachIndexed { i, (label, icon) ->
                val selected = i == 0
                val action = listOf(onHome, onCollections, onShare, onSettings)[i]
                Surface(shape = RoundedCornerShape(19.dp), color = if (selected) colors.primaryContainer else Color.Transparent,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).then(
                        if (i == 0) Modifier.selectable(selected, role = Role.Tab, onClick = action)
                        else Modifier.clickable(role = Role.Button, onClick = action))
                        .semantics { contentDescription = when(i) { 1 -> "Collections"; 3 -> "Library settings"; else -> label } }) {
                    val ink = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
                    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                        LuminaMark(icon, ink, Modifier.size(22.dp))
                        Text(label, color = ink, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Two spacious tiles on regular phones, one when scaled text needs more room. */
internal fun luminaHomeFolderColumns(widthDp: Float, fontScale: Float): Int =
    if (widthDp >= 296f && fontScale <= 1.25f) 2 else 1

@Composable
internal fun HomeFolderStrip(groups: List<Pair<String,List<Video>>>, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = luminaHomeFolderColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            groups.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (id,videos) ->
                        Surface(onClick = { onOpen(id) }, modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 76.dp),
                            shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(colors.primaryContainer),
                                    contentAlignment = Alignment.Center) {
                                    LuminaMark(Mark.Folder, colors.onPrimaryContainer, Modifier.size(22.dp))
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(videos.first().folder, style = MaterialTheme.typography.titleSmall,
                                        color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(if (videos.size == 1) "1 video" else "${videos.size} videos",
                                        style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
