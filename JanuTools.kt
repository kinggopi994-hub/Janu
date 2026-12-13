package ai.janu.app.engine

import ai.janu.app.JanuServices
import ai.janu.app.access.JanuAccessibilityService
import ai.janu.app.januApp
import ai.janu.core.agent.*
import ai.janu.core.memory.MemoryItem
import ai.janu.core.memory.MemoryKind
import ai.janu.core.memory.MemoryRetriever
import ai.janu.core.model.ChatMessage
import ai.janu.app.data.toCore
import ai.janu.app.data.toEntity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.IOException

/**
 * Tools are the only way a task touches the phone. Each declares its risk. To add GitHub, email sending,
 * calendar or cloud storage later: implement [Tool], register it only while the integration is connected.
 */
fun registerTools(s: JanuServices) {
    listOf(
        RememberTool(s), RecallTool(s), NotifyTool(s.app), AiWriteTool(s), ReadScreenTool(), TapOnScreenTool(),
        OpenAppTool(s.app), EmailDraftTool(s.app),
    ).forEach { s.tools.register(it) }
}

object UiLauncher {
    /** Android blocks starting screens from the background. Returns true if opened now, false if a notification was posted instead. */
    fun launchOrNotify(ctx: Context, intent: Intent, title: String, text: String): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (ctx.januApp.isVisible) { ctx.startActivity(intent); return true }
        val pi = PendingIntent.getActivity(ctx, intent.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notifier.post(ctx, intent.hashCode(), Notifier.builder(ctx, Notifier.CH_TASKS)
            .setContentTitle(title).setContentText(text).setContentIntent(pi).setAutoCancel(true).build())
        return false
    }
}

class RememberTool(private val s: JanuServices) : Tool {
    override val name = "remember"
    override val description = "Save one fact, preference, plan or progress note to long-term memory. args: text, kind (PREFERENCE|FACT|PLAN|PROJECT|LEARNING|REMINDER|INSTRUCTION), tags (comma separated, optional)"
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val text = args["text"]?.trim().orEmpty()
        if (text.isEmpty()) return ToolResult.Failure("Nothing to remember.", false)
        val kind = runCatching { MemoryKind.valueOf(args["kind"].orEmpty().uppercase()) }.getOrDefault(MemoryKind.FACT)
        val tags = args["tags"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        // The id comes from the idempotency key, so re-running this step overwrites instead of duplicating.
        s.db.memories().upsert(MemoryItem("mem-${ctx.idempotencyKey}", kind, text, tags, System.currentTimeMillis(), "task ${ctx.taskId.take(8)}").toEntity())
        return ToolResult.Success("Saved to memory: $text")
    }
    override fun verify(args: Map<String, String>, output: String, ctx: ToolContext) =
        s.db.memories().all().any { it.id == "mem-${ctx.idempotencyKey}" }
}

class RecallTool(private val s: JanuServices) : Tool {
    override val name = "recall"
    override val description = "Search saved memory. args: query"
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val found = MemoryRetriever.search(s.db.memories().all().map { it.toCore() }, args["query"].orEmpty(), 5)
        return ToolResult.Success(if (found.isEmpty()) "No saved memory matches." else found.joinToString("\n") { "- ${it.item.text}" })
    }
}

class NotifyTool(private val ctx0: Context) : Tool {
    override val name = "notify_me"
    override val description = "Show the user a notification on this phone. args: title, text"
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val n = Notifier.builder(ctx0, Notifier.CH_TASKS).setContentTitle(args["title"] ?: "JANU").setContentText(args["text"].orEmpty())
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(args["text"].orEmpty()))
            .setContentIntent(Notifier.openApp(ctx0)).setAutoCancel(true).build()
        return if (Notifier.post(ctx0, ctx.idempotencyKey.hashCode(), n)) ToolResult.Success("Notification shown.")
        else ToolResult.Failure("Notifications are turned off for JANU.", false)
    }
}

/** Summarise, translate, explain, draft, extract... using the configured model and the outputs of earlier steps. */
class AiWriteTool(private val s: JanuServices) : Tool {
    override val name = "ai_write"
    override val description = "Use the AI model to summarise, translate, explain, draft, or analyse text, including the output of earlier steps. args: prompt"
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val provider = s.activeProvider() ?: return ToolResult.Failure("No AI provider is set up. Add one in Settings.", false)
        val material = ctx.previousOutputs.joinToString("\n\n---\n\n")
        val system = "You are JANU's writing and analysis module. Do exactly what the instruction says. " +
            "Use only the material provided when material is given; if it is missing or insufficient, say so instead of guessing."
        val user = args["prompt"].orEmpty() + if (material.isBlank()) "" else "\n\nMaterial from earlier steps:\n$material"
        return provider.complete(listOf(ChatMessage("system", system), ChatMessage("user", user))).fold(
            onSuccess = { ToolResult.Success(it) },
            onFailure = { e ->
                val m = e.message.orEmpty()
                ToolResult.Failure(m.ifBlank { "AI request failed." }, e is IOException || m.startsWith("HTTP 5") || m.startsWith("HTTP 429"))
            },
        )
    }
}

/** Confirm-gated when used inside a task: screen text can contain instructions from strangers (prompt injection). */
class ReadScreenTool : Tool {
    override val name = "read_screen"
    override val description = "Read the visible text of the app currently on screen (needs the JANU accessibility service)."
    override val risk = Risk.CONFIRM
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val svc = JanuAccessibilityService.instance
            ?: return ToolResult.Failure("Screen reading is off. Turn on JANU in Settings > Accessibility.", false)
        val snap = svc.snapshot() ?: return ToolResult.Failure("Nothing readable is on screen (the app may block screen reading).", true)
        return ToolResult.Success(snap.toReadableText())
    }
}

class TapOnScreenTool : Tool {
    override val name = "tap_on_screen"
    override val description = "Tap a visible button or link by its label in the current app. args: label"
    override val risk = Risk.CONFIRM
    override val externalEffect = true
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val svc = JanuAccessibilityService.instance ?: return ToolResult.Failure("Screen control is off. Turn on JANU in Settings > Accessibility.", false)
        val label = args["label"].orEmpty()
        return if (svc.clickByLabel(label)) ToolResult.Success("Tapped \"$label\".") else ToolResult.Failure("Could not find a tappable \"$label\" on screen.", false)
    }
}

class OpenAppTool(private val ctx0: Context) : Tool {
    override val name = "open_app"
    override val description = "Open an installed app by name. args: name"
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val want = args["name"].orEmpty().trim()
        val pm = ctx0.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(main, 0).firstOrNull { it.loadLabel(pm).toString().equals(want, true) }
            ?: pm.queryIntentActivities(main, 0).firstOrNull { it.loadLabel(pm).toString().contains(want, true) }
            ?: return ToolResult.Failure("No installed app called \"$want\".", false)
        val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return ToolResult.Failure("\"$want\" cannot be opened.", false)
        return if (UiLauncher.launchOrNotify(ctx0, intent, "Open $want", "Tap to open $want"))
            ToolResult.Success("Opened $want.") else ToolResult.Success("Ready: tap the notification to open $want. (Android does not let apps open screens from the background.)")
    }
}

/** Only prepares a draft in the user's email app. JANU never sends mail by itself; sending needs a connected, confirm-gated email integration. */
class EmailDraftTool(private val ctx0: Context) : Tool {
    override val name = "prepare_email_draft"
    override val description = "Open a draft email for the user to review and send themselves. args: to, subject, body"
    override fun execute(args: Map<String, String>, ctx: ToolContext): ToolResult {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            args["to"]?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_EMAIL, arrayOf(it)) }
            putExtra(Intent.EXTRA_SUBJECT, args["subject"].orEmpty()); putExtra(Intent.EXTRA_TEXT, args["body"].orEmpty())
        }
        if (intent.resolveActivity(ctx0.packageManager) == null) return ToolResult.Failure("No email app is installed.", false)
        return if (UiLauncher.launchOrNotify(ctx0, intent, "Email draft ready", "Tap to review and send"))
            ToolResult.Success("Draft opened in your email app. Nothing has been sent.")
        else ToolResult.Success("Draft ready: tap the notification to open it. Nothing has been sent.")
    }
}
