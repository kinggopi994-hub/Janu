package ai.janu.app.ui

import ai.janu.app.data.MessageEntity
import ai.janu.app.engine.JanuSettings
import ai.janu.app.services
import ai.janu.app.voice.VoiceListenService
import ai.janu.app.voice.VoiceState
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun ChatScreen() {
    val ctx = LocalContext.current
    val s = ctx.services
    val messagesFlow = remember { s.db.messages().observeAll() }
    val messages by messagesFlow.collectAsStateWithLifecycle(emptyList())
    val voiceMode by VoiceState.mode.collectAsStateWithLifecycle()
    val level by VoiceState.level.collectAsStateWithLifecycle()
    val settings by s.settings.flow.collectAsStateWithLifecycle(JanuSettings())
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val handsFree = voiceMode != VoiceState.Mode.OFF

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) VoiceListenService.start(ctx)
    }

    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex) }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || busy) return
        input = ""; busy = true
        // appScope, not the composition: the reply must still be saved if the user switches tabs.
        s.appScope.launch(Dispatchers.IO) { try { s.assistant.respond(text, voice = false) } finally { busy = false } }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("JANU", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text(if (handsFree) "Listening for “Hey Janu”" else "Hands-free off", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = handsFree,
                onCheckedChange = { on ->
                    if (!on) VoiceListenService.stop(ctx)
                    else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) VoiceListenService.start(ctx)
                    else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                },
                colors = SwitchDefaults.colors(checkedTrackColor = Janu.Violet, checkedThumbColor = Janu.Cyan),
            )
        }

        if (messages.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Orb(if (busy) VoiceState.Mode.THINKING else voiceMode, level, Modifier.fillMaxWidth(0.7f))
                Spacer(Modifier.height(28.dp))
                Text("Say “Hey Janu” or type below.", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (settings.model.isBlank()) "First, add an AI provider in Settings." else "Ask in Telugu, English or both.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
        } else {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Orb(if (busy) VoiceState.Mode.THINKING else voiceMode, level, Modifier.width(44.dp))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(messages, key = { it.id }) { Message(it) }
            }
        }

        OutlinedTextField(
            value = input, onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            placeholder = { Text("Message JANU") },
            shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            maxLines = 5,
            trailingIcon = {
                IconButton(onClick = { send() }, enabled = input.isNotBlank() && !busy) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send", tint = if (input.isNotBlank()) Janu.Cyan else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
}

@Composable
private fun Message(m: MessageEntity) {
    if (m.role == "user") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Surface(shape = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.widthIn(max = 300.dp)) {
                Text(m.text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(Brush.verticalGradient(listOf(Janu.Violet, Janu.Cyan))))
            Spacer(Modifier.width(12.dp))
            Text(m.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        }
    }
}
