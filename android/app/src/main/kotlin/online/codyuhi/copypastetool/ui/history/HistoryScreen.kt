package online.codyuhi.copypastetool.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import online.codyuhi.copypastetool.data.model.HistoryItem
import online.codyuhi.copypastetool.ui.components.CedarButton
import online.codyuhi.copypastetool.ui.components.CedarCard
import online.codyuhi.copypastetool.ui.components.CedarDangerButton
import online.codyuhi.copypastetool.ui.components.CedarOutlinedButton
import online.codyuhi.copypastetool.ui.components.DeleteConfirmationDialog
import online.codyuhi.copypastetool.ui.components.Lucide
import online.codyuhi.copypastetool.ui.theme.Cedar
import online.codyuhi.copypastetool.ui.theme.MonoSmall
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun HistoryScreen(
    state: HistoryUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRestore: (HistoryItem) -> Unit,
    onDelete: (HistoryItem) -> Unit,
    onEmpty: () -> Unit,
    onClearMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    var itemToDelete by remember { mutableStateOf<HistoryItem?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            onClearMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = Cedar.colors.canvas,
        modifier = modifier
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 320.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(imageVector = Lucide.ArrowLeft, contentDescription = "Back", tint = Cedar.colors.ink2, modifier = Modifier.size(20.dp))
                        }
                        Text(
                            text = state.title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = Cedar.colors.ink,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.isTrash && !state.items.isNullOrEmpty()) {
                            CedarDangerButton(text = "Empty Trash", enabled = !state.busy, onClick = { confirmEmpty = true })
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (state.isTrash) {
                            "Deleted items stay here for 7 days, then they are permanently deleted."
                        } else {
                            "Earlier versions are kept for 7 days after an edit, then they are permanently deleted."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Cedar.colors.ink3
                    )
                }
            }
            state.error?.let { error ->
                item(span = { GridItemSpan(maxLineSpan) }) {
                    CedarCard(modifier = Modifier.fillMaxWidth()) {
                        Text(text = error, style = MaterialTheme.typography.bodyMedium, color = Cedar.colors.rust)
                        Spacer(modifier = Modifier.height(8.dp))
                        CedarOutlinedButton(text = "Retry", onClick = onRetry)
                    }
                }
            }
            val note = when {
                state.items == null -> if (state.busy) "Loading…" else null
                state.items.isNotEmpty() -> null
                state.isTrash -> "Trash is empty."
                else -> "No earlier versions from the last 7 days."
            }
            if (note != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(text = note, style = MaterialTheme.typography.bodyMedium, color = Cedar.colors.ink3, modifier = Modifier.padding(vertical = 16.dp))
                }
            }
            items(state.items.orEmpty(), key = { it.id }) { item ->
                HistoryCard(item = item, enabled = !state.busy, onRestore = { onRestore(item) }, onDelete = { itemToDelete = item })
            }
        }
    }

    itemToDelete?.let { item ->
        DeleteConfirmationDialog(
            title = "Delete Forever",
            message = "Permanently delete \"${item.title}\"? This cannot be undone.",
            confirmText = "Delete Forever",
            onConfirm = {
                itemToDelete = null
                onDelete(item)
            },
            onDismiss = { itemToDelete = null }
        )
    }
    if (confirmEmpty) {
        DeleteConfirmationDialog(
            title = "Empty Trash",
            message = "Permanently delete everything in Trash? This cannot be undone.",
            confirmText = "Delete Forever",
            onConfirm = {
                confirmEmpty = false
                onEmpty()
            },
            onDismiss = { confirmEmpty = false }
        )
    }
}

@Composable
private fun HistoryCard(item: HistoryItem, enabled: Boolean, onRestore: () -> Unit, onDelete: () -> Unit) {
    val formatter = remember {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withZone(ZoneId.systemDefault())
    }
    val time = formatter.format(Instant.parse(item.createdAt))
    val count = item.snippets.size
    CedarCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Cedar.colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(text = "Expires ${formatter.format(Instant.parse(item.expiresAt))}", style = MaterialTheme.typography.bodySmall, color = Cedar.colors.warn)
        Text(
            text = when {
                item.isSection -> "Section, $count ${if (count == 1) "snippet" else "snippets"}. Deleted $time"
                item.isVersion -> "Replaced $time"
                else -> "From ${item.sectionName}. Deleted $time"
            },
            style = MaterialTheme.typography.bodySmall,
            color = Cedar.colors.ink3
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (item.isSection) item.snippets.joinToString("\n") { it.buttonName } else item.snippets.first().pasteValue,
            style = MonoSmall,
            color = Cedar.colors.ink2,
            maxLines = 8,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CedarOutlinedButton(text = "Delete Forever", enabled = enabled, onClick = onDelete, modifier = Modifier.weight(1f))
            CedarButton(text = "Restore", enabled = enabled, onClick = onRestore, modifier = Modifier.weight(1f))
        }
    }
}
