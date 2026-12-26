package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.lerp
import com.example.data.model.ReaderSettings
import com.example.data.model.ReadingBackground
import com.example.ui.theme.BlueLightTint
import com.example.ui.theme.PaperDeepBg
import com.example.ui.theme.PaperInk
import com.example.ui.theme.PaperLightBg
import com.example.ui.theme.PaperMuted
import com.example.ui.theme.ReaderAmoledBg
import com.example.ui.theme.ReaderAmoledInk
import com.example.ui.theme.ReaderAmoledMuted
import com.example.ui.theme.ReaderWhiteBg
import com.example.ui.theme.ReaderWhiteInk
import com.example.ui.theme.ReaderWhiteMuted
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

data class ReaderPalette(
    val background: Color,
    val text: Color,
    val mutedText: Color,
    val chromeBackground: Color,
    val isDark: Boolean,
)

fun ReaderSettings.toReaderPalette(): ReaderPalette {
    return when (background) {
        ReadingBackground.WHITE -> ReaderPalette(
            background = ReaderWhiteBg,
            text = ReaderWhiteInk,
            mutedText = ReaderWhiteMuted,
            chromeBackground = Color(0xF5FFFFFF),
            isDark = false,
        )
        ReadingBackground.AMOLED -> ReaderPalette(
            background = ReaderAmoledBg,
            text = ReaderAmoledInk,
            mutedText = ReaderAmoledMuted,
            chromeBackground = Color(0xEB0E0E0E),
            isDark = true,
        )
        ReadingBackground.PAPER -> {
            val blendedBg = lerp(PaperLightBg, PaperDeepBg, paperIntensity.coerceIn(0f, 1f))
            ReaderPalette(
                background = blendedBg,
                text = lerp(Color(0xFF231C14), PaperInk, paperIntensity.coerceIn(0f, 1f)),
                mutedText = PaperMuted,
                chromeBackground = blendedBg.copy(alpha = 0.94f),
                isDark = false,
            )
        }
    }
}

private object PaperTextureCache {
    private const val TILE_SIZE = 256
    @Volatile
    private var cachedBitmap: Bitmap? = null

    /**
     * Generates a seamless 256x256 cotton / laid paper grain tile with:
     * 1) High-frequency pulp tooth (per-pixel warm/light micro-variation)
     * 2) Soft low-frequency mottling clouds (organic unevenness)
     * 3) Subtle horizontal laid-paper watermark lines
     * 4) Fine natural cellulose fibers drawn randomly across edges
     */
    fun getTileBitmap(): Bitmap {
        cachedBitmap?.takeIf { !it.isRecycled }?.let { return it }

        val bitmap = Bitmap.createBitmap(TILE_SIZE, TILE_SIZE, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        val rng = Random(202612L)

        // Precompute low-frequency mottling grid (tileable 8x8 wrapped bilinearly)
        val gridSize = 8
        val mottleGrid = FloatArray(gridSize * gridSize) { rng.nextFloat() * 2f - 1f }

        fun sampleMottle(x: Int, y: Int): Float {
            val fx = (x.toFloat() / TILE_SIZE) * gridSize
            val fy = (y.toFloat() / TILE_SIZE) * gridSize
            val x0 = fx.toInt() % gridSize
            val y0 = fy.toInt() % gridSize
            val x1 = (x0 + 1) % gridSize
            val y1 = (y0 + 1) % gridSize
            val tx = fx - fx.toInt()
            val ty = fy - fy.toInt()
            val v00 = mottleGrid[y0 * gridSize + x0]
            val v10 = mottleGrid[y0 * gridSize + x1]
            val v01 = mottleGrid[y1 * gridSize + x0]
            val v11 = mottleGrid[y1 * gridSize + x1]
            val top = v00 + (v10 - v00) * tx
            val bottom = v01 + (v11 - v01) * tx
            return top + (bottom - top) * ty
        }

        for (y in 0 until TILE_SIZE) {
            // Very subtle horizontal laid-paper wire mark every 8 px
            val laidWire = if (y % 8 == 0) -0.18f else if (y % 8 == 4) 0.06f else 0f
            for (x in 0 until TILE_SIZE) {
                val fineTooth = (rng.nextFloat() * 2f - 1f) * 0.58f
                val mottle = sampleMottle(x, y) * 0.34f
                val delta = fineTooth + mottle + laidWire
                // Positive delta -> bright paper highlight; negative delta -> warm fiber tooth
                val alpha = (kotlin.math.abs(delta) * 105f).toInt().coerceIn(0, 120)
                val rgb = if (delta >= 0f) {
                    // Warm ivory cotton highlight
                    (255 shl 16) or (250 shl 8) or 238
                } else {
                    // Warm umber-sepia fiber valley
                    (92 shl 16) or (66 shl 8) or 38
                }
                pixels[y * TILE_SIZE + x] = (alpha shl 24) or rgb
            }
        }
        bitmap.setPixels(pixels, 0, TILE_SIZE, 0, 0, TILE_SIZE, TILE_SIZE)

        // Overlay delicate cellulose fibers and occasional tiny organic flecks
        val canvas = AndroidCanvas(bitmap)
        val fiberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        repeat(160) {
            val startX = rng.nextFloat() * TILE_SIZE
            val startY = rng.nextFloat() * TILE_SIZE
            val angle = rng.nextFloat() * (Math.PI * 2.0)
            val length = 6f + rng.nextFloat() * 20f
            val endX = startX + (cos(angle) * length).toFloat()
            val endY = startY + (sin(angle) * length).toFloat()
            val isLight = rng.nextFloat() > 0.62f
            fiberPaint.strokeWidth = 0.55f + rng.nextFloat() * 0.85f
            fiberPaint.color = if (isLight) {
                android.graphics.Color.argb(46, 255, 251, 240)
            } else {
                android.graphics.Color.argb(28 + rng.nextInt(32), 102, 74, 44)
            }
            canvas.drawLine(startX, startY, endX, endY, fiberPaint)
            // Wrap horizontally/vertically for seamless tiling
            if (endX > TILE_SIZE) canvas.drawLine(startX - TILE_SIZE, startY, endX - TILE_SIZE, endY, fiberPaint)
            if (endX < 0) canvas.drawLine(startX + TILE_SIZE, startY, endX + TILE_SIZE, endY, fiberPaint)
            if (endY > TILE_SIZE) canvas.drawLine(startX, startY - TILE_SIZE, endX, endY - TILE_SIZE, fiberPaint)
            if (endY < 0) canvas.drawLine(startX, startY + TILE_SIZE, endX, endY + TILE_SIZE, fiberPaint)
        }

        val fleckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        repeat(55) {
            val fx = rng.nextFloat() * TILE_SIZE
            val fy = rng.nextFloat() * TILE_SIZE
            val radius = 0.6f + rng.nextFloat() * 1.1f
            fleckPaint.color = android.graphics.Color.argb(30 + rng.nextInt(40), 78, 56, 33)
            canvas.drawCircle(fx, fy, radius, fleckPaint)
        }

        cachedBitmap = bitmap
        return bitmap
    }
}

/**
 * Draws a rich, seamless, tactile cotton & laid paper texture modulated smoothly by [intensity].
 */
@Composable
fun PaperGrainOverlay(
    intensity: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = intensity.coerceIn(0f, 1f)
    val tileBrush = remember {
        ShaderBrush(
            BitmapShader(
                PaperTextureCache.getTileBitmap(),
                Shader.TileMode.REPEAT,
                Shader.TileMode.REPEAT,
            )
        )
    }
    // Even at 0%, retain subtle organic paper tooth; ramp richly toward 100% antique rag paper
    val grainAlpha = (0.18f + clamped * 0.68f).coerceIn(0f, 0.90f)
    val vignetteAlpha = (0.04f + clamped * 0.16f).coerceIn(0f, 0.24f)

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = tileBrush,
            alpha = grainAlpha,
        )
        // Soft natural page-edge warmth simulating aged paper edges
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.Transparent,
                    Color(0xFF6B4C2A).copy(alpha = vignetteAlpha),
                ),
                center = Offset(size.width * 0.5f, size.height * 0.48f),
                radius = size.maxDimension * 0.78f,
            )
        )
    }
}

/**
 * Adjustable non-blocking amber overlay simulating a hardware blue-light filter.
 */
@Composable
fun BlueLightOverlay(
    intensity: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = intensity.coerceIn(0f, 1f)
    if (clamped > 0.005f) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(BlueLightTint.copy(alpha = clamped * 0.36f))
        )
    }
}
