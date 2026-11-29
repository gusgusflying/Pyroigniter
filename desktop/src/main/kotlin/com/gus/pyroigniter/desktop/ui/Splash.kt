package com.gus.pyroigniter.desktop.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val SplashBg = Color(0xFF101214)
private val Burst = listOf(Color(0xFFFFF59D), Color(0xFFFFB300), Color(0xFFFF5722), Color(0xFFE53935))
private val Spark = Color(0xFFFFCA28)
private val Core = Color(0xFFFFE082)
private val Flame = Color(0xFFFF7A1A)

/**
 * Start-up splash: the PyroIgniter firework burst goes off, then the name fades in. Nothing else.
 * Same animation in the desktop and phone apps. Click / tap to skip.
 */
@Composable
fun SplashScreen(holdMs: Int = 1500, onDone: () -> Unit) {
    val t = remember { Animatable(0f) }          // 0..1 over the burst
    val name = remember { Animatable(0f) }
    val out = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.coroutineScope {
            launch { t.animateTo(1f, tween(1000, easing = LinearEasing)) }
            launch { kotlinx.coroutines.delay(450); name.animateTo(1f, tween(450, easing = FastOutSlowInEasing)) }
        }
        kotlinx.coroutines.delay((holdMs - 1000L).coerceAtLeast(0))
        out.animateTo(0f, tween(250))
        onDone()
    }
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(SplashBg).alpha(out.value)
            .clickable(remember { MutableInteractionSource() }, indication = null) { onDone() },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(160.dp)) { drawBurst(t.value) }
            Spacer(Modifier.height(12.dp))
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = Color.White)) { append("Pyro") }
                withStyle(SpanStyle(color = Flame)) { append("Igniter") }
            }, fontSize = 34.sp, fontWeight = FontWeight.Bold,
               modifier = Modifier.alpha(name.value).padding(top = ((1f - name.value) * 10).dp))
        }
    }
}

private fun ease(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
private fun phase(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** The logo burst (same geometry as the app icon: 8 long rays, 8 short, 16 sparks, a hot core). */
internal fun DrawScope.drawBurst(t: Float) {
    val c = center
    val u = size.minDimension / 70f                       // icon units (the logo is 70 wide)
    val grad = Brush.radialGradient(Burst, center = c, radius = 30f * u)
    val rays = ease(phase(t, 0.10f, 0.55f))
    fun ray(angle: Double, tip: Float, base: Float, half: Float) {
        val dx = cos(angle).toFloat(); val dy = sin(angle).toFloat()
        val len = base + (tip - base) * rays
        val p = Path().apply {
            moveTo(c.x + dx * len * u, c.y + dy * len * u)
            lineTo(c.x + (dx * base - dy * half) * u, c.y + (dy * base + dx * half) * u)
            lineTo(c.x + (dx * base + dy * half) * u, c.y + (dy * base - dx * half) * u)
            close()
        }
        drawPath(p, grad)
    }
    if (rays > 0f) for (i in 0 until 8) {
        ray(-PI / 2 + i * PI / 4, 28f, 7.9f, 1.6f)
        ray(-PI / 2 + PI / 8 + i * PI / 4, 20f, 7.5f, 1.9f)
    }
    // sparks fly out, then twinkle
    val fly = ease(phase(t, 0.35f, 0.85f))
    if (fly > 0f) for (i in 0 until 16) {
        val a = -PI / 2 + i * PI / 8
        val big = i % 2 == 0
        val r = (if (big) 31.5f else 23.5f) * (0.55f + 0.45f * fly)
        val tw = if (t >= 0.85f) 0.85f + 0.15f * sin((t * 40 + i) .toDouble()).toFloat() else 1f
        drawCircle(Spark.copy(alpha = fly), radius = (if (big) 2.1f else 1.4f) * u * tw,
                   center = Offset(c.x + cos(a).toFloat() * r * u, c.y + sin(a).toFloat() * r * u))
    }
    // the core: a flash that settles
    val flash = phase(t, 0f, 0.30f)
    val core = if (flash < 1f) ease(flash) * 1.35f else 1.35f - 0.35f * ease(phase(t, 0.30f, 0.55f))
    val glow = ease(phase(t, 0f, 0.15f)) * (1f - phase(t, 0.25f, 0.75f))
    drawCircle(Brush.radialGradient(listOf(Core.copy(alpha = 0.45f * glow), Flame.copy(alpha = 0.18f * glow), Flame.copy(alpha = 0f)), c, 30f * u),
               radius = 30f * u, center = c)
    drawCircle(Core, radius = 9f * u * core, center = c)
    drawCircle(Color.White, radius = 4.8f * u * core, center = c)
}
