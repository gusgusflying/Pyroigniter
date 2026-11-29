package com.gus.pyroigniter.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gus.pyroigniter.show.Effect
import com.gus.pyroigniter.show.EffectType
import com.gus.pyroigniter.show.Show
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val Palette = listOf(
    Color(0xFFFF5252), Color(0xFFFFD740), Color(0xFF69F0AE), Color(0xFF40C4FF), Color(0xFFE040FB),
    Color(0xFFFFFFFF), Color(0xFFFFAB40), Color(0xFFB2FF59),
)

/**
 * A rough picture of what the sky looks like at [t] (show clock), to sanity-check the
 * pacing. Purely visual: nothing here talks to a firing box.
 */
@Composable
fun SkyPreview(show: Show, t: Double, modifier: Modifier = Modifier) {
    Box(modifier) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF050814), Color(0xFF0D1730), Color(0xFF1A1F2E))))
            val ground = size.height - 8f
            drawRect(Color(0xFF0A0C0E), Offset(0f, ground), Size(size.width, 8f))
            val order = show.effects.sortedBy { it.effectTimeS }
            val lay = show.layout
            order.forEachIndexed { i, e ->
                val age = t - e.effectTimeS
                if (age < -0.6 || age > e.durationS + 2.5) return@forEachIndexed
                val x = lay.effects[e.id]?.let { (it.x / lay.widthM).toFloat() * size.width }
                    ?: (size.width * (i + 1) / (order.size + 1))
                drawEffect(e, age, x, ground)
            }
        }
        Text("Preview only. Nothing is sent to any box.", color = Muted, fontSize = 10.sp,
             modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

private fun seed(e: Effect, k: Int) = (e.id.hashCode() * 31 + k * 7919)
private fun rnd(e: Effect, k: Int, salt: Int): Float {
    var x = seed(e, k) xor (salt * 0x45d9f3b)
    x = ((x ushr 16) xor x) * 0x45d9f3b; x = ((x ushr 16) xor x) * 0x45d9f3b; x = (x ushr 16) xor x
    return (x and 0xFFFF) / 65535f
}

private fun DrawScope.burst(cx: Float, cy: Float, age: Float, radius: Float, color: Color, n: Int = 28, life: Float = 1.6f) {
    if (age < 0 || age > life) return
    val p = age / life
    val r = radius * (1 - (1 - p) * (1 - p))
    val alpha = (1 - p).coerceIn(0f, 1f)
    for (j in 0 until n) {
        val a = 2 * PI * j / n
        val px = cx + (cos(a) * r).toFloat()
        val py = cy + (sin(a) * r).toFloat() + 40f * age * age
        drawCircle(color.copy(alpha = alpha), 2.2f, Offset(px, py))
        drawCircle(color.copy(alpha = alpha * 0.25f), 5f, Offset(px, py))
    }
}

private fun DrawScope.drawEffect(e: Effect, age: Double, x: Float, ground: Float) {
    val h = size.height
    val end = e.durationS
    val a = age.toFloat()
    val col = Palette[(e.id.hashCode() and 0x7fffffff) % Palette.size]
    when (e.type) {
        EffectType.SHELL -> {
            // the burst happens at the effect time; the shell rises just before it
            if (a < 0) { val p = (a + 0.6f) / 0.6f; drawCircle(Amber, 2.5f, Offset(x, ground - p * h * 0.7f)) }
            else burst(x, h * 0.3f, a, h * 0.32f, col, n = 40, life = 2.2f)
        }
        EffectType.CAKE -> {
            if (a < 0) return
            var k = 0; var st = 0f
            while (st <= min(a, end.toFloat())) {
                val shotAge = a - st
                val dx = (rnd(e, k, 1) - 0.5f) * 80f
                val top = h * (0.25f + rnd(e, k, 2) * 0.3f)
                val c = Palette[(rnd(e, k, 3) * Palette.size).toInt().coerceIn(0, Palette.lastIndex)]
                if (shotAge < 0.35f) drawCircle(Color.White.copy(alpha = 0.9f), 2f, Offset(x + dx * shotAge / 0.35f, ground - (ground - top) * shotAge / 0.35f))
                else burst(x + dx, top, shotAge - 0.35f, h * 0.15f, c, n = 18, life = 1.2f)
                st += 0.45f + rnd(e, k, 4) * 0.25f; k++
            }
        }
        EffectType.FOUNTAIN -> {
            if (a < 0 || a > end) return
            val fade = min(1f, ((end - a) / 1.0).toFloat().coerceAtLeast(0f))
            for (j in 0 until 60) {
                val ph = ((a * 2.2f + rnd(e, j, 5)) % 1f)
                val ang = (rnd(e, j, 6) - 0.5f) * 0.6f
                val v = h * 0.42f
                val px = x + sin(ang) * v * ph
                val py = ground - cos(ang) * v * ph + 0.5f * h * 0.5f * ph * ph
                drawCircle(Color(0xFFFFE082).copy(alpha = (1 - ph) * fade), 1.8f, Offset(px, py))
            }
        }
        EffectType.MINE -> {
            if (a < 0 || a > 1.4f) return
            val p = a / 1.4f
            for (j in 0 until 30) {
                val ang = (rnd(e, j, 7) - 0.5f) * 1.1f
                val len = h * (0.4f + rnd(e, j, 8) * 0.3f) * p
                val tip = Offset(x + sin(ang) * len, ground - cos(ang) * len)
                drawLine(col.copy(alpha = 1 - p), Offset(x + sin(ang) * len * 0.7f, ground - cos(ang) * len * 0.7f), tip, 2f)
            }
        }
        EffectType.COMET -> {
            if (a < 0) return
            var k = 0; var st = 0f
            while (st <= min(a, end.toFloat())) {
                val sa = a - st
                if (sa < 1.4f) {
                    val p = sa / 1.4f
                    val dx = (rnd(e, k, 9) - 0.5f) * 60f
                    val head = Offset(x + dx * p, ground - h * 0.75f * (1 - (1 - p) * (1 - p)))
                    drawLine(col.copy(alpha = 0.35f * (1 - p)), Offset(x + dx * p * 0.6f, head.y + 50f), head, 3f)
                    drawCircle(Color.White.copy(alpha = 1 - p * 0.6f), 3f, head)
                }
                st += 0.8f; k++
            }
        }
        EffectType.WHEEL -> {
            if (a < 0 || a > end) return
            val c = Offset(x, ground - h * 0.18f)
            for (j in 0 until 8) {
                val ang = a * 9f + j * (2 * PI / 8).toFloat()
                val tip = Offset(c.x + cos(ang) * 22f, c.y + sin(ang) * 22f)
                drawLine(Color(0xFFFFE082), c, tip, 1.5f)
                drawCircle(col, 2.5f, tip)
            }
        }
        EffectType.OTHER -> {
            if (a < 0 || a > end) return
            for (j in 0 until 20) {
                val px = x + (rnd(e, j, 10) - 0.5f) * 50f
                val py = ground - rnd(e, j, 11) * h * 0.3f
                drawCircle(col.copy(alpha = ((a * 3 + rnd(e, j, 12)) % 1f)), 2f, Offset(px, py))
            }
        }
    }
}
