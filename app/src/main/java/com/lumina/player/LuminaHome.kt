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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun HomeDock(home: Boolean, onHome: () -> Unit, onFolders: () -> Unit, onShare: () -> Unit, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = RoundedCornerShape(26.dp), color = colors.surfaceVariant) {
        Row(Modifier.fillMaxWidth().padding(5.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf("Home" to Mark.Home, "Folders" to Mark.Folder, "Share" to Mark.Share, "Settings" to Mark.Settings).forEachIndexed { i, (label, icon) ->
                val selected = if (home) i == 0 else i == 1
                val action = listOf(onHome, onFolders, onShare, onSettings)[i]
                Surface(shape = RoundedCornerShape(19.dp), color = if (selected) colors.primaryContainer else Color.Transparent,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp).then(
                        if (i < 2) Modifier.selectable(selected, role = Role.Tab, onClick = action)
                        else Modifier.clickable(role = Role.Button, onClick = action))
                        .semantics { contentDescription = when(i) { 1 -> "Browse folders"; 3 -> "Library settings"; else -> label } }) {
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

@Composable
internal fun HomeFolderStrip(groups: List<Pair<String,List<Video>>>, onOpen: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 310.dp && LocalDensity.current.fontScale <= 1.15f) 3 else if (maxWidth >= 220.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    row.forEachIndexed { index, (id,videos) ->
                        Surface(onClick = { onOpen(id) }, modifier = Modifier.weight(1f).heightIn(min = 82.dp), shape = RoundedCornerShape(18.dp), color = colors.surface) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LuminaMark(Mark.Folder, colors.primary, Modifier.size(24.dp))
                                Text(videos.first().folder, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${videos.size} videos", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
