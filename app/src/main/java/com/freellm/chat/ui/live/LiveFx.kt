package com.freellm.chat.ui.live

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.freellm.chat.ui.Accent
import com.freellm.chat.ui.AppSpark
import com.freellm.chat.ui.LiveColors
import com.freellm.chat.ui.Motion
import com.freellm.chat.ui.fxOn
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val LiveViolet = Color(0xFF7A5CFF)

private fun stateColor(state: LiveState): Color = when (state) {
    LiveState.Thinking -> LiveColors.Thinking
    LiveState.Speaking -> LiveColors.Speaking
    else -> LiveColors.Listening
}

@Composable
fun LiveBackdrop(state: LiveState, level: Float, modifier: Modifier = Modifier) {
    val base by animateColorAsState(stateColor(state), tween(Motion.Slow), label = "backdropColor")
    val lvl by animateFloatAsState(
        level.coerceIn(0f, 1f),
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "backdropLevel"
    )
    val t = rememberInfiniteTransition(label = "backdrop")
    val drift = t.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(7000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "backdropDrift"
    )
    val pulse = t.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "backdropPulse"
    )
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val intensity = when (state) {
            LiveState.Listening -> 0.35f + 0.55f * lvl
            LiveState.Thinking -> 0.40f + 0.15f * pulse.value
            LiveState.Speaking -> 0.50f + 0.25f * pulse.value
            LiveState.Idle -> 0.2f
        }
        val lift = h * (0.04f * lvl + (if (state == LiveState.Speaking) 0.03f * pulse.value else 0f))
        val blobs = listOf(
            Triple(Offset(w * (0.2f + 0.3f * drift.value), h * 1.02f - lift), base, 0.95f),
            Triple(Offset(w * (0.8f - 0.3f * drift.value), h * 1.0f - lift), LiveViolet, 0.9f),
            Triple(Offset(w * 0.5f, h * 1.04f - lift), AppSpark, 0.8f)
        )
        for ((c, col, scale) in blobs) {
            val r = w * scale
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(col.copy(alpha = intensity * 0.55f), Color.Transparent),
                    center = c,
                    radius = r
                ),
                radius = r,
                center = c
            )
        }
    }
}

@Composable
fun LayeredOrb(state: LiveState, level: Float, modifier: Modifier = Modifier, size: Dp = 260.dp) {
    val base by animateColorAsState(stateColor(state), tween(Motion.Slow), label = "lorbColor")
    val lvl by animateFloatAsState(
        level.coerceIn(0f, 1f),
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "lorbLevel"
    )
    val t = rememberInfiniteTransition(label = "lorb")
    val spin = t.animateFloat(
        0f, 360f,
        infiniteRepeatable(tween(if (state == LiveState.Thinking) 3000 else 9000, easing = LinearEasing)),
        label = "lorbSpin"
    )
    val breath = t.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "lorbBreath"
    )
    val wave = t.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(2100, easing = LinearEasing)),
        label = "lorbWave"
    )
    Canvas(modifier.size(size)) {
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val radius = this.size.minDimension / 2f
        val core = radius * 0.40f
        val grow = when (state) {
            LiveState.Listening -> 1f + 0.35f * lvl
            LiveState.Speaking -> 1f + 0.12f * breath.value
            LiveState.Thinking -> 0.92f + 0.06f * breath.value
            LiveState.Idle -> 0.9f
        }
        drawCircle(
            brush = Brush.radialGradient(listOf(base.copy(alpha = 0.5f), Color.Transparent), center = c, radius = radius * 1.05f),
            radius = radius * 1.05f,
            center = c
        )
        val orbit = core * (0.30f + (if (state == LiveState.Thinking) 0.35f else 0.25f * lvl))
        val colors = listOf(base, LiveViolet, AppSpark)
        for (i in 0..2) {
            val a = Math.toRadians((spin.value + i * 120f).toDouble())
            val p = Offset(c.x + (cos(a) * orbit).toFloat(), c.y + (sin(a) * orbit).toFloat())
            val r = core * grow
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(colors[i].copy(alpha = 0.9f), colors[i].copy(alpha = 0.55f), Color.Transparent),
                    center = p,
                    radius = r
                ),
                radius = r,
                center = p
            )
        }
        val hl = Offset(c.x - core * 0.25f, c.y - core * 0.3f)
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.55f), Color.Transparent),
                center = hl,
                radius = core * 0.7f
            ),
            radius = core * 0.7f,
            center = hl
        )
        when (state) {
            LiveState.Thinking -> {
                rotate(spin.value * 1.4f, c) {
                    drawCircle(
                        brush = Brush.sweepGradient(listOf(Color.Transparent, Accent.copy(alpha = 0.9f), Color.Transparent), c),
                        radius = core * 1.75f,
                        center = c,
                        style = Stroke(width = 4.dp.toPx())
                    )
                }
            }
            LiveState.Speaking -> {
                for (k in 0..2) {
                    val q = (wave.value + k / 3f) % 1f
                    drawCircle(
                        color = base.copy(alpha = (1f - q) * 0.45f),
                        radius = core * grow * (1f + 0.9f * q),
                        center = c,
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }
            }
            LiveState.Listening -> {
                if (lvl > 0.2f) {
                    for (k in 0..1) {
                        val q = (wave.value + k * 0.5f) % 1f
                        drawCircle(
                            color = base.copy(alpha = (1f - q) * lvl * 0.6f),
                            radius = core * grow * (1f + 0.7f * q),
                            center = c,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
            }
            LiveState.Idle -> Unit
        }
    }
}

@Composable
fun LiveWords(text: String, perWordMs: Int, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val fx = fxOn()
    val words = remember(text) { text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } }
    val shown = remember { Animatable(0f) }
    var prev by remember { mutableStateOf("") }
    LaunchedEffect(text) {
        val grew = prev.isNotEmpty() && text.startsWith(prev.trimEnd())
        prev = text
        val target = words.size.toFloat()
        if (!fx) {
            shown.snapTo(target)
        } else {
            if (!grew) shown.snapTo(0f)
            if (target > shown.value) {
                val ms = ((target - shown.value) * perWordMs).toInt().coerceAtLeast(1)
                shown.animateTo(target, tween(ms, easing = LinearEasing))
            }
        }
    }
    val v = shown.value
    val annotated = buildAnnotatedString {
        words.forEachIndexed { i, w ->
            if (i > 0) append(' ')
            val a = (v - i).coerceIn(0f, 1f)
            withStyle(SpanStyle(color = color.copy(alpha = color.alpha * a))) { append(w) }
        }
    }
    Text(
        annotated,
        modifier,
        style = style.copy(textAlign = TextAlign.Center, textDirection = TextDirection.Content),
        maxLines = 5
    )
}
