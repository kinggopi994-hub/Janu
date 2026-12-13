package ai.janu.app.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val startTab = intent?.getStringExtra("tab")
        setContent { JanuTheme { JanuRoot(startTab) } }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Talk("Talk", Icons.Outlined.ChatBubbleOutline),
    Workspace("Workspace", Icons.Outlined.Dashboard),
    Memory("Memory", Icons.Outlined.Psychology),
    Settings("Settings", Icons.Outlined.Tune),
}

@Composable
private fun JanuRoot(startTab: String?) {
    var tab by remember { mutableStateOf(if (startTab == "workspace") Tab.Workspace else Tab.Talk) }

    // Notifications are how finished tasks reach the user, so ask once, up front. The microphone is asked for only when hands-free is turned on.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.values().forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Janu.Cyan, selectedTextColor = Janu.Cyan,
                            indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.Talk -> ChatScreen()
                Tab.Workspace -> WorkspaceScreen()
                Tab.Memory -> MemoryScreen()
                Tab.Settings -> SettingsScreen()
            }
        }
    }
}
