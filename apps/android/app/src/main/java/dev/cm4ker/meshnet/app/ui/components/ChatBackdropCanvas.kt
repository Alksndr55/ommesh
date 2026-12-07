package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.cm4ker.meshnet.app.R
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import kotlin.math.roundToInt

/**
 * Pure asset-path resolver matching `apps/android/app/build.gradle.kts#syncWebBackgrounds`
 * and `apps/web/src/components/ChatBackdrop.tsx`.
 * Returns `null` when background is `"none"`.
 */
fun chatBackdropAssetPath(background: String, isDark: Boolean): String? {
    val norm = AppSettingsStore.normalizeBackground(background, fallback = "none")
    if (norm == "none") return null
    val variant = if (isDark) "dark" else "light"
    return "backgrounds/$norm-$variant.webp"
}

/** Pure tile pixel width for a given [scalePercent] (80..160%) and screen [density]. */
fun chatBackdropTileWidthPx(scalePercent: Int, density: Float): Int {
    val clampedScale = scalePercent.coerceIn(80, 160)
    return (400f * density * (clampedScale / 100f)).roundToInt().coerceAtLeast(160)
}

/** Pure alpha byte (0..255) for a given [strengthPercent] (0..100%). */
fun chatBackdropAlphaByte(strengthPercent: Int): Int {
    val clamped = strengthPercent.coerceIn(0, 100)
    return ((clamped / 100f) * 255f).roundToInt().coerceIn(0, 255)
}

private object ChatBackdropBitmapCache {
    private val cache = object : LruCache<String, Bitmap>(12) {}

    fun getOrLoad(context: Context, background: String, isDark: Boolean, targetPx: Int): Bitmap? {
        val assetPath = chatBackdropAssetPath(background, isDark) ?: return null
        val key = "$assetPath@$targetPx"
        cache.get(key)?.let { if (!it.isRecycled) return it }

        val raw = runCatching {
            context.assets.open(assetPath).use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.getOrNull() ?: runCatching {
            val resId = if (isDark) R.drawable.bg_doodles_dark else R.drawable.bg_doodles_light
            BitmapFactory.decodeResource(context.resources, resId)
        }.getOrNull() ?: return null

        val scaled = if (raw.width > 0 && raw.width != targetPx) {
            val h = (raw.height.toFloat() * targetPx / raw.width).roundToInt().coerceAtLeast(128)
            val out = Bitmap.createScaledBitmap(raw, targetPx, h, true)
            if (out !== raw) raw.recycle()
            out
        } else {
            raw
        }
        scaled.prepareToDraw()
        cache.put(key, scaled)
        return scaled
    }
}

/**
 * Seamless tiled chat background supporting all 9 Web patterns (`none`, `doodles`, `planets`,
 * `botanical`, `science`, `blocks`, `expedition`, `damask`, `confetti`) synced into Android
 * assets (`backgrounds/<id>-<light|dark>.webp`), honoring global strength (0..100%) and
 * scale (80..160%), matching `apps/web/src/components/ChatBackdrop.tsx`.
 */
@Composable
fun ChatBackdropCanvas(
    background: String,
    isDark: Boolean,
    strength: Int = 50,
    scale: Int = 100,
    modifier: Modifier = Modifier
) {
    val norm = remember(background) { AppSettingsStore.normalizeBackground(background, fallback = "none") }
    if (norm == "none" || strength <= 0) return

    val context = LocalContext.current
    val density = LocalDensity.current.density
    val targetPx = remember(scale, density) { chatBackdropTileWidthPx(scale, density) }
    val alphaByte = remember(strength) { chatBackdropAlphaByte(strength) }

    val shaderPaint = remember(norm, isDark, targetPx, alphaByte) {
        val bmp = ChatBackdropBitmapCache.getOrLoad(context, norm, isDark, targetPx)
        Paint().apply {
            isFilterBitmap = true
            alpha = alphaByte
            if (bmp != null) {
                shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {}
    ) {
        if (shaderPaint.shader != null) {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaderPaint)
            }
        }
    }
}
