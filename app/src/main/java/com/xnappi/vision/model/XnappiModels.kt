package com.xnappi.vision.model

enum class TargetCategory(val label: String) {
    PERSON("Person"),
    CAR("Car"),
    ANIMAL("Animal")
}

enum class AcceleratorMode(val label: String) {
    AUTO("Auto"),
    GPU("GPU (Adreno)"),
    NNAPI("DSP / NNAPI"),
    CPU("CPU XNNPACK")
}

enum class FeedSource(val label: String) {
    CAMERA("Live Camera"),
    VIDEO_TEST("Video Test")
}

data class RoiConfig(
    val id: Int,
    val name: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val enabled: Boolean = true,
    val colorHex: Long = 0xFF38BDF8,
    val motionEnergy: Float = 0f
) {
    fun normalized(): RoiConfig {
        val nx0 = minOf(x0, x1).coerceIn(0.02f, 0.96f)
        val ny0 = minOf(y0, y1).coerceIn(0.02f, 0.96f)
        val nx1 = maxOf(x0, x1).coerceIn(nx0 + 0.04f, 0.98f)
        val ny1 = maxOf(y0, y1).coerceIn(ny0 + 0.04f, 0.98f)
        return copy(x0 = nx0, y0 = ny0, x1 = nx1, y1 = ny1)
    }
}

data class DetectionBox(
    val category: TargetCategory,
    val rawLabel: String,
    val confidence: Float,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val estimatedMeters: Int,
    val roiId: Int
)

data class SensitivityProfile(
    val sensitivity: Int = 74,
    val minAreaPct: Float = 0.28f,
    val confidenceThreshold: Float = 0.44f,
    val strideStep: Int = 2,
    val detectPerson: Boolean = true,
    val detectCar: Boolean = true,
    val detectAnimal: Boolean = true,
    val calibratedFrom: String = "Default"
)

data class AutoCalibResult(
    val recommendedSensitivity: Int,
    val recommendedMinAreaPct: Float,
    val ambientNoiseRms: Float,
    val peakNoiseDelta: Float
)

data class MotionAnalysis(
    val triggered: Boolean,
    val maxMotionScore: Float,
    val triggeredRoiId: Int,
    val cropX0: Float,
    val cropY0: Float,
    val cropX1: Float,
    val cropY1: Float,
    val activePixelRatio: Float,
    val perRoiEnergy: FloatArray
)

data class DetectionEvent(
    val id: Long,
    val timestampMs: Long,
    val category: TargetCategory,
    val rawLabel: String,
    val confidence: Float,
    val roiName: String,
    val estimatedMeters: Int,
    val source: String,
    val imageUri: String? = null,
    val videoUri: String? = null
)

data class ChipsetInfo(
    val deviceModel: String,
    val hardwareBoard: String,
    val socName: String,
    val isRedmiNote10Pro: Boolean,
    val gpuSupported: Boolean,
    val thermalStatusLabel: String,
    val activeDelegate: AcceleratorMode,
    val rustAbi: String
)

data class PushSettings(
    val localNotificationsEnabled: Boolean = true,
    val remoteNtfyTopic: String = "",
    val customWebhookUrl: String = "",
    val saveSnapshots: Boolean = true,
    val saveVideoClips: Boolean = true,
    val clipDurationSec: Int = 10,
    val cooldownSec: Int = 6
)
