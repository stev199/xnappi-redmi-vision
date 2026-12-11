package com.xnappi.vision.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlin.math.sin

sealed class VideoDecodedFrame {
    data class YuvFrame(
        val image: Image,
        val rotationDeg: Int,
        val positionMs: Long,
        val durationMs: Long,
        val decoderBackend: String
    ) : VideoDecodedFrame()

    data class ArgbFrame(
        val argb: IntArray,
        val width: Int,
        val height: Int,
        val previewBitmap: Bitmap,
        val positionMs: Long,
        val durationMs: Long,
        val decoderBackend: String
    ) : VideoDecodedFrame()
}

class VideoControlHandle {
    val isPlaying = AtomicBoolean(true)
    val loopEnabled = AtomicBoolean(true)
    val speedMultiplier = AtomicReference(1.0f)
    val targetFps = AtomicInteger(30)
    val pendingSeekMs = AtomicLong(-1L)
    val stepOneFrame = AtomicBoolean(false)
}

class VideoTestRunner(private val context: Context) {

    /**
     * Crash-safe high-FPS sequential video decoder:
     * 1) ByteBuffer-mode MediaCodec (getOutputImage YUV_420_888) — avoids gralloc/UBWC ImageReader aborts on Qualcomm.
     * 2) MediaMetadataRetriever fallback (with HARDWARE->ARGB_8888 software copy guard).
     * 3) Built-in triple-buffered 50m simulation scenario.
     */
    suspend fun streamFrames(
        videoUri: Uri?,
        controls: VideoControlHandle,
        onFrame: (VideoDecodedFrame) -> Unit
    ) = withContext(Dispatchers.Default) {
        if (videoUri == null) {
            runBuiltIn50mScenario(controls, onFrame)
            return@withContext
        }

        val codecOk = try {
            runMediaCodecSequential(videoUri, controls, onFrame)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }

        if (!codecOk && coroutineContext.isActive) {
            runRetrieverFallback(videoUri, controls, onFrame)
        }
    }

    private suspend fun runMediaCodecSequential(
        videoUri: Uri,
        controls: VideoControlHandle,
        onFrame: (VideoDecodedFrame) -> Unit
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null

        try {
            extractor.setDataSource(context, videoUri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            val vf = format ?: error("No video track")
            extractor.selectTrack(trackIndex)

            val mime = vf.getString(MediaFormat.KEY_MIME) ?: "video/avc"
            val rotation = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else 0
            val durationUs = if (vf.containsKey(MediaFormat.KEY_DURATION)) vf.getLong(MediaFormat.KEY_DURATION) else 10_000_000L
            val durationMs = (durationUs / 1000L).coerceAtLeast(1000L)

            // Request CPU-accessible flexible YUV420 without a Surface (prevents Qualcomm UBWC ImageReader crashes)
            vf.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )

            codec = MediaCodec.createDecoderByType(mime)
            val decoderName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (codec.codecInfo.isHardwareAccelerated) "HW MediaCodec" else "SW MediaCodec"
            } else {
                "MediaCodec"
            }
            codec.configure(vf, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEos = false
            var basePtsUs = -1L
            var baseWallMs = 0L
            var nullImageStreak = 0

            while (coroutineContext.isActive) {
                val seekTargetMs = controls.pendingSeekMs.getAndSet(-1L)
                if (seekTargetMs >= 0L) {
                    extractor.seekTo(seekTargetMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    codec.flush()
                    sawInputEos = false
                    basePtsUs = -1L
                }

                val playing = controls.isPlaying.get()
                val step = controls.stepOneFrame.getAndSet(false)
                if (!playing && !step) {
                    basePtsUs = -1L
                    delay(35)
                    continue
                }

                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(4_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val sampleSize = try {
                                extractor.readSampleData(inBuf, 0)
                            } catch (_: Throwable) {
                                -1
                            }
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                val pts = extractor.sampleTime.coerceAtLeast(0L)
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                extractor.advance()
                            }
                        } else {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                when {
                    outIdx >= 0 -> {
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val hasFrame = bufferInfo.size > 0
                        if (hasFrame) {
                            val speed = controls.speedMultiplier.get().coerceIn(0.25f, 4.0f)
                            val ptsUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L)
                            val nowWall = SystemClock.elapsedRealtime()
                            if (basePtsUs < 0L) {
                                basePtsUs = ptsUs
                                baseWallMs = nowWall
                            } else {
                                val expectedWallMs = baseWallMs + ((ptsUs - basePtsUs) / 1000f / speed).toLong()
                                val waitMs = (expectedWallMs - nowWall).coerceAtMost(250L)
                                if (waitMs > 4L) {
                                    delay(waitMs)
                                }
                            }

                            val outImage = try {
                                codec.getOutputImage(outIdx)
                            } catch (_: Throwable) {
                                null
                            }

                            if (outImage != null) {
                                nullImageStreak = 0
                                try {
                                    if (outImage.planes.size >= 3 && outImage.width >= 16 && outImage.height >= 16) {
                                        onFrame(
                                            VideoDecodedFrame.YuvFrame(
                                                image = outImage,
                                                rotationDeg = rotation,
                                                positionMs = (ptsUs / 1000L).coerceIn(0L, durationMs),
                                                durationMs = durationMs,
                                                decoderBackend = decoderName
                                            )
                                        )
                                    }
                                } finally {
                                    try { outImage.close() } catch (_: Throwable) {}
                                    try { codec.releaseOutputBuffer(outIdx, false) } catch (_: Throwable) {}
                                }
                            } else {
                                try { codec.releaseOutputBuffer(outIdx, false) } catch (_: Throwable) {}
                                nullImageStreak++
                                if (nullImageStreak >= 6) {
                                    error("Codec does not expose YUV output Image")
                                }
                            }
                        } else {
                            codec.releaseOutputBuffer(outIdx, false)
                        }

                        if (isEos) {
                            if (controls.loopEnabled.get()) {
                                extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                                codec.flush()
                                sawInputEos = false
                                basePtsUs = -1L
                            } else {
                                controls.isPlaying.set(false)
                            }
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        // Continue decoding seamlessly with new MediaCodec output format
                    }
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        delay(2)
                    }
                }
            }
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    private suspend fun runRetrieverFallback(
        videoUri: Uri,
        controls: VideoControlHandle,
        onFrame: (VideoDecodedFrame) -> Unit
    ) {
        val retriever = MediaMetadataRetriever()
        val ok = try {
            retriever.setDataSource(context, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(1000L) ?: 10_000L
            var posMs = 0L
            var reusedPixels: IntArray? = null
            var dispRing: Array<Bitmap>? = null
            var ringIdx = 0

            while (coroutineContext.isActive) {
                val seek = controls.pendingSeekMs.getAndSet(-1L)
                if (seek >= 0L) posMs = seek.coerceIn(0L, durationMs)

                val playing = controls.isPlaying.get()
                val step = controls.stepOneFrame.getAndSet(false)
                if (!playing && !step) {
                    delay(40)
                    continue
                }

                val targetFps = controls.targetFps.get().coerceIn(5, 30)
                val stepMs = ((1000f / targetFps) * controls.speedMultiplier.get().coerceIn(0.25f, 3.0f)).toLong().coerceAtLeast(25L)
                val rawFrame = retriever.getFrameAtTime(posMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (rawFrame != null) {
                    val softFrame = if (rawFrame.config != Bitmap.Config.ARGB_8888) {
                        val copied = rawFrame.copy(Bitmap.Config.ARGB_8888, false)
                        rawFrame.recycle()
                        copied
                    } else {
                        rawFrame
                    }
                    if (softFrame != null) {
                        val scaled = scaleToMaxWidth(softFrame, 640)
                        if (scaled !== softFrame) softFrame.recycle()
                        val w = scaled.width
                        val h = scaled.height
                        if (w >= 16 && h >= 16) {
                            if (reusedPixels == null || reusedPixels.size != w * h || dispRing == null) {
                                reusedPixels = IntArray(w * h)
                                dispRing = Array(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
                            }
                            scaled.getPixels(reusedPixels, 0, w, 0, 0, w, h)
                            val outBmp = dispRing[ringIdx % 3]
                            ringIdx++
                            outBmp.setPixels(reusedPixels, 0, w, 0, 0, w, h)

                            onFrame(
                                VideoDecodedFrame.ArgbFrame(
                                    argb = reusedPixels,
                                    width = w,
                                    height = h,
                                    previewBitmap = outBmp,
                                    positionMs = posMs,
                                    durationMs = durationMs,
                                    decoderBackend = "Sync Retriever"
                                )
                            )
                        }
                        scaled.recycle()
                    }
                }
                posMs += stepMs
                if (posMs >= durationMs) {
                    if (controls.loopEnabled.get()) posMs = 0L else controls.isPlaying.set(false)
                }
                delay((1000L / targetFps).coerceAtLeast(16L))
            }
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        } finally {
            try { retriever.release() } catch (_: Throwable) {}
        }

        if (!ok && coroutineContext.isActive) {
            runBuiltIn50mScenario(controls, onFrame)
        }
    }

    private suspend fun runBuiltIn50mScenario(
        controls: VideoControlHandle,
        onFrame: (VideoDecodedFrame) -> Unit
    ) {
        val w = 640
        val h = 360
        val drawBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val dispRing = Array(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
        val reusedPixels = IntArray(w * h)
        var ringIdx = 0

        val canvas = Canvas(drawBmp)
        val bgPaint = Paint()
        val roadPaint = Paint().apply { color = Color.rgb(48, 54, 64) }
        val foliagePaint = Paint().apply { color = Color.rgb(34, 68, 44) }
        val personPaint = Paint().apply { color = Color.rgb(228, 210, 185) }
        val coatPaint = Paint().apply { color = Color.rgb(35, 95, 165) }
        val carPaint = Paint().apply { color = Color.rgb(210, 62, 54) }
        val windowPaint = Paint().apply { color = Color.rgb(155, 200, 230) }
        val animalPaint = Paint().apply { color = Color.rgb(205, 145, 70) }
        val wheelPaint = Paint().apply { color = Color.rgb(20, 22, 26) }
        val textPaint = Paint().apply {
            color = Color.argb(200, 235, 240, 248)
            textSize = 18f
            isAntiAlias = true
        }

        val durationMs = 20_000L
        var simPosMs = 0L
        var tick = 0

        try {
            while (coroutineContext.isActive) {
                val seek = controls.pendingSeekMs.getAndSet(-1L)
                if (seek >= 0L) {
                    simPosMs = seek.coerceIn(0L, durationMs)
                    tick = (simPosMs / 33L).toInt()
                }

                val playing = controls.isPlaying.get()
                val step = controls.stepOneFrame.getAndSet(false)
                if (!playing && !step) {
                    delay(35)
                    continue
                }

                val tStart = SystemClock.elapsedRealtime()
                val fps = controls.targetFps.get().coerceIn(5, 60)
                val speed = controls.speedMultiplier.get().coerceIn(0.25f, 3.0f)

                bgPaint.color = Color.rgb(28, 36, 48)
                canvas.drawRect(0f, 0f, w.toFloat(), h * 0.42f, bgPaint)
                bgPaint.color = Color.rgb(40, 48, 42)
                canvas.drawRect(0f, h * 0.42f, w.toFloat(), h.toFloat(), bgPaint)
                canvas.drawRect(0f, h * 0.50f, w.toFloat(), h * 0.72f, roadPaint)

                val sway = (sin(tick * 0.25) * 3.0).toFloat()
                canvas.drawCircle(95f + sway, 130f, 26f, foliagePaint)
                canvas.drawCircle(540f - sway, 135f, 30f, foliagePaint)

                // Walking 50m person in Zone 1
                val px = 70f + ((tick * 2.4f) % 250f)
                val py = 192f
                canvas.drawCircle(px, py - 14f, 4.5f, personPaint)
                canvas.drawRect(px - 4.5f, py - 9f, px + 4.5f, py + 5f, coatPaint)
                canvas.drawRect(px - 4f, py + 5f, px - 1f, py + 15f, wheelPaint)
                canvas.drawRect(px + 1f, py + 5f, px + 4f, py + 15f, wheelPaint)

                // Driving vehicle in Zone 2
                val cx = 360f + ((tick * 3.8f) % 215f)
                val cy = 205f
                canvas.drawRect(cx, cy - 14f, cx + 44f, cy + 4f, carPaint)
                canvas.drawRect(cx + 8f, cy - 22f, cx + 34f, cy - 12f, windowPaint)
                canvas.drawCircle(cx + 9f, cy + 5f, 5f, wheelPaint)
                canvas.drawCircle(cx + 35f, cy + 5f, 5f, wheelPaint)

                // Small trotting animal crossing bottom corridor
                val ax = 140f + ((tick * 3.1f) % 360f)
                val ay = 262f + (sin(tick * 0.4) * 3.0).toFloat()
                canvas.drawRect(ax, ay - 8f, ax + 18f, ay, animalPaint)
                canvas.drawCircle(ax + 19f, ay - 9f, 4f, animalPaint)

                canvas.drawText("50m Sim · ${fps}fps · ${speed}x · #$tick", 14f, 26f, textPaint)

                drawBmp.getPixels(reusedPixels, 0, w, 0, 0, w, h)
                val disp = dispRing[ringIdx % 3]
                ringIdx++
                disp.setPixels(reusedPixels, 0, w, 0, 0, w, h)

                onFrame(
                    VideoDecodedFrame.ArgbFrame(
                        argb = reusedPixels,
                        width = w,
                        height = h,
                        previewBitmap = disp,
                        positionMs = simPosMs,
                        durationMs = durationMs,
                        decoderBackend = "50m Sim Engine"
                    )
                )

                val dtMs = (1000L / fps).coerceAtLeast(16L)
                simPosMs += (dtMs * speed).toLong().coerceAtLeast(10L)
                if (simPosMs >= durationMs) {
                    if (controls.loopEnabled.get()) simPosMs = 0L else controls.isPlaying.set(false)
                }
                tick += speed.toInt().coerceAtLeast(1)

                val elapsed = SystemClock.elapsedRealtime() - tStart
                val remaining = (dtMs - elapsed).coerceAtLeast(4L)
                delay(remaining)
            }
        } finally {
            drawBmp.recycle()
        }
    }

    private fun scaleToMaxWidth(src: Bitmap, maxW: Int): Bitmap {
        if (src.width <= maxW) return src
        val ratio = maxW.toFloat() / src.width.toFloat()
        val newH = (src.height * ratio).toInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(src, maxW, newH, true)
    }
}
