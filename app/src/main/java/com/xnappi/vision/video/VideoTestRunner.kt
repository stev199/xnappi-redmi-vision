package com.xnappi.vision.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.sin

class VideoTestRunner(private val context: Context) {

    /**
     * Streams frames from a user-selected video URI through the detection & auto-calibration
     * pipeline, or runs a built-in 50m scenario simulation if [videoUri] is null.
     */
    suspend fun streamFrames(
        videoUri: Uri?,
        fps: Int = 8,
        onFrame: suspend (Bitmap) -> Unit
    ) = withContext(Dispatchers.Default) {
        val frameDelayMs = (1000L / fps.coerceIn(2, 20))
        if (videoUri == null) {
            runBuiltIn50mScenario(frameDelayMs, onFrame)
            return@withContext
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 10_000L
            var posMs = 0L
            val stepMs = frameDelayMs
            while (coroutineContext.isActive) {
                val frame = retriever.getFrameAtTime(
                    posMs * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST
                )
                if (frame != null) {
                    val scaled = scaleToMaxWidth(frame, 640)
                    onFrame(scaled)
                    if (scaled !== frame) frame.recycle()
                }
                posMs += stepMs
                if (posMs >= durationMs) posMs = 0L
                delay(frameDelayMs)
            }
        } catch (_: Throwable) {
            // Fall back smoothly to procedural 50m simulation if codec/URI fails
            runBuiltIn50mScenario(frameDelayMs, onFrame)
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {}
        }
    }

    private suspend fun runBuiltIn50mScenario(
        frameDelayMs: Long,
        onFrame: suspend (Bitmap) -> Unit
    ) {
        val w = 640
        val h = 360
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint()
        val roadPaint = Paint().apply { color = Color.rgb(48, 54, 64) }
        val foliagePaint = Paint().apply { color = Color.rgb(34, 68, 44) }
        val personPaint = Paint().apply { color = Color.rgb(228, 210, 185) }
        val coatPaint = Paint().apply { color = Color.rgb(35, 95, 165) }
        val carPaint = Paint().apply { color = Color.rgb(210, 62, 54) }
        val windowPaint = Paint().apply { color = Color.rgb(155, 200, 230) }
        val wheelPaint = Paint().apply { color = Color.rgb(20, 22, 26) }
        val textPaint = Paint().apply {
            color = Color.argb(190, 235, 240, 248)
            textSize = 18f
            isAntiAlias = true
        }

        var tick = 0
        while (coroutineContext.isActive) {
            // Sky + distant horizon
            bgPaint.color = Color.rgb(28, 36, 48)
            canvas.drawRect(0f, 0f, w.toFloat(), h * 0.42f, bgPaint)
            bgPaint.color = Color.rgb(40, 48, 42)
            canvas.drawRect(0f, h * 0.42f, w.toFloat(), h.toFloat(), bgPaint)

            // Distant road / driveway band (~50m plane)
            canvas.drawRect(0f, h * 0.50f, w.toFloat(), h * 0.72f, roadPaint)

            // Ambient swaying foliage noise outside/near edges
            val sway = (sin(tick * 0.35) * 3.0).toFloat()
            canvas.drawCircle(95f + sway, 130f, 26f, foliagePaint)
            canvas.drawCircle(540f - sway, 135f, 30f, foliagePaint)

            // 50m distant walking person inside Zone A
            val px = 70f + ((tick * 3) % 240)
            val py = 192f
            canvas.drawCircle(px, py - 14f, 4.5f, personPaint)
            canvas.drawRect(px - 4.5f, py - 9f, px + 4.5f, py + 5f, coatPaint)
            canvas.drawRect(px - 4f, py + 5f, px - 1f, py + 15f, wheelPaint)
            canvas.drawRect(px + 1f, py + 5f, px + 4f, py + 15f, wheelPaint)

            // Distant vehicle entering Zone B
            val cx = 360f + ((tick * 5) % 210)
            val cy = 205f
            canvas.drawRect(cx, cy - 14f, cx + 44f, cy + 4f, carPaint)
            canvas.drawRect(cx + 8f, cy - 22f, cx + 34f, cy - 12f, windowPaint)
            canvas.drawCircle(cx + 9f, cy + 5f, 5f, wheelPaint)
            canvas.drawCircle(cx + 35f, cy + 5f, 5f, wheelPaint)

            canvas.drawText("50m Simulation Feed · Frame #$tick", 16f, 28f, textPaint)

            onFrame(bmp.copy(Bitmap.Config.ARGB_8888, false))
            tick++
            delay(frameDelayMs)
        }
        bmp.recycle()
    }

    private fun scaleToMaxWidth(src: Bitmap, maxW: Int): Bitmap {
        if (src.width <= maxW) return src
        val ratio = maxW.toFloat() / src.width.toFloat()
        val newH = (src.height * ratio).toInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(src, maxW, newH, true)
    }
}
