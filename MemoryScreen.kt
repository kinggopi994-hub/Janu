package ai.janu.app.ui

import ai.janu.app.data.MemoryEntity
import ai.janu.app.services
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Everything JANU remembers, in plain sight: view, edit, add, export, delete. Nothing is stored that is not listed here. */
@Composable
fun MemoryScreen() {
    val ctx = LocalContext.current
    val s = ctx.services
    val itemsFlow = remember { s.db.memories().observeAll() }
    val items by itemsFlow.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<MemoryEntity?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    fun export() {
        val arr = JSONArray(items.map { JSONObject().put("id", it.id).put("kind", it.kind).put("text", it.text).put("tags", it.tags).put("createdAt", it.createdAt).put("source", it.source) })
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_TEXT, arr.toString(2)).putExtra(Intent.EXTRA_SUBJECT, "JANU memory export"), "Export memory"))
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Memory", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { adding = true }) { Icon(Icons.Outlined.Add, contentDescription = "Add memory") }
            }
            Text("${items.size} saved. This is everything JANU knows about you from past chats. It stays on this phone.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { export() }, enabled = items.isNotEmpty()) { Text("Export") }
                OutlinedButton(onClick = { confirmClear = true }, enabled = items.isNotEmpty()) { Text("Delete all") }
            }
        }
        if (items.isEmpty()) item {
            Text("Nothing saved yet. Say “remember that I prefer explanations in simple Telugu-English” and it will appear here.", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
        }
        items(items, key = { it.id }) { m ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable { editing = m }) {
                Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.text, style = MaterialTheme.typography.bodyLarge)
                        Text("${m.kind.lowercase()} · ${m.source} · ${DateFormat.format("d MMM yyyy", m.createdAt)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { scope.launch(Dispatchers.IO) { s.db.memories().delete(m.id) } }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete this memory") }
                }
            }
        }
    }

    if (adding || editing != null) {
        var text by remember(editing) { mutableStateOf(editing?.text.orEmpty()) }
        val close = { adding = false; editing = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (editing == null) "Add a memory" else "Edit memory") },
            text = { OutlinedTextField(text, { text = it }, minLines = 3, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    val e = editing
                    val saved = e?.copy(text = text.trim()) ?: MemoryEntity(UUID.randomUUID().toString(), "FACT", text.trim(), "", System.currentTimeMillis(), "you added")
                    scope.launch(Dispatchers.IO) { s.db.memories().upsert(saved) }
                    close()
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Delete all ${items.size} memories?") },
        text = { Text("JANU will forget everything saved here. This cannot be undone. Export first if you want a copy.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch(Dispatchers.IO) { s.db.memories().clear() } }) { Text("Delete all") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Keep") } },
    )
}
