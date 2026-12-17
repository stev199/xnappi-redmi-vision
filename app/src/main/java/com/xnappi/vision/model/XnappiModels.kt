package com.xnappi.vision.model

enum class TargetCategory(val label: String) {
    PERSON("Person"),
    CAR("Car"),
    ANIMAL("Animal")
}

enum class AcceleratorMode(val label: String) {
    AUTO("Auto"),
    CPU("CPU XNNPACK"),
    GPU("GPU (Adreno)"),
    NNAPI("DSP / NNAPI")
}

enum class AiModelMode(val label: String, val modelAsset: String, val labelsAsset: String) {
    FAST_30MS("Fast ~30ms", "detect.tflite", "labelmap.txt"),
    NIGHT_DEEP("Deep Night", "detect_night.tflite", "labelmap_night.txt")
}

enum class FeedSource(val label: String) {
    CAMERA("Live Camera"),
    VIDEO_TEST("Video Test")
}

enum class HeatmapPalette(val code: Int, val label: String) {
    THERMAL(0, "Thermal"),
    CYAN(1, "Radar"),
    CRIMSON(2, "Crimson")
}

enum class AnalysisResolution(val width: Int, val height: Int, val label: String) {
    SD_480P(640, 480, "480p Fast"),
    HD_720P(1280, 720, "720p 50m"),
    FHD_1080P(1920, 1080, "1080p Ultra")
}

enum class TripwireDirection(val label: String) {
    ANY("Any Dir"),
    A_TO_B("A -> B"),
    B_TO_A("B -> A")
}

enum class SaveLocationMode(val label: String, val subtitle: String) {
    PUBLIC_GALLERY("Pictures & Movies", "Pictures/CamShield & Movies/CamShield"),
    DCIM_CAMERA("DCIM / Camera", "DCIM/CamShield"),
    APP_PRIVATE("App Private Folder", "Private storage (hidden from Gallery)"),
    CUSTOM_FOLDER("Custom Folder", "Choose any device or SD folder")
}

data class BackendBenchmarkResult(
    val mode: AcceleratorMode,
    val avgMs: Float,
    val maxFps: Int,
    val supported: Boolean,
    val note: String,
    val isSelected: Boolean = false
)

data class RoiConfig(
    val id: Int,
    val name: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val enabled: Boolean = true,
    val isMask: Boolean = false,
    val colorHex: Long = 0xFF38BDF8,
    val motionEnergy: Float = 0f,
    val useGlobalConfig: Boolean = true,
    val sensitivity: Int = 74,
    val minAreaPct: Float = 0.25f,
    val confidenceThreshold: Float = 0.54f,
    val paceFps: Int = 15,
    val detectPerson: Boolean = true,
    val detectCar: Boolean = true,
    val detectAnimal: Boolean = true,
    val dwellSeconds: Int = 0,
    val cooldownSec: Int = 6
) {
    fun normalized(): RoiConfig {
        val nx0 = minOf(x0, x1).coerceIn(0.01f, 0.95f)
        val ny0 = minOf(y0, y1).coerceIn(0.01f, 0.95f)
        val nx1 = maxOf(x0, x1).coerceIn(nx0 + 0.05f, 0.99f)
        val ny1 = maxOf(y0, y1).coerceIn(ny0 + 0.05f, 0.99f)
        return copy(
            x0 = nx0,
            y0 = ny0,
            x1 = nx1,
            y1 = ny1,
            sensitivity = sensitivity.coerceIn(1, 100),
            minAreaPct = minAreaPct.coerceIn(0.05f, 4.0f),
            confidenceThreshold = confidenceThreshold.coerceIn(0.20f, 0.95f),
            paceFps = paceFps.coerceIn(1, 30),
            dwellSeconds = dwellSeconds.coerceIn(0, 15),
            cooldownSec = cooldownSec.coerceIn(2, 60)
        )
    }

    fun effectiveSensitivity(global: SensitivityProfile): Int =
        if (useGlobalConfig) global.sensitivity else sensitivity

    fun effectiveMinAreaPct(global: SensitivityProfile): Float =
        if (useGlobalConfig) global.minAreaPct else minAreaPct

    fun effectiveConfidence(global: SensitivityProfile): Float =
        if (useGlobalConfig) global.confidenceThreshold else confidenceThreshold

    fun containsCenter(cx: Float, cy: Float): Boolean =
        cx in x0..x1 && cy in y0..y1

    fun allowsCategory(cat: TargetCategory, global: SensitivityProfile): Boolean {
        val p = if (useGlobalConfig) global.detectPerson else detectPerson
        val c = if (useGlobalConfig) global.detectCar else detectCar
        val a = if (useGlobalConfig) global.detectAnimal else detectAnimal
        return when (cat) {
            TargetCategory.PERSON -> p
            TargetCategory.CAR -> c
            TargetCategory.ANIMAL -> a
        }
    }
}

data class TripwireLine(
    val enabled: Boolean = false,
    val x0: Float = 0.18f,
    val y0: Float = 0.62f,
    val x1: Float = 0.82f,
    val y1: Float = 0.62f,
    val crossingCount: Int = 0,
    val direction: TripwireDirection = TripwireDirection.ANY
)

data class DetectionBox(
    val category: TargetCategory,
    val rawLabel: String,
    val confidence: Float,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val estimatedMeters: Int,
    val roiId: Int,
    val trackId: Int = 0
)

data class TrackTrail(
    val trackId: Int,
    val category: TargetCategory,
    val points: List<Pair<Float, Float>>
)

data class SensitivityProfile(
    val sensitivity: Int = 74,
    val minAreaPct: Float = 0.25f,
    val confidenceThreshold: Float = 0.54f,
    val strideStep: Int = 2,
    val detectPerson: Boolean = true,
    val detectCar: Boolean = true,
    val detectAnimal: Boolean = true,
    val nightBoostGain: Float = 1.0f,
    val autoNightBoost: Boolean = true,
    val motionGateEnabled: Boolean = true,
    val ignoreStationaryCars: Boolean = true,
    val dwellSeconds: Int = 0,
    val cameraTargetFps: Int = 30,
    val processingTargetFps: Int = 15,
    val analysisResolution: AnalysisResolution = AnalysisResolution.HD_720P,
    val useFrontCamera: Boolean = false,
    val exposureEv: Int = 0,
    val enableDualScaleScan: Boolean = true,
    val nmsIouThreshold: Float = 0.45f,
    val minBoxSizePct: Float = 1.6f,
    val maxBoxSizePct: Float = 88f,
    val detectionHoldMs: Int = 1600,
    val calibratedFrom: String = "Default"
)

data class AutoCalibResult(
    val recommendedSensitivity: Int,
    val recommendedMinAreaPct: Float,
    val ambientNoiseRms: Float,
    val peakNoiseDelta: Float,
    val recommendedConfidence: Float = 0.54f,
    val recommendedStrideStep: Int = 2,
    val recommendedMinBoxPct: Float = 1.6f,
    val recommendedMaxBoxPct: Float = 88f,
    val recommendedProcFps: Int = 15,
    val recommendedDualScale: Boolean = true,
    val recommendedAutoNightBoost: Boolean = false,
    val recommendedNightGain: Float = 1.0f,
    val observedTargetsCount: Int = 0,
    val learnedZonesCount: Int = 0,
    val summary: String = ""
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
    val avgLuma: Float,
    val stage1Ms: Float,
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
    val rustAbi: String,
    val benchmarkSummary: String = "",
    val benchmarkResults: List<BackendBenchmarkResult> = emptyList()
)

data class SystemTelemetry(
    val cpuUsagePct: Int = 0,
    val cpuFreqMhz: Int = 0,
    val gpuUsagePct: Int = 0,
    val gpuSource: String = "Est",
    val ramUsedMb: Int = 0,
    val ramTotalMb: Int = 0,
    val batteryPct: Int = 100,
    val batteryTempC: Float = 30f,
    val stage1Ms: Float = 0f,
    val stage2Ms: Float = 0f
)

data class VideoPlaybackState(
    val isPlaying: Boolean = true,
    val loopEnabled: Boolean = true,
    val speedMultiplier: Float = 1.0f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val decoderBackend: String = "No Video",
    val videoWidth: Int = 640,
    val videoHeight: Int = 360
)

data class PushSettings(
    val localNotificationsEnabled: Boolean = true,
    val remoteNtfyTopic: String = "",
    val customWebhookUrl: String = "",
    val saveSnapshots: Boolean = true,
    val saveVideoClips: Boolean = true,
    val clipDurationSec: Int = 10,
    val cooldownSec: Int = 6,
    val playSirenOnDetect: Boolean = false,
    val jpegQuality: Int = 85,
    val quietHoursEnabled: Boolean = false,
    val quietStartHour: Int = 23,
    val quietEndHour: Int = 7,
    val saveLocationMode: SaveLocationMode = SaveLocationMode.PUBLIC_GALLERY,
    val customFolderUri: String = "",
    val customFolderLabel: String = ""
)
