package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.RouteStatsCalculator
import com.example.data.db.ActivityEntity
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.IceWhite
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavyGlass
import com.example.ui.theme.RoseError
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SolarOrange
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Panel de historial local (Room) con búsqueda, borrado y copia de seguridad JSON (Fase 5).
 */
@Composable
fun HistorySheet(
    activities: List<ActivityEntity>,
    activeActivityId: String?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onSelectActivity: (String) -> Unit,
    onDeleteActivity: (String) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDelete by remember { mutableStateOf<ActivityEntity?>(null) }

    val filtered = remember(activities, searchQuery) {
        if (searchQuery.isBlank()) {
            activities
        } else {
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            activities.filter {
                it.name.lowercase(Locale.ROOT).contains(q) || it.fileName.lowercase(Locale.ROOT).contains(q)
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 540.dp),
        color = NavyGlass,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, NavyBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Historial local (${activities.size})", style = MaterialTheme.typography.titleLarge, color = IceWhite)
                    Text("Guardado en el dispositivo sin servidor.", style = MaterialTheme.typography.bodyMedium, color = SlateMuted)
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("close_history_button")) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar historial", tint = IceWhite)
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Buscar por nombre…", color = SlateMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = SlateMuted) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("history_search_input"),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onExportBackup,
                    enabled = activities.isNotEmpty(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("export_backup_button"),
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Backup JSON", color = CyanAccent)
                }
                OutlinedButton(
                    onClick = onImportBackup,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("import_backup_button"),
                ) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = null, tint = IceWhite, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Restaurar", color = IceWhite)
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 26.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (activities.isEmpty()) "Aún no tienes actividades guardadas. Importa un GPX para guardarlo aquí." else "No hay rutas que coincidan con la búsqueda.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        val isActive = item.id == activeActivityId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isActive) CyanAccent.copy(alpha = 0.14f) else NavyElevated.copy(alpha = 0.78f))
                                .clickable { onSelectActivity(item.id) }
                                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    item.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (isActive) CyanAccent else IceWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(RouteStatsCalculator.formatDistance(item.distanceMeters), style = MaterialTheme.typography.labelSmall, color = SlateMuted)
                                    Text("+${RouteStatsCalculator.formatElevation(item.elevationGainMeters)}", style = MaterialTheme.typography.labelSmall, color = SolarOrange)
                                    if (item.photoCount > 0) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(12.dp))
                                            Text("${item.photoCount}", style = MaterialTheme.typography.labelSmall, color = CyanAccent)
                                        }
                                    }
                                    Text(formatDate(item.createdAt), style = MaterialTheme.typography.labelMedium, color = SlateMuted)
                                }
                            }
                            IconButton(
                                onClick = { pendingDelete = item },
                                modifier = Modifier.testTag("delete_activity_${item.id}"),
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Borrar actividad", tint = RoseError, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { activity ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = NavyElevated,
            title = {
                Text("¿Borrar actividad?", color = IceWhite, style = MaterialTheme.typography.titleMedium)
            },
            text = {
                Text(
                    "Se borrará «${activity.name}» junto con su GPX original, fotos y audio asociados. Esta acción no se puede deshacer.",
                    color = SlateMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteActivity(activity.id)
                    },
                    modifier = Modifier.testTag("confirm_delete_activity_button"),
                ) {
                    Text("Borrar", color = RoseError)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDelete = null },
                    modifier = Modifier.testTag("cancel_delete_activity_button"),
                ) {
                    Text("Cancelar", color = IceWhite)
                }
            },
        )
    }
}

private fun formatDate(epochMillis: Long): String {
    return try {
        SimpleDateFormat("dd MMM", Locale("es", "ES")).format(Date(epochMillis))
    } catch (_: Exception) {
        ""
    }
}
