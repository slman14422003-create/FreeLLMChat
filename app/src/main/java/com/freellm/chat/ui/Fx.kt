package com.freellm.chat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freellm.chat.R
import com.freellm.chat.data.Attachment
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

val LocalFx = staticCompositionLocalOf { true }

private val FxViolet = Color(0xFF7A5CFF)

val ThinkLabels = listOf(R.string.fx_think_1, R.string.fx_think_2, R.string.fx_think_3)
val ScanLabels = listOf(R.string.fx_scan_1, R.string.fx_scan_2, R.string.fx_scan_3)
private const val FADE_MS = 240L

@Composable
fun fxOn(): Boolean = LocalFx.current && !LocalReduceMotion.current

fun swapTransition(on: Boolean): AnimatedContentTransitionScope<String>.() -> ContentTransform = {
    if (on) {
        (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 2 }) togetherWith
            (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 2 })
    } else {
        EnterTransition.None togetherWith ExitTransition.None
    }
}

@Composable
fun SendBurstLayer(trigger: Int, modifier: Modifier = Modifier, endInset: Dp = 40.dp, bottomInset: Dp = 36.dp) {
    val on = fxOn()
    val p = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        if (trigger > 0 && on) {
            p.snapTo(0f)
            p.animateTo(1f, tween(720, easing = FastOutSlowInEasing))
        }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier) {
        val v = p.value
        if (v < 1f) {
            val c = Offset(if (rtl) endInset.toPx() else size.width - endInset.toPx(), size.height - bottomInset.toPx())
            for (k in 0..1) {
                val q = ((v - k * 0.12f) / (1f - k * 0.12f)).coerceIn(0f, 1f)
                if (q > 0f && q < 1f) {
                    val r = 20.dp.toPx() + q * (68.dp.toPx() + k * 22.dp.toPx())
                    drawCircle(
                        color = (if (k == 0) Accent else FxViolet).copy(alpha = (1f - q) * 0.75f),
                        radius = r,
                        center = c,
                        style = Stroke(width = 3.dp.toPx() * (1f - q) + 0.6.dp.toPx())
                    )
                }
            }
            val n = 16
            val e = 1f - (1f - v) * (1f - v)
            for (i in 0 until n) {
                val ang = i * (2.0 * PI / n) + (i % 3) * 0.17
                val speed = 34.dp.toPx() + ((i * 37) % 11) * 5.dp.toPx()
                val d = 18.dp.toPx() + speed * e
                val pos = Offset(c.x + (cos(ang) * d).toFloat(), c.y + (sin(ang) * d).toFloat())
                val col = when (i % 3) {
                    0 -> Accent
                    1 -> FxViolet
                    else -> AppSpark
                }
                drawCircle(
                    color = col.copy(alpha = (1f - v).coerceIn(0f, 1f)),
                    radius = 3.6.dp.toPx() * (1f - v * 0.7f),
                    center = pos
                )
            }
        }
    }
}

class FlyThumb(val a: Attachment, val start: Offset)

@Composable
fun FlyingThumbs(items: List<FlyThumb>, key: Int, modifier: Modifier = Modifier) {
    val on = fxOn()
    val p = remember { Animatable(1f) }
    LaunchedEffect(key) {
        if (key > 0 && on && items.isNotEmpty()) {
            p.snapTo(0f)
            p.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
        }
    }
    if (p.value < 1f) {
        BoxWithConstraints(modifier) {
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val d = LocalDensity.current.density
            val wPx = constraints.maxWidth.toFloat()
            val targetX = if (rtl) 24f * d else wPx - 72f * d
            val targetY = -230f * d
            items.forEachIndexed { i, f ->
                val lag = i * 0.1f
                Box(
                    Modifier
                        .offset {
                            val q = ((p.value - lag) / (1f - lag)).coerceIn(0f, 1f)
                            val e = 1f - (1f - q) * (1f - q) * (1f - q)
                            val x = f.start.x + (targetX - f.start.x) * e
                            val y = f.start.y + (targetY - f.start.y) * e - sin(q * PI).toFloat() * 26f * d
                            IntOffset(x.roundToInt(), y.roundToInt())
                        }
                        .graphicsLayer {
                            val q = ((p.value - lag) / (1f - lag)).coerceIn(0f, 1f)
                            val sc = 1f - 0.55f * q
                            scaleX = sc
                            scaleY = sc
                            alpha = 1f - q * q * q
                        }
                ) { AttachThumb(f.a, 84.dp, corner = Corners.md) }
            }
        }
    }
}

fun Modifier.thumbEnter(): Modifier = composed {
    val on = fxOn()
    val a = remember { Animatable(if (on) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (on) a.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 300f))
    }
    graphicsLayer {
        val v = a.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * 48.dp.toPx()
        val sc = 0.88f + 0.12f * v
        scaleX = sc
        scaleY = sc
    }
}

private class FadeSeg(val from: Int, val to: Int, val t0: Long)

@Composable
fun rememberFadeTail(text: AnnotatedString, active: Boolean, base: Color): AnnotatedString {
    val on = fxOn() && active
    val segs = remember { ArrayList<FadeSeg>() }
    var prev by remember { mutableIntStateOf(text.length) }
    var tick by remember { mutableLongStateOf(0L) }
    val len = text.length
    LaunchedEffect(len, on) {
        if (!on) {
            segs.clear()
            prev = len
        } else {
            val now = withFrameNanos { it / 1_000_000L }
            if (len > prev) segs.add(FadeSeg(prev, len, now))
            prev = len
            while (segs.isNotEmpty()) {
                val t = withFrameNanos { it / 1_000_000L }
                segs.removeAll { t - it.t0 >= FADE_MS }
                tick = t
            }
        }
    }
    val now = tick
    if (!on || segs.isEmpty()) return text
    return buildAnnotatedString {
        append(text)
        segs.forEach { s ->
            val a = ((now - s.t0) / FADE_MS.toFloat()).coerceIn(0f, 1f)
            val to = s.to.coerceAtMost(len)
            if (a < 1f && s.from < to) {
                addStyle(SpanStyle(color = base.copy(alpha = 0.12f + 0.88f * a)), s.from, to)
            }
        }
    }
}

private fun sparkle(c: Offset, r: Float): Path = Path().apply {
    val k = r * 0.18f
    moveTo(c.x, c.y - r)
    quadraticBezierTo(c.x + k, c.y - k, c.x + r, c.y)
    quadraticBezierTo(c.x + k, c.y + k, c.x, c.y + r)
    quadraticBezierTo(c.x - k, c.y + k, c.x - r, c.y)
    quadraticBezierTo(c.x - k, c.y - k, c.x, c.y - r)
    close()
}

@Composable
fun GlowStar(size: Dp, modifier: Modifier = Modifier, spinning: Boolean = false, halo: Float = 1.8f) {
    val t = rememberInfiniteTransition(label = "glowStar")
    val pulse = t.motionFloat(
        0.88f, 1.08f,
        infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "gsPulse"
    )
    val glow = t.motionFloat(
        0.25f, 0.7f,
        infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "gsGlow"
    )
    val rot = t.motionFloat(
        0f, 360f,
        infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "gsRot"
    )
    Canvas(modifier.size(size)) {
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val r = this.size.minDimension / 2f
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Accent.copy(alpha = glow.value), FxViolet.copy(alpha = glow.value * 0.35f), Color.Transparent),
                center = c,
                radius = r * halo
            ),
            radius = r * halo,
            center = c
        )
        rotate(if (spinning) rot.value else 0f, pivot = c) {
            scale(pulse.value, pivot = c) {
                drawPath(
                    sparkle(c, r * 0.86f),
                    Brush.linearGradient(listOf(Accent, FxViolet), start = Offset(c.x - r, c.y - r), end = Offset(c.x + r, c.y + r))
                )
            }
        }
    }
}

@Composable
fun rememberCycleLabel(ids: List<Int>, periodMs: Long = 2300L): String {
    var i by remember { mutableIntStateOf(0) }
    LaunchedEffect(ids) {
        while (true) {
            delay(periodMs)
            i = (i + 1) % ids.size
        }
    }
    return stringResource(ids[i % ids.size])
}

@Composable
fun ScanOverlay(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "scan")
    val y = t.motionFloat(
        0f, 1f,
        infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "scanY"
    )
    Canvas(modifier) {
        drawRect(Color.Black.copy(alpha = 0.18f))
        val yy = size.height * y.value
        val band = size.height * 0.24f
        drawRect(
            Brush.verticalGradient(
                listOf(Color.Transparent, Accent.copy(alpha = 0.45f), Color.Transparent),
                startY = yy - band,
                endY = yy + band
            )
        )
        drawLine(
            Brush.horizontalGradient(listOf(Color.Transparent, Accent, FxViolet, Color.Transparent)),
            Offset(0f, yy),
            Offset(size.width, yy),
            strokeWidth = 2.dp.toPx()
        )
    }
}

@Composable
fun GradientProgress(modifier: Modifier = Modifier, progress: Float? = null) {
    val cs = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "gp")
    val x = t.motionFloat(
        -0.4f, 1f,
        infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "gpX"
    )
    val track = cs.surfaceContainerHighest
    Canvas(modifier.height(4.dp)) {
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(track, cornerRadius = r)
        val brush = Brush.horizontalGradient(listOf(Accent, FxViolet))
        if (progress != null) {
            drawRoundRect(brush, size = Size(size.width * progress.coerceIn(0f, 1f), size.height), cornerRadius = r)
        } else {
            val left = size.width * x.value
            val l = left.coerceAtLeast(0f)
            val rr = (left + size.width * 0.4f).coerceAtMost(size.width)
            if (rr > l) drawRoundRect(brush, topLeft = Offset(l, 0f), size = Size(rr - l, size.height), cornerRadius = r)
        }
    }
}

fun Modifier.calmGradient(): Modifier = composed {
    val show = LocalFx.current
    val t = rememberInfiniteTransition(label = "calm")
    val p = t.motionFloat(
        0f, 1f,
        infiniteRepeatable(tween(9000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "calmP"
    )
    if (!show) {
        this
    } else {
        drawBehind {
            val w = size.width
            val h = size.height
            drawRect(Brush.verticalGradient(listOf(Accent.copy(alpha = 0.07f), Color.Transparent), endY = h * 0.65f))
            val c1 = Offset(w * (0.25f + 0.4f * p.value), h * 0.30f)
            drawCircle(
                brush = Brush.radialGradient(listOf(Accent.copy(alpha = 0.16f), Color.Transparent), center = c1, radius = w * 0.7f),
                radius = w * 0.7f,
                center = c1
            )
            val c2 = Offset(w * (0.75f - 0.4f * p.value), h * 0.55f)
            drawCircle(
                brush = Brush.radialGradient(listOf(FxViolet.copy(alpha = 0.12f), Color.Transparent), center = c2, radius = w * 0.6f),
                radius = w * 0.6f,
                center = c2
            )
        }
    }
}

@Composable
fun ModelChip(label: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val on = fxOn()
    Row(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(cs.surfaceContainerHighest)
            .bounceClick(onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(15.dp), tint = Accent)
        Spacer(Modifier.width(6.dp))
        AnimatedContent(targetState = label, transitionSpec = swapTransition(on), label = "chipLabel") { l ->
            Text(
                l,
                Modifier.widthIn(max = 150.dp),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(2.dp))
        Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
    }
}

@Composable
fun ModelPill(name: String) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Accent.copy(alpha = 0.10f))
            .padding(start = 3.dp, end = Spacing.sm, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(16.dp).background(AccentGradient, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(name.take(1).uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Spacer(Modifier.width(5.dp))
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SwitchChip(model: String, provider: String) {
    val cs = MaterialTheme.colorScheme
    val on = fxOn()
    val flash = remember { Animatable(0f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(model) {
        if (first) {
            first = false
        } else if (on) {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(900))
        }
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .drawBehind { drawRect(Accent.copy(alpha = 0.10f + 0.25f * flash.value)) }
            .padding(start = 3.dp, end = Spacing.sm, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(16.dp).background(AccentGradient, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(model.take(1).uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White)
        }
        Spacer(Modifier.width(5.dp))
        AnimatedContent(targetState = "$model · $provider", transitionSpec = swapTransition(on), label = "switchChip") { l ->
            Text(
                l,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

fun Modifier.textShimmer(): Modifier = composed {
    val t = rememberInfiniteTransition(label = "textShimmer")
    val x = t.motionFloat(
        -0.4f, 1.4f,
        infiniteRepeatable(tween(1700, easing = LinearEasing)),
        label = "textShimmerX"
    )
    val hi = MaterialTheme.colorScheme.onSurface
    graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val w = size.width
        drawRect(
            Brush.horizontalGradient(
                listOf(Color.Transparent, hi, Color.Transparent),
                startX = w * (x.value - 0.25f),
                endX = w * (x.value + 0.25f)
            ),
            blendMode = BlendMode.SrcAtop
        )
    }
}

@Composable
fun ActionPill(text: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Text(
        text,
        Modifier
            .clip(RoundedCornerShape(50))
            .background(cs.surfaceContainerHighest)
            .bounceClick(onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        color = cs.primary
    )
}

@Composable
fun StatusBlock(label: String, progress: Float?, indeterminate: Boolean, stalled: Boolean, onTryOther: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowStar(size = 16.dp, spinning = true, halo = 1.5f)
            Spacer(Modifier.width(10.dp))
            AnimatedContent(
                targetState = label,
                transitionSpec = swapTransition(true),
                modifier = Modifier.weight(1f, fill = false),
                label = "statusLabel"
            ) { l ->
                Text(
                    l,
                    Modifier.textShimmer(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (progress != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GradientProgress(Modifier.width(140.dp), progress)
                Spacer(Modifier.width(8.dp))
                Text(
                    (progress.coerceIn(0f, 1f) * 100).toInt().toString() + "%",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant
                )
            }
        } else if (indeterminate) {
            GradientProgress(Modifier.width(140.dp))
        }
        if (stalled) ActionPill(stringResource(R.string.chat_try_other), onTryOther)
    }
}
