package ai.janu.app.ui

import ai.janu.app.data.toCore
import ai.janu.app.services
import ai.janu.core.agent.*
import ai.janu.core.schedule.ScheduleRule
import ai.janu.core.schedule.ScheduledJob
import android.text.format.DateFormat
import android.text.format.DateUtils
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
import java.util.UUID

@Composable
fun WorkspaceScreen() {
    val s = LocalContext.current.services
    val tasksFlow = remember { s.db.tasks().observeAll() }
    val jobsFlow = remember { s.db.jobs().observeAll() }
    val tasks by tasksFlow.collectAsStateWithLifecycle(emptyList())
    val jobs by jobsFlow.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    fun io(block: () -> Unit) { scope.launch(Dispatchers.IO) { block() } }
    var addJob by remember { mutableStateOf(false) }

    val all = tasks.map { it.toCore() }
    val needsYou = all.filter { it.status == TaskStatus.AWAITING_CONFIRMATION || it.status == TaskStatus.NEEDS_REVIEW }
    val working = all.filter { it.status == TaskStatus.RUNNING || it.status == TaskStatus.PENDING || it.status == TaskStatus.PAUSED }
    val finished = all.filter { it.status.isTerminal }.take(30)
    val coreJobs = jobs.map { it.toCore() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("JANU WORKSPACE", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "${working.count { it.status == TaskStatus.RUNNING }} running · ${working.count { it.status == TaskStatus.PENDING }} waiting · ${needsYou.size} need you",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (working.any { it.status == TaskStatus.PENDING }) OutlinedButton(onClick = { s.engine.runNow() }) { Text("Run waiting tasks") }
                if (working.any { it.status == TaskStatus.RUNNING || it.status == TaskStatus.PENDING })
                    OutlinedButton(onClick = { s.engine.stopBackgroundWork() }) { Text("Stop background work") }
            }
        }
        if (all.isEmpty() && coreJobs.isEmpty()) item {
            Text(
                "Nothing here yet. Ask JANU for something that takes a few steps, like “summarise this and save the key points to memory”, and it will show up here with its progress.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 24.dp),
            )
        }
        if (needsYou.isNotEmpty()) { item { SectionTitle("Needs you") }; items(needsYou, key = { it.id }) { TaskCard(it, ::io) } }
        if (working.isNotEmpty()) { item { SectionTitle("In progress") }; items(working, key = { it.id }) { TaskCard(it, ::io) } }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Scheduled", Modifier.weight(1f))
                IconButton(onClick = { addJob = true }) { Icon(Icons.Outlined.Add, contentDescription = "Add scheduled task") }
            }
            if (coreJobs.isEmpty()) Text("Nothing scheduled. Checks run about every 15 minutes, so times are approximate.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(coreJobs, key = { it.id }) { JobRow(it, ::io) }

        if (finished.isNotEmpty()) { item { SectionTitle("History") }; items(finished, key = { it.id }) { TaskCard(it, ::io) } }
    }

    if (addJob) AddJobDialog(onDismiss = { addJob = false }) { title, goal, h, m ->
        addJob = false
        io { s.scheduler.add(ScheduledJob(UUID.randomUUID().toString(), title, goal, ScheduleRule.Daily(h, m), true, null)) }
    }
}

@Composable private fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(top = 8.dp))

@Composable
private fun TaskCard(t: AgentTask, io: (() -> Unit) -> Unit) {
    val s = LocalContext.current.services
    var open by remember { mutableStateOf(false) }
    val logsFlow = remember(t.id) { s.db.logs().observe(t.id) }
    val logs by logsFlow.collectAsStateWithLifecycle(emptyList())
    val statusColor = when (t.status) {
        TaskStatus.COMPLETED -> Janu.Ok
        TaskStatus.FAILED -> Janu.Alert
        TaskStatus.AWAITING_CONFIRMATION, TaskStatus.NEEDS_REVIEW -> Janu.Violet
        TaskStatus.RUNNING -> Janu.Cyan
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp, modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(label(t.status), style = MaterialTheme.typography.labelMedium, color = statusColor)
            }
            if (t.steps.isNotEmpty() && !t.status.isTerminal)
                LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth(), color = Janu.Cyan, trackColor = MaterialTheme.colorScheme.surfaceVariant)
            Text("Started ${stamp(t.createdAt)} · updated ${DateUtils.getRelativeTimeSpanString(t.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            (t.statusReason ?: t.result.takeIf { t.status == TaskStatus.COMPLETED })?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = if (open) Int.MAX_VALUE else 3)
            }

            if (open) {
                Text(t.goal, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                t.steps.forEachIndexed { i, r ->
                    Text("${mark(r.status)}  ${i + 1}. ${r.step.description}" + (r.error?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                }
                if (logs.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    logs.takeLast(12).forEach { Text("${stamp(it.at)}  ${it.message}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (t.status) {
                    TaskStatus.AWAITING_CONFIRMATION -> { Button(onClick = { io { s.engine.approve(t.id) } }) { Text("Approve") }; TextButton(onClick = { io { s.engine.cancel(t.id) } }) { Text("Cancel") } }
                    TaskStatus.NEEDS_REVIEW -> {
                        Button(onClick = { io { s.engine.resolveReview(t.id, ReviewResolution.MARK_DONE) } }) { Text("It did happen") }
                        OutlinedButton(onClick = { io { s.engine.resolveReview(t.id, ReviewResolution.RERUN) } }) { Text("Run it again") }
                        TextButton(onClick = { io { s.engine.cancel(t.id) } }) { Text("Cancel") }
                    }
                    TaskStatus.RUNNING, TaskStatus.PENDING -> { OutlinedButton(onClick = { io { s.engine.pause(t.id) } }) { Text("Pause") }; TextButton(onClick = { io { s.engine.cancel(t.id) } }) { Text("Cancel") } }
                    TaskStatus.PAUSED -> { Button(onClick = { io { s.engine.resume(t.id) } }) { Text("Resume") }; TextButton(onClick = { io { s.engine.cancel(t.id) } }) { Text("Cancel") } }
                    TaskStatus.FAILED -> if (t.steps.isNotEmpty()) OutlinedButton(onClick = { io { s.engine.retry(t.id) } }) { Text("Retry") }
                    else -> {}
                }
            }
        }
    }
}

@Composable
private fun JobRow(j: ScheduledJob, io: (() -> Unit) -> Unit) {
    val s = LocalContext.current.services
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(j.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    describe(j.rule) + (j.nextRunAt?.takeIf { j.enabled }?.let { " · next ${stamp(it)}" } ?: if (j.enabled) "" else " · paused"),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = j.enabled, onCheckedChange = { on -> io { if (on) s.scheduler.resume(j.id, System.currentTimeMillis()) else s.scheduler.pause(j.id) } })
            IconButton(onClick = { io { s.scheduler.cancel(j.id) } }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete scheduled task") }
        }
    }
}

@Composable
private fun AddJobDialog(onDismiss: () -> Unit, onAdd: (String, String, Int, Int) -> Unit) {
    var title by remember { mutableStateOf("") }
    var goal by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("07:30") }
    val parsed = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$").matchEntire(time.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repeat every day") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(goal, { goal = it }, label = { Text("What should JANU do?") }, minLines = 2)
                OutlinedTextField(time, { time = it }, label = { Text("Time (24-hour, HH:mm)") }, singleLine = true, isError = parsed == null)
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null && title.isNotBlank() && goal.isNotBlank(),
                onClick = { onAdd(title.trim(), goal.trim(), parsed!!.groupValues[1].toInt(), parsed.groupValues[2].toInt()) }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun label(s: TaskStatus) = when (s) {
    TaskStatus.PENDING -> "Waiting"; TaskStatus.RUNNING -> "Running"; TaskStatus.AWAITING_CONFIRMATION -> "Needs your OK"
    TaskStatus.PAUSED -> "Paused"; TaskStatus.NEEDS_REVIEW -> "Please check"; TaskStatus.COMPLETED -> "Done"
    TaskStatus.FAILED -> "Failed"; TaskStatus.CANCELLED -> "Cancelled"
}

private fun mark(s: StepStatus) = when (s) { StepStatus.COMPLETED -> "✓"; StepStatus.FAILED -> "✗"; StepStatus.STARTED -> "…"; StepStatus.PENDING -> "○" }

private fun describe(r: ScheduleRule) = when (r) {
    is ScheduleRule.Daily -> "Every day at %02d:%02d".format(r.hour, r.minute)
    is ScheduleRule.Weekly -> "Weekly at %02d:%02d".format(r.hour, r.minute)
    is ScheduleRule.EveryMinutes -> "Every ${r.minutes} min"
    is ScheduleRule.Once -> "Once"
}

private fun stamp(ms: Long): String =
    DateFormat.format(if (DateUtils.isToday(ms)) "HH:mm" else "d MMM HH:mm", ms).toString()
