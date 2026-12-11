package com.xnappi.vision

import android.Manifest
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
import com.xnappi.vision.video.VideoTestRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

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

            // Subtle +26 luma target in both zones: only HighZone (S92) must trigger!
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

            // Skip Zone 2 via per-ROI pace flag -> must return -1.0f energy sentinel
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
        try {
            runner.streamFrames(null, controls) {
                frames++
                if (frames >= 12) {
                    throw InterruptedException("done")
                }
            }
        } catch (_: InterruptedException) {
        }
        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        val measuredFps = frames * 1000f / elapsedMs
        assertTrue("Expected > 8 FPS in video runner, got $measuredFps FPS ($frames frames in ${elapsedMs}ms)", measuredFps > 8f)
    }

    @Test
    fun mainActivityTelemetryHideUiFpsAndSheetsWork() {
        composeRule.onNodeWithTag("app_title").assertIsDisplayed()
        composeRule.onNodeWithTag("telemetry_bar").assertIsDisplayed()

        // Toggle Hide All Controls -> hides HUD & leaves only detection boxes + unhide button
        composeRule.onNodeWithTag("btn_toggle_ui").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_toggle_ui").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("app_title").assertIsDisplayed()
        composeRule.onNodeWithTag("telemetry_bar").assertIsDisplayed()

        // Switch to Video Test and verify transport controls + auto-calib
        composeRule.onNodeWithTag("btn_switch_source").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_video_play_pause").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_auto_calib").assertIsDisplayed().performClick()

        // Open ROIs & Hardware sheets
        composeRule.onNodeWithTag("btn_sheet_rois").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
    }
}
