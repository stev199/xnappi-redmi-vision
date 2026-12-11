package com.xnappi.vision

import android.Manifest
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.xnappi.vision.ml.ObjectDetectorEngine
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.nativecore.NativeCore
import com.xnappi.vision.ui.MainActivity
import com.xnappi.vision.video.VideoControlHandle
import com.xnappi.vision.video.VideoDecodedFrame
import com.xnappi.vision.video.VideoTestRunner
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class XnappiInstrumentedTest {

    @get:Rule(order = 0)
    val permissionRule: GrantPermissionRule = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        GrantPermissionRule.grant(
            Manifest.permission.CAMERA,
            Manifest.permission.POST_NOTIFICATIONS
        )
    } else {
        GrantPermissionRule.grant(Manifest.permission.CAMERA)
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun rustCorePerRoiSensitivityPaceAndHeatmapWorkOnEmulator() {
        val abi = NativeCore.nativeGetAbiInfo()
        assertTrue("Expected rust ABI prefix, got: $abi", abi.startsWith("xnappi_core rust-"))

        val handle = NativeCore.nativeCreateEngine()
        assertTrue("Native handle must be non-zero", handle != 0L)
        try {
            val w = 320
            val h = 240
            val rois = listOf(
                RoiConfig(1, "LowZone", 0.05f, 0.20f, 0.40f, 0.80f, enabled = true, isMask = false, sensitivity = 15, paceFps = 15),
                RoiConfig(2, "HighZone", 0.55f, 0.25f, 0.90f, 0.75f, enabled = true, isMask = false, sensitivity = 92, paceFps = 15)
            )
            val roiFlat = NativeCore.flattenRois(rois, SensitivityProfile(), booleanArrayOf(true, true))
            val bg = IntArray(w * h) { 0xFF404448.toInt() }

            val init = NativeCore.parseMotionAnalysis(
                NativeCore.nativeAnalyzeArgb(handle, bg, w, h, roiFlat, 50, 0.20f, 2),
                rois.size
            )
            assertFalse(init.triggered)

            val subtle = bg.clone()
            for (y in 90 until 130) {
                for (x in 35 until 75) subtle[y * w + x] = 0xFF5A5E62.toInt()
                for (x in 210 until 245) subtle[y * w + x] = 0xFF5A5E62.toInt()
            }
            val res = NativeCore.parseMotionAnalysis(
                NativeCore.nativeAnalyzeArgb(handle, subtle, w, h, roiFlat, 50, 0.20f, 2),
                rois.size
            )
            assertTrue("High-sensitivity Zone 2 must trigger on subtle motion", res.triggered)
            assertTrue("Triggered ROI must be 2, was ${res.triggeredRoiId}", res.triggeredRoiId == 2)

            val pausedFlat = NativeCore.flattenRois(rois, SensitivityProfile(), booleanArrayOf(true, false))
            val resPaused = NativeCore.parseMotionAnalysis(
                NativeCore.nativeAnalyzeArgb(handle, subtle, w, h, pausedFlat, 50, 0.20f, 2),
                rois.size
            )
            assertFalse(resPaused.triggered)
            assertTrue("Paused ROI must report negative sentinel", resPaused.perRoiEnergy[1] < 0f)

            val heatmap = IntArray(NativeCore.HEATMAP_W * NativeCore.HEATMAP_H)
            NativeCore.nativeGetHeatmapArgb(handle, 0, heatmap)
            assertTrue("Heatmap must have active thermal pixels", heatmap.any { it != 0 })
        } finally {
            NativeCore.nativeDestroyEngine(handle)
        }

        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val detector = ObjectDetectorEngine(ctx)
        val (backend, summary) = detector.benchmarkAndSelectFastest(AcceleratorMode.AUTO)
        assertTrue(backend in AcceleratorMode.values())
        assertTrue(summary.isNotBlank())
        detector.closeInterpreter()
    }

    @Test
    fun builtInVideoRunnerStreamsAtHighFpsWithoutBottleneck() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val runner = VideoTestRunner(ctx)
        val controls = VideoControlHandle().apply { targetFps.set(30) }
        var frames = 0
        val t0 = SystemClock.elapsedRealtime()
        lateinit var streamJob: Job
        streamJob = launch {
            runner.streamFrames(null, controls) {
                frames++
                if (frames >= 12) {
                    streamJob.cancel()
                }
            }
        }
        streamJob.join()
        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        val measuredFps = frames * 1000f / elapsedMs
        assertTrue("Expected > 8 FPS in video runner, got $measuredFps FPS ($frames frames in ${elapsedMs}ms)", measuredFps > 8f)
    }

    @Test
    fun realMp4VideoRunnerDecodesFramesAndRunsNativeAnalysisSafely() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val mp4File = File(ctx.cacheDir, "xnappi_test_clip.mp4")
        if (mp4File.exists()) mp4File.delete()
        createSampleMp4(mp4File, width = 320, height = 240, frameCount = 12)
        assertTrue("Test MP4 must exist and be non-empty", mp4File.exists() && mp4File.length() > 500L)

        val handle = NativeCore.nativeCreateEngine()
        val runner = VideoTestRunner(ctx)
        val controls = VideoControlHandle().apply { targetFps.set(30) }
        val roiFlat = NativeCore.flattenRois(
            listOf(RoiConfig(1, "Road", 0.1f, 0.1f, 0.9f, 0.9f, enabled = true, isMask = false, sensitivity = 70)),
            SensitivityProfile()
        )
        var frames = 0
        val argbOut = IntArray(320 * 240)
        try {
            lateinit var streamJob: Job
            streamJob = launch {
                runner.streamFrames(Uri.fromFile(mp4File), controls) { decoded ->
                    when (decoded) {
                        is VideoDecodedFrame.YuvFrame -> {
                            val img = decoded.image
                            val yp = img.planes[0]
                            val up = img.planes[1]
                            val vp = img.planes[2]
                            NativeCore.nativeYuvToArgbRotated(
                                yp.buffer, yp.buffer.position(),
                                up.buffer, up.buffer.position(),
                                vp.buffer, vp.buffer.position(),
                                img.width, img.height,
                                yp.rowStride, up.rowStride, up.pixelStride,
                                decoded.rotationDeg, 320, 240, argbOut
                            )
                            NativeCore.nativeAnalyzeYPlane(
                                handle, yp.buffer, yp.buffer.position(),
                                img.width, img.height, yp.rowStride,
                                decoded.rotationDeg, roiFlat, 70, 0.25f, 2
                            )
                        }
                        is VideoDecodedFrame.ArgbFrame -> {
                            NativeCore.nativeAnalyzeArgb(
                                handle, decoded.argb, decoded.width, decoded.height,
                                roiFlat, 70, 0.25f, 2
                            )
                        }
                    }
                    frames++
                    if (frames >= 6) {
                        streamJob.cancel()
                    }
                }
            }
            streamJob.join()
        } finally {
            NativeCore.nativeDestroyEngine(handle)
            mp4File.delete()
        }
        assertTrue("Expected at least 6 frames from real MP4, got $frames", frames >= 6)
    }

    @Test
    fun mainActivityTelemetryHideUiFpsAndSheetsWork() {
        composeRule.onNodeWithTag("app_title").assertIsDisplayed()
        composeRule.onNodeWithTag("telemetry_bar").assertIsDisplayed()

        // Switch to Video Test and let live 50m Sim + Stage1 + Stage2 AI execute smoothly
        composeRule.onNodeWithTag("btn_switch_source").assertIsDisplayed().performClick()
        Thread.sleep(1600)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_video_play_pause").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_video_play_pause").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_auto_calib").assertIsDisplayed().performClick()

        // Toggle Hide All Controls while Video Test is active -> box-only mode
        composeRule.onNodeWithTag("btn_toggle_ui").assertIsDisplayed().performClick()
        Thread.sleep(600)
        composeRule.onNodeWithTag("btn_toggle_ui").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("app_title").assertIsDisplayed()
        composeRule.onNodeWithTag("telemetry_bar").assertIsDisplayed()

        // Open ROIs & Hardware sheets
        composeRule.onNodeWithTag("btn_sheet_rois").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
    }

    private fun createSampleMp4(outFile: File, width: Int, height: Int, frameCount: Int) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 15)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIndex = -1
        var muxerStarted = false
        val bufferInfo = MediaCodec.BufferInfo()
        val frameSize = width * height * 3 / 2
        val yuvFrame = ByteArray(frameSize)
        var sentFrames = 0
        var eosSent = false

        try {
            while (true) {
                if (!eosSent) {
                    val inIdx = encoder.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)
                        if (sentFrames < frameCount && inBuf != null) {
                            inBuf.clear()
                            yuvFrame.fill(128.toByte())
                            // Paint moving bright block in Y plane
                            val bx = 40 + sentFrames * 12
                            for (y in 80 until 140) {
                                for (x in bx until (bx + 40).coerceAtMost(width)) {
                                    yuvFrame[y * width + x] = 230.toByte()
                                }
                            }
                            inBuf.put(yuvFrame, 0, frameSize.coerceAtMost(inBuf.capacity()))
                            val ptsUs = sentFrames * 66_666L
                            encoder.queueInputBuffer(inIdx, 0, frameSize.coerceAtMost(inBuf.capacity()), ptsUs, 0)
                            sentFrames++
                        } else {
                            encoder.queueInputBuffer(inIdx, 0, 0, sentFrames * 66_666L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 5_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
            }
        } finally {
            try { encoder.stop() } catch (_: Throwable) {}
            try { encoder.release() } catch (_: Throwable) {}
            if (muxerStarted) {
                try { muxer.stop() } catch (_: Throwable) {}
            }
            try { muxer.release() } catch (_: Throwable) {}
        }
    }
}
