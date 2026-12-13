package ai.janu.app.engine

import ai.janu.app.R
import ai.janu.app.ui.MainActivity
import ai.janu.core.agent.AgentTask
import ai.janu.core.agent.TaskStatus
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.UUID

object Notifier {
    const val CH_TASKS = "tasks"
    const val CH_VOICE = "voice"
    const val CH_WORK = "work"
    const val ID_VOICE = 4101
    const val ID_WORK = 4102

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_TASKS, "Task updates", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_VOICE, "Hands-free listening", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_WORK, "Background work", NotificationManager.IMPORTANCE_LOW))
    }

    private fun canPost(ctx: Context) =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun openApp(ctx: Context, tab: String? = null): PendingIntent =
        PendingIntent.getActivity(
            ctx, tab.hashCode(), Intent(ctx, MainActivity::class.java).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Text is hidden on the lock screen (VISIBILITY_PRIVATE). */
    fun taskUpdate(ctx: Context, t: AgentTask) {
        val (title, text) = when (t.status) {
            TaskStatus.COMPLETED -> "Done: ${t.title}" to (t.result?.take(140) ?: "Finished.")
            TaskStatus.FAILED -> "Could not finish: ${t.title}" to (t.statusReason ?: "Something went wrong.")
            TaskStatus.AWAITING_CONFIRMATION -> "Needs your OK: ${t.title}" to "Open JANU to review the action."
            TaskStatus.NEEDS_REVIEW -> "Please check: ${t.title}" to (t.statusReason ?: "")
            else -> return
        }
        post(ctx, t.id.hashCode(), builder(ctx, CH_TASKS).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(ctx, "workspace")).setAutoCancel(true).build())
    }

    fun workerNotification(ctx: Context, workId: UUID, cancel: PendingIntent): Notification =
        builder(ctx, CH_WORK).setContentTitle("JANU is working on your tasks")
            .setContentText("Tap to see progress. You can stop it any time.")
            .setOngoing(true).setContentIntent(openApp(ctx, "workspace"))
            .addAction(0, "Stop", cancel).build()

    /** Returns false if the notification could not be shown (permission off). Tools use this to avoid claiming success. */
    fun post(ctx: Context, id: Int, n: Notification): Boolean {
        if (!canPost(ctx)) return false
        return try { NotificationManagerCompat.from(ctx).notify(id, n); true } catch (_: SecurityException) { false }
    }

    fun builder(ctx: Context, channel: String) = NotificationCompat.Builder(ctx, channel)
        .setSmallIcon(R.drawable.ic_stat_janu).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
}
