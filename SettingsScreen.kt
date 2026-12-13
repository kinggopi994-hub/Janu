package ai.janu.app.ui

import ai.janu.app.access.JanuAccessibilityService
import ai.janu.app.engine.JanuSettings
import ai.janu.app.engine.SecretStore
import ai.janu.app.services
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val s = ctx.services
    val st by s.settings.flow.collectAsStateWithLifecycle(JanuSettings())
    val scope = rememberCoroutineScope()

    var baseUrl by remember(st.baseUrl) { mutableStateOf(st.baseUrl) }
    var model by remember(st.model) { mutableStateOf(st.model) }
    var key by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(s.secrets.has(SecretStore.PROVIDER_KEY)) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        Group("AI provider") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(st.provider == "openai", { scope.launch { s.settings.update(provider = "openai") } }, label = { Text("OpenAI-compatible") })
                FilterChip(st.provider == "anthropic", { scope.launch { s.settings.update(provider = "anthropic") } }, label = { Text("Anthropic") })
            }
            if (st.provider == "openai") OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(model, { model = it }, label = { Text(if (st.provider == "anthropic") "Model (blank = default)" else "Model name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                key, { key = it }, label = { Text(if (hasKey) "API key saved. Enter a new one to replace it" else "API key") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        s.settings.update(baseUrl = baseUrl.trim(), model = model.trim())
                        if (key.isNotBlank()) { s.secrets.put(SecretStore.PROVIDER_KEY, key.trim()); hasKey = true; key = "" }
                    }
                }) { Text("Save") }
                if (hasKey) OutlinedButton(onClick = { s.secrets.remove(SecretStore.PROVIDER_KEY); hasKey = false }) { Text("Remove key") }
            }
            Hint("The key is encrypted with the Android Keystore and only ever sent to the provider you chose, over HTTPS.")
        }

        Group("Autonomy") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ask before every step", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(st.confirmEveryStep, { scope.launch { s.settings.update(confirmEveryStep = it) } })
            }
            Hint("Sending, sharing, deleting, publishing, buying and tapping inside other apps always ask first, whatever this is set to.")
        }

        Group("Screen reading") {
            val on = JanuAccessibilityService.instance != null
            Text(if (on) "On. JANU reads the screen only when you ask." else "Off.", style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text("Open accessibility settings") }
            Hint("Android makes you enable this yourself. JANU never reads password fields, never stores what it reads, and cannot see apps that block screen reading.")
        }

        Group("Background work") {
            OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }) { Text("Notification settings") }
            OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Battery optimisation") }
            Hint("Some phone makers stop background apps aggressively. If tasks stall with the screen off, set JANU to “Unrestricted” here. See dontkillmyapp.com for your brand.")
        }

        Group("Appearance") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "System", "dark" to "Dark", "light" to "Light").forEach { (v, l) ->
                    FilterChip(st.theme == v, { scope.launch { s.settings.update(theme = v) } }, label = { Text(l) })
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Janu.Cyan)
        content()
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
