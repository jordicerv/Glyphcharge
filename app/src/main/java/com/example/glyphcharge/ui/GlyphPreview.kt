package com.example.glyphcharge.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.glyphcharge.glyph.GlyphFrameRenderer
import com.example.glyphcharge.glyph.GlyphHardware
import kotlinx.coroutines.flow.StateFlow

/**
 * Collects the frame flow here, so only this composable redraws at animation rate
 * instead of the whole settings screen.
 */
@Composable
fun GlyphPhone2aPreview(
    frameFlow: StateFlow<IntArray>,
    modifier: Modifier = Modifier,
) {
    val frame by frameFlow.collectAsState()
    GlyphPhone2aPreview(frame = frame, modifier = modifier)
}

/**
 * Schematic preview of the Nothing Phone (2a) Glyph strips around the camera module:
 * - C_1..C_24 (indices 0..23): upper-left arc, C_1 at its lower-left end → C_24 at the top.
 * - A (index 25): short arc at the lower left.
 * - B (index 24): straight vertical bar on the right.
 * Layout from the Phone (2a) diagram in Nothing's Glyph Developer Kit. The app only lights C;
 * A and B are drawn so the preview matches the phone.
 */
@Composable
fun GlyphPhone2aPreview(
    frame: IntArray,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0xFF0E0E0E))
            .padding(16.dp),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val r = minOf(size.width, size.height) * 0.42f
            val strokeW = r * 0.12f
            val offColor = Color(0xFF2B2B2B)

            // Camera module silhouette (two lenses side by side).
            drawCircle(color = Color(0xFF1A1A1A), radius = r * 0.66f, center = Offset(cx, cy))
            drawCircle(color = Color(0xFF080808), radius = r * 0.2f, center = Offset(cx - r * 0.27f, cy))
            drawCircle(color = Color(0xFF080808), radius = r * 0.2f, center = Offset(cx + r * 0.27f, cy))

            val topLeft = Offset(cx - r, cy - r)
            val arcSize = Size(r * 2f, r * 2f)

            fun strip(index: Int, start: Float, sweep: Float, cap: StrokeCap) = drawStrip(
                color = ledColor(levelFraction(frame, index), offColor),
                start = start,
                sweep = sweep,
                topLeft = topLeft,
                arcSize = arcSize,
                stroke = Stroke(width = strokeW, cap = cap),
            )

            // Compose angles: 0° = 3 o'clock, growing clockwise (180° left, 270° top).
            // A: short arc at the lower left.
            strip(GlyphHardware.CHANNEL_A, start = 120f, sweep = 32f, cap = StrokeCap.Round)

            // B: straight bar on the right, just outside the module.
            drawLine(
                color = ledColor(levelFraction(frame, GlyphHardware.CHANNEL_B), offColor),
                start = Offset(cx + r * 1.08f, cy - r * 0.5f),
                end = Offset(cx + r * 1.08f, cy + r * 0.5f),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )

            // C: upper-left arc, C_1 at the lower-left end (~8 o'clock) up to C_24 at the top.
            val cStart = 175f
            val cSweep = 110f
            val gap = 1.4f
            val segSweep = (cSweep - gap * (GlyphHardware.ARC_COUNT - 1)) / GlyphHardware.ARC_COUNT
            for (i in 0 until GlyphHardware.ARC_COUNT) {
                strip(
                    index = GlyphHardware.ARC_START + i,
                    start = cStart + i * (segSweep + gap),
                    sweep = segSweep,
                    cap = StrokeCap.Butt,
                )
            }
        }
    }
}

private fun DrawScope.drawStrip(
    color: Color,
    start: Float,
    sweep: Float,
    topLeft: Offset,
    arcSize: Size,
    stroke: Stroke,
) {
    drawArc(
        color = color,
        startAngle = start,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = stroke,
    )
}

private fun levelFraction(frame: IntArray, index: Int): Float {
    val value = if (index in frame.indices) frame[index] else 0
    return (value.toFloat() / GlyphHardware.MAX_BRIGHTNESS.toFloat()).coerceIn(0f, 1f)
}

private fun ledColor(fraction: Float, offColor: Color): Color {
    if (fraction <= 0.01f) return offColor
    val lit = 0.25f + 0.75f * fraction
    return Color(red = lit, green = lit, blue = lit, alpha = 1f)
}

@Preview(name = "Glyph 2a 68%", widthDp = 360, heightDp = 200)
@Composable
private fun GlyphPhone2aPreviewSample() {
    val sample = GlyphFrameRenderer.computeBatteryFrame(
        pct = 68,
        maxBrightness = GlyphHardware.MAX_BRIGHTNESS,
        pulseFactor = 0.8f,
    )
    GlyphPhone2aPreview(frame = sample)
}
