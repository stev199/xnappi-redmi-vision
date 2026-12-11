package com.xnappi.vision.nativecore

import com.xnappi.vision.model.AutoCalibResult
import com.xnappi.vision.model.MotionAnalysis
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import java.nio.ByteBuffer

object NativeCore {
    const val HEATMAP_W = 48
    const val HEATMAP_H = 32
    const val ROI_FLOAT_STRIDE = 10

    init {
        System.loadLibrary("xnappi_core")
    }

    external fun nativeCreateEngine(): Long
    external fun nativeDestroyEngine(handle: Long)
    external fun nativeResetBackground(handle: Long)

    external fun nativeAnalyzeYPlane(
        handle: Long,
        yBuffer: ByteBuffer,
        yOffset: Int,
        width: Int,
        height: Int,
        rowStride: Int,
        rotationDeg: Int,
        roiFlat: FloatArray,
        sensitivity: Int,
        minAreaPct: Float,
        strideStep: Int
    ): FloatArray

    external fun nativeAnalyzeArgb(
        handle: Long,
        argbArray: IntArray,
        width: Int,
        height: Int,
        roiFlat: FloatArray,
        sensitivity: Int,
        minAreaPct: Float,
        strideStep: Int
    ): FloatArray

    external fun nativeGetHeatmapArgb(
        handle: Long,
        palette: Int,
        outArgb: IntArray
    )

    external fun nativeExtractYuvCropToRgb(
        yBuffer: ByteBuffer,
        yOffset: Int,
        uBuffer: ByteBuffer,
        uOffset: Int,
        vBuffer: ByteBuffer,
        vOffset: Int,
        width: Int,
        height: Int,
        yStride: Int,
        uvStride: Int,
        uvPixelStride: Int,
        rotationDeg: Int,
        cropX0: Float,
        cropY0: Float,
        cropX1: Float,
        cropY1: Float,
        nightGain: Float,
        outRgbBuffer: ByteBuffer,
        targetSize: Int
    )

    external fun nativeYuvToArgbRotated(
        yBuffer: ByteBuffer,
        yOffset: Int,
        uBuffer: ByteBuffer,
        uOffset: Int,
        vBuffer: ByteBuffer,
        vOffset: Int,
        width: Int,
        height: Int,
        yStride: Int,
        uvStride: Int,
        uvPixelStride: Int,
        rotationDeg: Int,
        outW: Int,
        outH: Int,
        outArgb: IntArray
    )

    external fun nativeExtractArgbCropToRgb(
        argbArray: IntArray,
        width: Int,
        height: Int,
        cropX0: Float,
        cropY0: Float,
        cropX1: Float,
        cropY1: Float,
        nightGain: Float,
        outRgbBuffer: ByteBuffer,
        targetSize: Int
    )

    external fun nativeClearCalibrationSamples(handle: Long)

    external fun nativeAddCalibrationSampleY(
        handle: Long,
        yBuffer: ByteBuffer,
        yOffset: Int,
        width: Int,
        height: Int,
        rowStride: Int,
        rotationDeg: Int,
        roiFlat: FloatArray
    ): Float

    external fun nativeAddCalibrationSampleArgb(
        handle: Long,
        argbArray: IntArray,
        width: Int,
        height: Int,
        roiFlat: FloatArray
    ): Float

    external fun nativeComputeAutoCalibration(handle: Long): FloatArray

    external fun nativeGetBoxMotionEnergy(
        handle: Long,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float
    ): Float

    external fun nativeGetAbiInfo(): String

    fun flattenRois(
        rois: List<RoiConfig>,
        globalProfile: SensitivityProfile = SensitivityProfile(),
        scanActiveFlags: BooleanArray? = null
    ): FloatArray {
        val flat = FloatArray(rois.size * ROI_FLOAT_STRIDE)
        rois.forEachIndexed { idx, roi ->
            val base = idx * ROI_FLOAT_STRIDE
            val effSens = roi.effectiveSensitivity(globalProfile)
            val effArea = roi.effectiveMinAreaPct(globalProfile)
            val activeThisTick = scanActiveFlags?.getOrNull(idx) ?: true
            flat[base] = roi.id.toFloat()
            flat[base + 1] = roi.x0
            flat[base + 2] = roi.y0
            flat[base + 3] = roi.x1
            flat[base + 4] = roi.y1
            flat[base + 5] = if (roi.enabled) 1f else 0f
            flat[base + 6] = if (roi.isMask) 1f else 0f
            flat[base + 7] = effSens.toFloat()
            flat[base + 8] = effArea
            flat[base + 9] = if (activeThisTick) 1f else 0f
        }
        return flat
    }

    fun parseMotionAnalysis(raw: FloatArray, roiCount: Int): MotionAnalysis {
        if (raw.size < 10) {
            return MotionAnalysis(false, 0f, -1, 0f, 0f, 1f, 1f, 0f, 128f, 0f, FloatArray(roiCount))
        }
        val energies = if (raw.size > 10) {
            raw.copyOfRange(10, raw.size)
        } else {
            FloatArray(roiCount)
        }
        return MotionAnalysis(
            triggered = raw[0] > 0.5f,
            maxMotionScore = raw[1],
            triggeredRoiId = raw[2].toInt(),
            cropX0 = raw[3],
            cropY0 = raw[4],
            cropX1 = raw[5],
            cropY1 = raw[6],
            activePixelRatio = raw[7],
            avgLuma = raw[8],
            stage1Ms = raw[9],
            perRoiEnergy = energies
        )
    }

    fun parseAutoCalibration(raw: FloatArray): AutoCalibResult {
        if (raw.size < 4) {
            return AutoCalibResult(74, 0.28f, 2.5f, 8.0f)
        }
        return AutoCalibResult(
            recommendedSensitivity = raw[0].toInt().coerceIn(15, 95),
            recommendedMinAreaPct = raw[1].coerceIn(0.12f, 2.0f),
            ambientNoiseRms = raw[2],
            peakNoiseDelta = raw[3]
        )
    }
}
