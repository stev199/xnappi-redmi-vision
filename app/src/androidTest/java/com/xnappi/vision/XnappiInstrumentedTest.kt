package com.xnappi.vision

import android.Manifest
import android.os.Build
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
import com.xnappi.vision.nativecore.NativeCore
import com.xnappi.vision.ui.MainActivity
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
    fun rustCoreHeatmapAndBenchmarkLoadAndProcessOnEmulator() {
        val abi = NativeCore.nativeGetAbiInfo()
        assertTrue("Expected rust ABI prefix, got: $abi", abi.startsWith("xnappi_core rust-"))

        val handle = NativeCore.nativeCreateEngine()
        assertTrue("Native handle must be non-zero", handle != 0L)
        try {
            val w = 320
            val h = 240
            val rois = listOf(RoiConfig(1, "Gate50m", 0.55f, 0.25f, 0.90f, 0.75f, enabled = true, isMask = false))
            val roiFlat = NativeCore.flattenRois(rois)

            val bg = IntArray(w * h) { 0xFF323840.toInt() }
            val init = NativeCore.parseMotionAnalysis(
                NativeCore.nativeAnalyzeArgb(handle, bg, w, h, roiFlat, 80, 0.22f, 2),
                rois.size
            )
            assertFalse(init.triggered)

            val inside = bg.clone()
            for (y in 88 until 114) {
                for (x in 210 until 232) {
                    inside[y * w + x] = 0xFFF0F0F0.toInt()
                }
            }
            val inRes = NativeCore.parseMotionAnalysis(
                NativeCore.nativeAnalyzeArgb(handle, inside, w, h, roiFlat, 82, 0.18f, 2),
                rois.size
            )
            assertTrue("50m target inside ROI must trigger", inRes.triggered)

            val heatmap = IntArray(NativeCore.HEATMAP_W * NativeCore.HEATMAP_H)
            NativeCore.nativeGetHeatmapArgb(handle, 0, heatmap)
            assertTrue("Heatmap must have active thermal pixels", heatmap.any { it != 0 })

            NativeCore.nativeClearCalibrationSamples(handle)
            NativeCore.nativeAddCalibrationSampleArgb(handle, bg, w, h, roiFlat)
            NativeCore.nativeAddCalibrationSampleArgb(handle, inside, w, h, roiFlat)
            val calib = NativeCore.parseAutoCalibration(NativeCore.nativeComputeAutoCalibration(handle))
            assertTrue(calib.recommendedSensitivity in 15..95)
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
    fun mainActivityHideUiButtonAndVideoModeWork() {
        composeRule.onNodeWithTag("app_title").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_toggle_ui").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_toggle_ui").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("app_title").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_switch_source").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_auto_calib").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
    }
}
