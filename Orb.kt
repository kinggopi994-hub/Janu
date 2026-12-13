package ai.janu.app.ui

import ai.janu.app.voice.VoiceState
import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext

/**
 * Abstract signal rings. Three arcs and two radial gradients: cheap to draw, no bitmaps, so it stays smooth on modest phones.
 * [level] is the real microphone level while listening. Honors the system "remove animations" setting.
 */
@Composable
fun Orb(mode: VoiceState.Mode, level: Float, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val animated = remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }

    val spin = rememberInfiniteTransition(label = "orb").animateFloat(
        0f, 360f, infiniteRepeatable(tween(16_000, easing = LinearEasing)), label = "spin",
    )
    val energy by animateFloatAsState(
        when (mode) {
            VoiceState.Mode.LISTENING -> 0.35f + 0.65f * level
            VoiceState.Mode.THINKING -> 0.65f
            VoiceState.Mode.SPEAKING -> 0.55f
            VoiceState.Mode.IDLE -> 0.2f
            else -> 0.08f
        },
        animationSpec = tween(350), label = "energy",
    )
    val tint = when (mode) {
        VoiceState.Mode.LISTENING -> Janu.Cyan
        VoiceState.Mode.SPEAKING -> Janu.Azure
        else -> Janu.Violet
    }

    Canvas(modifier.aspectRatio(1f)) {
        val c = center
        val r = size.minDimension / 2f
        val e = energy
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.18f + 0.30f * e), Color.Transparent), c, r), r)
        val coreR = r * (0.18f + 0.10f * e)
        drawCircle(Brush.radialGradient(listOf(Janu.Cyan.copy(alpha = 0.95f), Janu.Azure.copy(alpha = 0.55f), Color.Transparent), c, coreR * 1.6f), coreR * 1.6f)

        val rings = listOf(
            Triple(0.46f, 1, Janu.Violet), Triple(0.62f, -2, Janu.Azure), Triple(0.78f, 3, Janu.Cyan),
        )
        rings.forEachIndexed { i, (frac, speed, color) ->
            val rr = r * frac * (1f + 0.035f * e)
            val angle = if (animated) spin.value * speed else i * 40f
            rotate(angle, c) {
                drawArc(
                    color.copy(alpha = 0.45f + 0.5f * e), startAngle = i * 70f, sweepAngle = 150f + 50f * e, useCenter = false,
                    topLeft = Offset(c.x - rr, c.y - rr), size = Size(rr * 2, rr * 2),
                    style = Stroke(width = (2.5f + 2f * e) * (r / 150f).coerceAtLeast(0.6f), cap = StrokeCap.Round),
                )
            }
        }
    }
}
