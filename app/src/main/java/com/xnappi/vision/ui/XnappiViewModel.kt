package com.xnappi.vision.ui

import android.app.Application
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xnappi.vision.data.ProfileStore
import com.xnappi.vision.hardware.ChipsetProfiler
import com.xnappi.vision.media.MediaCaptureManager
import com.xnappi.vision.ml.ObjectDetectorEngine
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.AiModelMode
import com.xnappi.vision.model.AnalysisResolution
import com.xnappi.vision.model.AutoCalibResult
import com.xnappi.vision.model.ChipsetInfo
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.FeedSource
import com.xnappi.vision.model.HeatmapPalette
import com.xnappi.vision.model.MotionAnalysis
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SaveLocationMode
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.SystemTelemetry
import com.xnappi.vision.model.TargetCategory
import com.xnappi.vision.model.TrackTrail
import com.xnappi.vision.model.TripwireDirection
import com.xnappi.vision.model.TripwireLine
import com.xnappi.vision.model.VideoPlaybackState
import com.xnappi.vision.nativecore.NativeCore
import com.xnappi.vision.notify.PushAlertManager
import com.xnappi.vision.video.VideoControlHandle
import com.xnappi.vision.video.VideoDecodedFrame
import com.xnappi.vision.video.VideoTestRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CalibTargetObs(
    val category: TargetCategory,
    val confidence: Float,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val motionEnergy: Float,
    val luma: Float,
    val inferMs: Float
)

data class FullCalibPlan(
    val result: AutoCalibResult,
    val profile: SensitivityProfile,
    val updatedRois: List<RoiConfig>
)

data class XnappiUiState(
    val isArmed: Boolean = true,
    val hideAllUi: Boolean = false,
    val drawRoiMode: Boolean = false,
    val feedSource: FeedSource = FeedSource.CAMERA,
    val selectedVideoUri: Uri? = null,
    val videoFrame: Bitmap? = null,
    val videoPlayback: VideoPlaybackState = VideoPlaybackState(),
    val heatmapBitmap: Bitmap? = null,
    val heatmapEnabled: Boolean = true,
    val heatmapPalette: HeatmapPalette = HeatmapPalette.THERMAL,
    val heatmapAlpha: Float = 0.72f,
    val rois: List<RoiConfig> = emptyList(),
    val selectedRoiId: Int? = null,
    val tripwire: TripwireLine = TripwireLine(),
    val showTrails: Boolean = true,
    val trackTrails: List<TrackTrail> = emptyList(),
    val cameraProfile: SensitivityProfile = SensitivityProfile(),
    val videoProfile: SensitivityProfile = SensitivityProfile(),
    val requestedAccelerator: AcceleratorMode = AcceleratorMode.AUTO,
    val aiModelMode: AiModelMode = AiModelMode.FAST_30MS,
    val chipsetInfo: ChipsetInfo? = null,
    val telemetry: SystemTelemetry = SystemTelemetry(),
    val detections: List<DetectionBox> = emptyList(),
    val activeCropRect: FloatArray? = null,
    val isCalibrating: Boolean = false,
    val calibrationProgress: Float = 0f,
    val calibrationStatusNote: String = "",
    val lastCalibResult: AutoCalibResult? = null,
    val showTransferReady: Boolean = false,
    val showAlignmentGuide: Boolean = false,
    val isRecordingClip: Boolean = false,
    val torchEnabled: Boolean = false,
    val fps: Float = 0f,
    val processingFps: Float = 0f,
    val inferenceMs: Float = 0f,
    val stage1Ms: Float = 0f,
    val motionScore: Float = 0f,
    val avgSceneLuma: Float = 128f,
    val cpuSavedPct: Int = 96,
    val personCount: Int = 0,
    val carCount: Int = 0,
    val animalCount: Int = 0,
    val digitalZoomRatio: Float = 1.0f,
    val pushSettings: PushSettings = PushSettings(),
    val events: List<DetectionEvent> = emptyList(),
    val statusMessage: String? = null
) {
    val activeProfile: SensitivityProfile
        get() = if (feedSource == FeedSource.CAMERA) cameraProfile else videoProfile

    val selectedRoi: RoiConfig?
        get() = rois.firstOrNull { it.id == selectedRoiId }
}


/**
 * Tracks all vehicle (CAR) sightings across frames to prevent parked/stationary cars from
 * triggering false detections—even when shadows, leaves, or pedestrians pass nearby.
 * Unlocks immediately if a locked parked car actually begins driving away.
 */
class StationaryVehicleFilter {
    private data class Sighting(
        var x0: Float,
        var y0: Float,
        var x1: Float,
        var y1: Float,
        var cx: Float,
        var cy: Float,
        var w: Float,
        var h: Float,
        var anchorCx: Float,
        var anchorCy: Float,
        var anchorW: Float,
        var anchorH: Float,
        var anchorTimeMs: Long,
        val firstSeenMs: Long,
        var lastSeenMs: Long,
        var staticHits: Int,
        var movingStreak: Int,
        var parkedLocked: Boolean
    )

    private val sightings = mutableListOf<Sighting>()

    @Synchronized
    fun clear() {
        sightings.clear()
    }

    @Synchronized
    fun evaluateCar(
        box: DetectionBox,
        boxEnergy: Float,
        nowMs: Long,
        ignoreStationaryCars: Boolean
    ): Boolean {
        if (!ignoreStationaryCars) return true
        sightings.removeAll { nowMs - it.lastSeenMs > 16_000L }

        val cx = (box.x0 + box.x1) * 0.5f
        val cy = (box.y0 + box.y1) * 0.5f
        val bw = (box.x1 - box.x0).coerceAtLeast(0.02f)
        val bh = (box.y1 - box.y0).coerceAtLeast(0.02f)

        val matched = sightings
            .mapNotNull { s ->
                val iou = computeIou(box.x0, box.y0, box.x1, box.y1, s.x0, s.y0, s.x1, s.y1)
                val dist = hypot(cx - s.cx, cy - s.cy)
                if (iou >= 0.50f || dist < 0.055f) Pair(s, iou) else null
            }
            .maxByOrNull { it.second }
            ?.first

        if (matched == null) {
            // Brand new car candidate: pass immediately ONLY if strong core interior pixel motion is present.
            val strongMotion = boxEnergy >= 0.24f
            sightings.add(
                Sighting(
                    x0 = box.x0, y0 = box.y0, x1 = box.x1, y1 = box.y1,
                    cx = cx, cy = cy, w = bw, h = bh,
                    anchorCx = cx, anchorCy = cy, anchorW = bw, anchorH = bh,
                    anchorTimeMs = nowMs, firstSeenMs = nowMs, lastSeenMs = nowMs,
                    staticHits = if (boxEnergy < 0.12f) 1 else 0,
                    movingStreak = if (strongMotion) 1 else 0,
                    parkedLocked = false
                )
            )
            return strongMotion
        }

        val anchorIou = computeIou(
            box.x0, box.y0, box.x1, box.y1,
            matched.anchorCx - matched.anchorW * 0.5f,
            matched.anchorCy - matched.anchorH * 0.5f,
            matched.anchorCx + matched.anchorW * 0.5f,
            matched.anchorCy + matched.anchorH * 0.5f
        )
        val dispFromAnchor = hypot(cx - matched.anchorCx, cy - matched.anchorCy)
        val sizeDelta = max(
            abs(bw - matched.anchorW) / max(0.02f, matched.anchorW),
            abs(bh - matched.anchorH) / max(0.02f, matched.anchorH)
        )

        matched.x0 = box.x0; matched.y0 = box.y0; matched.x1 = box.x1; matched.y1 = box.y1
        matched.cx = cx; matched.cy = cy; matched.w = bw; matched.h = bh
        matched.lastSeenMs = nowMs

        val movedSignificantly = dispFromAnchor >= 0.030f || sizeDelta >= 0.14f || (anchorIou < 0.65f && boxEnergy >= 0.11f)
        if (movedSignificantly && boxEnergy >= 0.095f) {
            // Car genuinely relocated (or a parked car just started driving away!)
            matched.anchorCx = cx
            matched.anchorCy = cy
            matched.anchorW = bw
            matched.anchorH = bh
            matched.anchorTimeMs = nowMs
            matched.parkedLocked = false
            matched.staticHits = 0
            matched.movingStreak += 1
            return true
        }

        // Did the car remain in basically the exact same spot?
        if (dispFromAnchor < 0.024f && sizeDelta < 0.12f) {
            matched.staticHits += 1
            val dweltWithoutRelocation = (nowMs - matched.anchorTimeMs) >= 1100L
            if (dweltWithoutRelocation || matched.staticHits >= 3) {
                matched.parkedLocked = true
                matched.movingStreak = 0
            }
        }

        if (matched.parkedLocked) {
            // Suppress parked car even if adjacent shadows/pedestrians spike boxEnergy temporarily.
            return false
        }

        // Before lock settles (~first 0.8s): still allow a clearly moving car that displaced slightly
        // or exhibits strong body motion across frames.
        return (boxEnergy >= 0.22f && matched.movingStreak >= 1) ||
            (dispFromAnchor >= 0.015f && boxEnergy >= 0.12f)
    }

    private fun computeIou(
        ax0: Float, ay0: Float, ax1: Float, ay1: Float,
        bx0: Float, by0: Float, bx1: Float, by1: Float
    ): Float {
        val ix0 = max(ax0, bx0)
        val iy0 = max(ay0, by0)
        val ix1 = min(ax1, bx1)
        val iy1 = min(ay1, by1)
        val iw = max(0f, ix1 - ix0)
        val ih = max(0f, iy1 - iy0)
        val inter = iw * ih
        if (inter <= 0f) return 0f
        val union = max(1e-6f, (ax1 - ax0) * (ay1 - ay0) + (bx1 - bx0) * (by1 - by0) - inter)
        return inter / union
    }
}

private data class ActiveTrack(
    val id: Int,
    val category: TargetCategory,
    var cx: Float,
    var cy: Float,
    var firstSeenMs: Long,
    var lastSeenMs: Long,
    var lastMotionMs: Long,
    val history: MutableList<Pair<Float, Float>>
)

class XnappiViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private val CALIB_ROI_PALETTE = longArrayOf(0xFF38BDF8, 0xFFF59E0B, 0xFF34D399, 0xFFF472B6, 0xFFA78BFA)

        /**
         * Returns Pair(nightGain, confidenceRelaxOffset) tuned for low-light scenes.
         * In daylight (avgLuma >= 82f) returns (1.0f, 0f) when autoNightBoost is enabled.
         */
        fun computeNightAdaptation(profile: SensitivityProfile, avgLuma: Float): Pair<Float, Float> {
            if (profile.autoNightBoost) {
                if (avgLuma >= 88f) return Pair(1.0f, 0f)
                val gain = (1.0f + ((88f - avgLuma) / 56f) * 1.55f).coerceIn(1.0f, 2.55f)
                val relax = if (avgLuma < 74f) {
                    ((74f - avgLuma) / 52f * 0.22f).coerceIn(0.06f, 0.22f)
                } else 0f
                return Pair(gain, relax)
            }
            val manualGain = profile.nightBoostGain.coerceIn(1.0f, 2.55f)
            val manualRelax = if (manualGain > 1.20f) ((manualGain - 1.0f) * 0.12f).coerceIn(0f, 0.18f) else 0f
            return Pair(manualGain, manualRelax)
        }

        /**
         * Pure full-config + spatial place-learning calibration planner (tested on JVM & device).
         */
        fun buildFullCalibPlan(
            rustBase: AutoCalibResult,
            currentProfile: SensitivityProfile,
            currentRois: List<RoiConfig>,
            observations: List<CalibTargetObs>,
            lumaSamples: List<Float>,
            inferMsSamples: List<Float>,
            sourceTag: String
        ): FullCalibPlan {
            val avgLuma = if (lumaSamples.isNotEmpty()) lumaSamples.average().toFloat() else 128f
            val avgInferMs = if (inferMsSamples.isNotEmpty()) inferMsSamples.average().toFloat() else 38f

            val recNightBoost = avgLuma < 72f
            val recNightGain = if (recNightBoost) {
                (1.0f + ((62f - avgLuma) / 62f) * 0.9f).coerceIn(1.0f, 1.95f)
            } else {
                1.0f
            }

            val recProcFps = if (avgInferMs > 1f) {
                (1000f / (avgInferMs * 1.45f)).roundToInt().coerceIn(8, 25)
            } else {
                currentProfile.processingTargetFps
            }

            if (observations.isEmpty()) {
                val recConf = maxOf(currentProfile.confidenceThreshold, 0.56f)
                val updatedProfile = currentProfile.copy(
                    sensitivity = rustBase.recommendedSensitivity,
                    minAreaPct = rustBase.recommendedMinAreaPct,
                    confidenceThreshold = recConf,
                    autoNightBoost = recNightBoost,
                    nightBoostGain = recNightGain,
                    motionGateEnabled = true,
                    processingTargetFps = recProcFps,
                    calibratedFrom = sourceTag
                )
                val result = rustBase.copy(
                    recommendedConfidence = recConf,
                    recommendedStrideStep = updatedProfile.strideStep,
                    recommendedMinBoxPct = updatedProfile.minBoxSizePct,
                    recommendedMaxBoxPct = updatedProfile.maxBoxSizePct,
                    recommendedProcFps = recProcFps,
                    recommendedDualScale = updatedProfile.enableDualScaleScan,
                    recommendedAutoNightBoost = recNightBoost,
                    recommendedNightGain = recNightGain,
                    observedTargetsCount = 0,
                    learnedZonesCount = 0,
                    summary = "Noise floor calibrated: S${rustBase.recommendedSensitivity}% · Conf ${(recConf * 100).toInt()}% · $recProcFps FPS"
                )
                return FullCalibPlan(result = result, profile = updatedProfile, updatedRois = currentRois)
            }

            val minConf = observations.minOf { it.confidence }
            val recConf = (minConf - 0.08f).coerceIn(0.44f, 0.72f)

            val dimsPct = observations.map { max(it.x1 - it.x0, it.y1 - it.y0) * 100f }
            val minDimPct = dimsPct.minOrNull() ?: 2.0f
            val maxDimPct = dimsPct.maxOrNull() ?: 40f
            val avgDimPct = dimsPct.average().toFloat()

            val recMinBoxPct = (minDimPct * 0.65f).coerceIn(0.8f, 4.5f)
            val recMaxBoxPct = (maxDimPct * 1.45f).coerceIn(45f, 92f)
            val recStride = when {
                avgDimPct < 6f -> 1
                avgDimPct < 18f -> 2
                else -> 3
            }
            val recDualScale = minDimPct < 14f

            // Adjust sensitivity upward slightly if genuine moving targets had gentle motion energy,
            // while still staying clear of rustBase ambient floor
            val minTargetEnergy = observations.minOf { it.motionEnergy }
            val energyFloorSens = when {
                minTargetEnergy < 0.14f -> 82
                minTargetEnergy < 0.25f -> 74
                else -> 64
            }
            val recSens = ((rustBase.recommendedSensitivity + energyFloorSens) / 2).coerceIn(25, 94)

            // Cluster observations spatially into distinct places where real people/cars/animals moved
            data class Cluster(
                var x0: Float,
                var y0: Float,
                var x1: Float,
                var y1: Float,
                val cats: MutableSet<TargetCategory>,
                var count: Int
            )

            val clusters = mutableListOf<Cluster>()
            for (o in observations) {
                val ocx = (o.x0 + o.x1) * 0.5f
                val ocy = (o.y0 + o.y1) * 0.5f
                val match = clusters.firstOrNull { c ->
                    val ccx = (c.x0 + c.x1) * 0.5f
                    val ccy = (c.y0 + c.y1) * 0.5f
                    val overlaps = o.x0 <= c.x1 + 0.08f && o.x1 >= c.x0 - 0.08f &&
                        o.y0 <= c.y1 + 0.08f && o.y1 >= c.y0 - 0.08f
                    overlaps || hypot(ocx - ccx, ocy - ccy) < 0.20f
                }
                if (match != null) {
                    match.x0 = minOf(match.x0, o.x0)
                    match.y0 = minOf(match.y0, o.y0)
                    match.x1 = maxOf(match.x1, o.x1)
                    match.y1 = maxOf(match.y1, o.y1)
                    match.cats.add(o.category)
                    match.count++
                } else {
                    clusters.add(
                        Cluster(
                            x0 = o.x0,
                            y0 = o.y0,
                            x1 = o.x1,
                            y1 = o.y1,
                            cats = mutableSetOf(o.category),
                            count = 1
                        )
                    )
                }
            }

            val topClusters = clusters.sortedByDescending { it.count }.take(4)
            val masks = currentRois.filter { it.isMask }
            val nextStartId = (currentRois.maxOfOrNull { it.id } ?: 0) + 1
            val learnedZones = topClusters.mapIndexed { idx, cl ->
                val cid = nextStartId + idx
                val catLabel = cl.cats.joinToString("+") { it.label }
                RoiConfig(
                    id = cid,
                    name = "Calib $catLabel #${idx + 1}".take(20),
                    x0 = (cl.x0 - 0.05f).coerceIn(0.02f, 0.90f),
                    y0 = (cl.y0 - 0.05f).coerceIn(0.02f, 0.90f),
                    x1 = (cl.x1 + 0.05f).coerceIn(0.08f, 0.98f),
                    y1 = (cl.y1 + 0.05f).coerceIn(0.08f, 0.98f),
                    enabled = true,
                    isMask = false,
                    colorHex = CALIB_ROI_PALETTE[idx % CALIB_ROI_PALETTE.size],
                    useGlobalConfig = false,
                    sensitivity = recSens,
                    minAreaPct = rustBase.recommendedMinAreaPct,
                    confidenceThreshold = recConf,
                    paceFps = recProcFps,
                    detectPerson = cl.cats.contains(TargetCategory.PERSON),
                    detectCar = cl.cats.contains(TargetCategory.CAR),
                    detectAnimal = cl.cats.contains(TargetCategory.ANIMAL),
                    dwellSeconds = currentProfile.dwellSeconds,
                    cooldownSec = 6
                ).normalized()
            }

            // Replace non-mask legacy watch zones with calibrated place zones while preserving user ignore masks
            val updatedRois = masks + learnedZones

            val updatedProfile = currentProfile.copy(
                sensitivity = recSens,
                minAreaPct = rustBase.recommendedMinAreaPct,
                confidenceThreshold = recConf,
                strideStep = recStride,
                minBoxSizePct = recMinBoxPct,
                maxBoxSizePct = recMaxBoxPct,
                enableDualScaleScan = recDualScale,
                autoNightBoost = recNightBoost,
                nightBoostGain = recNightGain,
                motionGateEnabled = true,
                processingTargetFps = recProcFps,
                detectPerson = currentProfile.detectPerson || observations.any { it.category == TargetCategory.PERSON },
                detectCar = currentProfile.detectCar || observations.any { it.category == TargetCategory.CAR },
                detectAnimal = currentProfile.detectAnimal || observations.any { it.category == TargetCategory.ANIMAL },
                calibratedFrom = sourceTag
            )

            val summary = "Learned ${learnedZones.size} place(s) from ${observations.size} target hits · S$recSens% · Conf ${(recConf * 100).toInt()}% · $recProcFps FPS"
            val result = rustBase.copy(
                recommendedSensitivity = recSens,
                recommendedConfidence = recConf,
                recommendedStrideStep = recStride,
                recommendedMinBoxPct = recMinBoxPct,
                recommendedMaxBoxPct = recMaxBoxPct,
                recommendedProcFps = recProcFps,
                recommendedDualScale = recDualScale,
                recommendedAutoNightBoost = recNightBoost,
                recommendedNightGain = recNightGain,
                observedTargetsCount = observations.size,
                learnedZonesCount = learnedZones.size,
                summary = summary
            )
            return FullCalibPlan(result = result, profile = updatedProfile, updatedRois = updatedRois)
        }
    }

    private val store = ProfileStore(application)
    private val profiler = ChipsetProfiler(application)
    private val detector = ObjectDetectorEngine(application)
    private val mediaCapture = MediaCaptureManager(application)
    private val pushManager = PushAlertManager(application)
    private val videoRunner = VideoTestRunner(application)
    private val videoControls = VideoControlHandle()

    private var nativeHandle: Long = 0L
    private var activeBackend: AcceleratorMode = AcceleratorMode.CPU
    private var fastestBenchmarkedBackend: AcceleratorMode = AcceleratorMode.CPU
    private var videoJob: Job? = null
    private var clipStopJob: Job? = null
    private var telemetryJob: Job? = null
    private var videoCaptureRef: VideoCapture<Recorder>? = null

    private var calibFrameCount = 0
    private val calibTargetFrames = 40
    private val calibTargetObs = Collections.synchronizedList(mutableListOf<CalibTargetObs>())
    private val calibLumaSamples = Collections.synchronizedList(mutableListOf<Float>())
    private val calibInferMsSamples = Collections.synchronizedList(mutableListOf<Float>())

    private var lastFeedFrameTsNs = 0L
    private var lastProcFrameTsNs = 0L
    private var lastProcTickTsNs = 0L
    private var lastGlobalAlertMs = 0L
    private val roiLastAlertMs = ConcurrentHashMap<Int, Long>()
    private val roiLastScanNs = ConcurrentHashMap<Int, Long>()

    private var totalFramesProcessed = 0L
    private var skippedAiFrames = 0L
    private var alternateFullFrameScan = false
    private val stationaryCarFilter = StationaryVehicleFilter()
    private var lastStage1Ms = 0f
    private var lastStage2Ms = 0f

    private val isAiRunning = AtomicBoolean(false)
    private val isVideoFrameRunning = AtomicBoolean(false)
    private val isCleared = AtomicBoolean(false)

    // Dedicated single-thread executor for TFLite GPU/NNAPI EGL context affinity (prevents SIGSEGV)
    private val tfliteExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "XnappiTFLiteWorker").apply { isDaemon = true }
    }
    private val tfliteDispatcher = tfliteExecutor.asCoroutineDispatcher()
    private val videoBufLock = Any()
    private val snapLock = Any()

    // Triple-buffered video preview buffers (RenderThread + Compose + decoder never race on setPixels)
    private var videoDispW = 0
    private var videoDispH = 0
    private var videoArgbBuf: IntArray = IntArray(0)
    private var videoBmpRing: Array<Bitmap>? = null
    private var videoRingIdx = 0

    private val toneGenerator: ToneGenerator? by lazy {
        try { ToneGenerator(AudioManager.STREAM_ALARM, 80) } catch (_: Throwable) { null }
    }

    private val heatmapArgbBuffer = IntArray(NativeCore.HEATMAP_W * NativeCore.HEATMAP_H)
    private val heatmapRing = Array(3) {
        Bitmap.createBitmap(NativeCore.HEATMAP_W, NativeCore.HEATMAP_H, Bitmap.Config.ARGB_8888)
    }
    private var heatmapRingIdx = 0

    private var latestSnapshotArgb: IntArray? = null
    private var latestSnapW = 0
    private var latestSnapH = 0

    private val activeTracks = mutableListOf<ActiveTrack>()
    private var nextTrackId = 1

    private val roiPalette = longArrayOf(0xFF38BDF8, 0xFFF59E0B, 0xFF34D399, 0xFFF472B6, 0xFFA78BFA)

    private val initialVideoUri = store.loadSelectedVideoUri()?.let {
        try { Uri.parse(it) } catch (_: Throwable) { null }
    }
    private val _uiState = MutableStateFlow(
        XnappiUiState(
            isArmed = store.loadArmed(),
            feedSource = store.loadFeedSource(),
            selectedVideoUri = initialVideoUri,
            heatmapEnabled = store.loadHeatmapEnabled(),
            heatmapPalette = store.loadHeatmapPalette(),
            heatmapAlpha = store.loadHeatmapAlpha(),
            rois = store.loadRois(),
            selectedRoiId = store.loadSelectedRoiId(),
            tripwire = store.loadTripwire(),
            showTrails = store.loadShowTrails(),
            cameraProfile = store.loadCameraProfile(),
            videoProfile = store.loadVideoProfile(),
            requestedAccelerator = store.loadAcceleratorMode(),
            aiModelMode = store.loadAiModelMode(),
            digitalZoomRatio = store.loadDigitalZoom(),
            pushSettings = store.loadPushSettings(),
            events = store.loadEvents()
        )
    )
    val uiState: StateFlow<XnappiUiState> = _uiState.asStateFlow()

    init {
        videoControls.targetFps.set(_uiState.value.videoProfile.cameraTargetFps)

        viewModelScope.launch(tfliteDispatcher) {
            nativeHandle = try {
                NativeCore.nativeCreateEngine()
            } catch (_: Throwable) {
                0L
            }
            val (winner, summary, details) = detector.benchmarkAndSelectDetailed(_uiState.value.requestedAccelerator, _uiState.value.aiModelMode)
            fastestBenchmarkedBackend = winner
            activeBackend = winner
            profiler.updateBenchmarkSummary(summary, details)
            _uiState.update {
                it.copy(chipsetInfo = profiler.detectChipset(activeBackend))
            }
        }
        if (_uiState.value.feedSource == FeedSource.VIDEO_TEST) {
            startVideoTestLoop(_uiState.value.selectedVideoUri)
        }

        telemetryJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive && !isCleared.get()) {
                val t = profiler.sampleTelemetry(
                    activeDelegate = activeBackend,
                    stage1Ms = lastStage1Ms,
                    stage2Ms = lastStage2Ms,
                    processingFps = _uiState.value.processingFps
                )
                _uiState.update {
                    it.copy(
                        telemetry = t,
                        chipsetInfo = it.chipsetInfo?.copy(
                            thermalStatusLabel = profiler.readThermalLabel(),
                            activeDelegate = activeBackend
                        )
                    )
                }
                delay(750)
            }
        }
    }

    fun attachVideoCapture(vc: VideoCapture<Recorder>?) {
        videoCaptureRef = vc
    }

    fun toggleHideAllUi() {
        _uiState.update { it.copy(hideAllUi = !it.hideAllUi, drawRoiMode = false) }
    }

    fun toggleArmed() {
        val next = !_uiState.value.isArmed
        store.saveArmed(next)
        _uiState.update { it.copy(isArmed = next, detections = emptyList()) }
    }

    fun toggleTorch() {
        _uiState.update { it.copy(torchEnabled = !it.torchEnabled) }
    }

    fun toggleHeatmap() {
        val next = !_uiState.value.heatmapEnabled
        store.saveHeatmapEnabled(next)
        _uiState.update { it.copy(heatmapEnabled = next) }
    }

    fun setHeatmapPalette(palette: HeatmapPalette) {
        store.saveHeatmapPalette(palette)
        _uiState.update { it.copy(heatmapPalette = palette) }
    }

    fun setHeatmapAlpha(alpha: Float) {
        val clamped = alpha.coerceIn(0.15f, 1.0f)
        store.saveHeatmapAlpha(clamped)
        _uiState.update { it.copy(heatmapAlpha = clamped) }
    }

    fun toggleShowTrails() {
        val next = !_uiState.value.showTrails
        store.saveShowTrails(next)
        _uiState.update { it.copy(showTrails = next) }
    }

    fun toggleTripwire() {
        val cur = _uiState.value.tripwire
        val next = cur.copy(enabled = !cur.enabled)
        store.saveTripwire(next)
        _uiState.update {
            it.copy(
                tripwire = next,
                statusMessage = if (next.enabled) "Tripwire active — drag endpoints on screen" else "Tripwire disabled"
            )
        }
    }

    fun setTripwireDirection(dir: TripwireDirection) {
        val next = _uiState.value.tripwire.copy(direction = dir)
        store.saveTripwire(next)
        _uiState.update { it.copy(tripwire = next) }
    }

    fun updateTripwireEndpoints(x0: Float, y0: Float, x1: Float, y1: Float) {
        val next = _uiState.value.tripwire.copy(
            x0 = x0.coerceIn(0.03f, 0.97f),
            y0 = y0.coerceIn(0.03f, 0.97f),
            x1 = x1.coerceIn(0.03f, 0.97f),
            y1 = y1.coerceIn(0.03f, 0.97f)
        )
        store.saveTripwire(next)
        _uiState.update { it.copy(tripwire = next) }
    }

    fun resetTripwireCounter() {
        val next = _uiState.value.tripwire.copy(crossingCount = 0)
        store.saveTripwire(next)
        _uiState.update { it.copy(tripwire = next) }
    }

    fun resetDetectionCounters() {
        _uiState.update { it.copy(personCount = 0, carCount = 0, animalCount = 0, statusMessage = "Target counters reset") }
    }

    fun toggleDrawRoiMode() {
        _uiState.update {
            it.copy(
                drawRoiMode = !it.drawRoiMode,
                statusMessage = if (!it.drawRoiMode) "Drag anywhere on video to draw a new Watch ROI" else null
            )
        }
    }

    fun selectRoi(id: Int?) {
        store.saveSelectedRoiId(id)
        _uiState.update { it.copy(selectedRoiId = id) }
    }

    fun dismissAlignmentGuide() {
        _uiState.update { it.copy(showAlignmentGuide = false) }
    }

    fun addRoi(x0: Float, y0: Float, x1: Float, y1: Float, isMask: Boolean = false) {
        val current = _uiState.value.rois
        val activeProf = _uiState.value.activeProfile
        val nextId = (current.maxOfOrNull { it.id } ?: 0) + 1
        val color = if (isMask) 0xFFEF4444 else roiPalette[(nextId - 1) % roiPalette.size]
        val roi = RoiConfig(
            id = nextId,
            name = if (isMask) "Mask $nextId" else "Zone $nextId",
            x0 = x0,
            y0 = y0,
            x1 = x1,
            y1 = y1,
            enabled = true,
            isMask = isMask,
            colorHex = color,
            useGlobalConfig = true,
            sensitivity = activeProf.sensitivity,
            minAreaPct = activeProf.minAreaPct,
            confidenceThreshold = activeProf.confidenceThreshold,
            paceFps = activeProf.processingTargetFps,
            detectPerson = activeProf.detectPerson,
            detectCar = activeProf.detectCar,
            detectAnimal = activeProf.detectAnimal,
            dwellSeconds = activeProf.dwellSeconds
        ).normalized()
        val updated = current + roi
        store.saveRois(updated)
        _uiState.update {
            it.copy(
                rois = updated,
                selectedRoiId = roi.id,
                drawRoiMode = false,
                statusMessage = "Added ${roi.name}"
            )
        }
    }

    fun updateRoiGeometry(id: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
        val updated = _uiState.value.rois.map { r ->
            if (r.id == id) r.copy(x0 = x0, y0 = y0, x1 = x1, y1 = y1).normalized() else r
        }
        store.saveRois(updated)
        _uiState.update { it.copy(rois = updated) }
    }

    fun updateRoiConfig(id: Int, transform: (RoiConfig) -> RoiConfig) {
        val updated = _uiState.value.rois.map { r ->
            if (r.id == id) transform(r).normalized() else r
        }
        store.saveRois(updated)
        _uiState.update { it.copy(rois = updated) }
    }

    fun copyGlobalToRoi(id: Int) {
        val g = _uiState.value.activeProfile
        updateRoiConfig(id) { r ->
            r.copy(
                useGlobalConfig = false,
                sensitivity = g.sensitivity,
                minAreaPct = g.minAreaPct,
                confidenceThreshold = g.confidenceThreshold,
                paceFps = g.processingTargetFps,
                detectPerson = g.detectPerson,
                detectCar = g.detectCar,
                detectAnimal = g.detectAnimal,
                dwellSeconds = g.dwellSeconds
            )
        }
    }

    fun syncGlobalToAllWatchRois() {
        val g = _uiState.value.activeProfile
        val updated = _uiState.value.rois.map { r ->
            if (!r.isMask) {
                r.copy(
                    useGlobalConfig = true,
                    sensitivity = g.sensitivity,
                    minAreaPct = g.minAreaPct,
                    confidenceThreshold = g.confidenceThreshold,
                    paceFps = g.processingTargetFps,
                    detectPerson = g.detectPerson,
                    detectCar = g.detectCar,
                    detectAnimal = g.detectAnimal,
                    dwellSeconds = g.dwellSeconds
                ).normalized()
            } else r
        }
        store.saveRois(updated)
        _uiState.update {
            it.copy(
                rois = updated,
                statusMessage = "Synced Global threshold (${(g.confidenceThreshold * 100).toInt()}%) & rules to all Watch Zones"
            )
        }
    }

    fun toggleRoiEnabled(id: Int) {
        val updated = _uiState.value.rois.map { r ->
            if (r.id == id) r.copy(enabled = !r.enabled) else r
        }
        store.saveRois(updated)
        _uiState.update { it.copy(rois = updated) }
    }

    fun toggleRoiMask(id: Int) {
        val updated = _uiState.value.rois.map { r ->
            if (r.id == id) {
                val nowMask = !r.isMask
                r.copy(
                    isMask = nowMask,
                    colorHex = if (nowMask) 0xFFEF4444 else roiPalette[(r.id - 1).coerceAtLeast(0) % roiPalette.size]
                )
            } else r
        }
        store.saveRois(updated)
        _uiState.update { it.copy(rois = updated) }
    }

    fun deleteRoi(id: Int) {
        val updated = _uiState.value.rois.filterNot { it.id == id }
        store.saveRois(updated)
        _uiState.update {
            it.copy(
                rois = updated,
                selectedRoiId = if (it.selectedRoiId == id) updated.firstOrNull()?.id else it.selectedRoiId
            )
        }
    }

    fun updateActiveProfile(transform: (SensitivityProfile) -> SensitivityProfile) {
        _uiState.update { state ->
            if (state.feedSource == FeedSource.CAMERA) {
                val next = transform(state.cameraProfile)
                store.saveCameraProfile(next)
                state.copy(cameraProfile = next)
            } else {
                val next = transform(state.videoProfile)
                videoControls.targetFps.set(next.cameraTargetFps)
                store.saveVideoProfile(next)
                state.copy(videoProfile = next)
            }
        }
    }

    fun setCameraTargetFps(fps: Int) {
        val clamped = fps.coerceIn(15, 60)
        updateActiveProfile { it.copy(cameraTargetFps = clamped) }
    }

    fun setProcessingTargetFps(fps: Int) {
        val clamped = fps.coerceIn(1, 30)
        updateActiveProfile { it.copy(processingTargetFps = clamped) }
    }

    fun setAnalysisResolution(res: AnalysisResolution) {
        updateActiveProfile { it.copy(analysisResolution = res) }
    }

    fun toggleFrontCamera() {
        stationaryCarFilter.clear()
        activeTracks.clear()
        val willBeFront = !_uiState.value.cameraProfile.useFrontCamera
        val nextCam = _uiState.value.cameraProfile.copy(useFrontCamera = willBeFront)
        store.saveCameraProfile(nextCam)
        _uiState.update {
            it.copy(
                cameraProfile = nextCam,
                torchEnabled = if (willBeFront) false else it.torchEnabled,
                statusMessage = if (willBeFront) "Switched to Front Camera" else "Switched to Rear 50m Camera"
            )
        }
    }

    fun setExposureEv(ev: Int) {
        updateActiveProfile { it.copy(exposureEv = ev.coerceIn(-4, 4)) }
    }

    fun setAiModelMode(mode: AiModelMode) {
        store.saveAiModelMode(mode)
        _uiState.update { it.copy(aiModelMode = mode) }
        runComputeBenchmark(_uiState.value.requestedAccelerator, mode)
    }

    fun setAcceleratorMode(mode: AcceleratorMode) {
        store.saveAcceleratorMode(mode)
        _uiState.update { it.copy(requestedAccelerator = mode) }
        runComputeBenchmark(mode, _uiState.value.aiModelMode)
    }

    fun runComputeBenchmark(
        mode: AcceleratorMode = _uiState.value.requestedAccelerator,
        modelMode: AiModelMode = _uiState.value.aiModelMode
    ) {
        viewModelScope.launch(tfliteDispatcher) {
            val (winner, summary, details) = detector.benchmarkAndSelectDetailed(mode, modelMode)
            fastestBenchmarkedBackend = winner
            activeBackend = winner
            profiler.updateBenchmarkSummary(summary, details)
            val winResult = details.firstOrNull { it.isSelected }
            val msTxt = if (winResult != null && winResult.supported) "${winResult.avgMs.toInt()}ms" else ""
            _uiState.update {
                it.copy(
                    chipsetInfo = profiler.detectChipset(activeBackend),
                    statusMessage = "Selected ${activeBackend.label} $msTxt"
                )
            }
        }
    }

    fun setDigitalZoomRatio(zoom: Float) {
        val z = zoom.coerceIn(1.0f, 4.0f)
        store.saveDigitalZoom(z)
        _uiState.update { it.copy(digitalZoomRatio = z) }
    }

    fun updatePushSettings(transform: (PushSettings) -> PushSettings) {
        _uiState.update { state ->
            val next = transform(state.pushSettings)
            store.savePushSettings(next)
            state.copy(pushSettings = next)
        }
    }

    fun sendTestPushAlert() {
        val settings = _uiState.value.pushSettings
        val testBox = DetectionBox(
            category = TargetCategory.PERSON,
            rawLabel = "person (test)",
            confidence = 0.94f,
            x0 = 0.35f,
            y0 = 0.35f,
            x1 = 0.55f,
            y1 = 0.72f,
            estimatedMeters = 22,
            roiId = 1,
            trackId = 99
        )
        pushManager.sendLocalNotification(testBox, "Test Alert", null)
        if (settings.remoteNtfyTopic.isNotBlank() || settings.customWebhookUrl.isNotBlank()) {
            viewModelScope.launch {
                pushManager.dispatchRemotePush(settings, testBox, "Test Alert", null)
            }
        }
        _uiState.update { it.copy(statusMessage = "Test alert dispatched") }
    }

    fun captureManualSnapshot() {
        val snapCopy: IntArray?
        val w: Int
        val h: Int
        synchronized(snapLock) {
            snapCopy = latestSnapshotArgb?.copyOf()
            w = latestSnapW
            h = latestSnapH
        }
        if (snapCopy == null || w <= 0 || h <= 0 || snapCopy.size < w * h) {
            _uiState.update { it.copy(statusMessage = "Wait for a frame to capture snapshot") }
            return
        }
        val state = _uiState.value
        val bmp = Bitmap.createBitmap(snapCopy, w, h, Bitmap.Config.ARGB_8888)
        val annotated = mediaCapture.renderAnnotatedSnapshot(bmp, state.detections, state.rois)
        val uri = mediaCapture.saveSnapshotToLocation(annotated, "manual", state.pushSettings)?.toString()
        if (uri != null) {
            val now = System.currentTimeMillis()
            val topBox = state.detections.maxByOrNull { it.confidence }
            val manualEvent = DetectionEvent(
                id = now,
                timestampMs = now,
                category = topBox?.category ?: TargetCategory.PERSON,
                rawLabel = topBox?.rawLabel ?: "Manual Capture",
                confidence = topBox?.confidence ?: 1.0f,
                roiName = "Snapshot",
                estimatedMeters = topBox?.estimatedMeters ?: 10,
                source = if (state.feedSource == FeedSource.CAMERA) "Camera Snap" else "Video Snap",
                imageUri = uri
            )
            _uiState.update { s ->
                val updated = (listOf(manualEvent) + s.events).take(80)
                store.saveEvents(updated)
                s.copy(
                    events = updated,
                    statusMessage = "Snapshot saved (${s.pushSettings.saveLocationMode.label})"
                )
            }
        } else {
            _uiState.update { it.copy(statusMessage = "Snapshot save failed") }
        }
    }

    fun setSaveLocationMode(mode: SaveLocationMode) {
        updatePushSettings { it.copy(saveLocationMode = mode) }
    }

    fun setCustomSaveFolder(treeUri: Uri, label: String) {
        updatePushSettings {
            it.copy(
                saveLocationMode = SaveLocationMode.CUSTOM_FOLDER,
                customFolderUri = treeUri.toString(),
                customFolderLabel = label
            )
        }
        _uiState.update { it.copy(statusMessage = "Save folder set to $label") }
    }

    fun deleteEvent(eventId: Long) {
        _uiState.update { s ->
            val updated = s.events.filterNot { it.id == eventId }
            store.saveEvents(updated)
            s.copy(events = updated)
        }
    }

    fun loadEventThumbnail(uriStr: String?, isVideo: Boolean): Bitmap? {
        return if (isVideo) {
            mediaCapture.loadVideoThumbnail(uriStr)
        } else {
            mediaCapture.loadBitmapFromUri(uriStr, maxDim = 480)
        }
    }

    fun loadFullEventBitmap(uriStr: String?): Bitmap? =
        mediaCapture.loadBitmapFromUri(uriStr, maxDim = 1600)

    fun flushSettingsToDisk() {
        store.flushBlocking()
    }

    // Video Transport Controls
    fun toggleVideoPlayPause() {
        val next = !videoControls.isPlaying.get()
        videoControls.isPlaying.set(next)
        _uiState.update { it.copy(videoPlayback = it.videoPlayback.copy(isPlaying = next)) }
    }

    fun toggleVideoLoop() {
        val next = !videoControls.loopEnabled.get()
        videoControls.loopEnabled.set(next)
        _uiState.update { it.copy(videoPlayback = it.videoPlayback.copy(loopEnabled = next)) }
    }

    fun setVideoSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        videoControls.speedMultiplier.set(clamped)
        _uiState.update { it.copy(videoPlayback = it.videoPlayback.copy(speedMultiplier = clamped)) }
    }

    fun stepVideoFrame() {
        videoControls.isPlaying.set(false)
        videoControls.stepOneFrame.set(true)
        _uiState.update { it.copy(videoPlayback = it.videoPlayback.copy(isPlaying = false)) }
    }

    fun seekVideoTo(posMs: Long) {
        stationaryCarFilter.clear()
        videoControls.pendingSeekMs.set(posMs.coerceAtLeast(0L))
        _uiState.update { it.copy(videoPlayback = it.videoPlayback.copy(positionMs = posMs)) }
    }

    fun switchFeedSource(source: FeedSource, videoUri: Uri? = _uiState.value.selectedVideoUri) {
        if (nativeHandle != 0L) {
            NativeCore.nativeResetBackground(nativeHandle)
        }
        activeTracks.clear()
        stationaryCarFilter.clear()
        roiLastScanNs.clear()
        lastFeedFrameTsNs = 0L
        lastProcFrameTsNs = 0L
        store.saveFeedSource(source)
        store.saveSelectedVideoUri(videoUri?.toString())
        if (source == FeedSource.CAMERA) {
            videoJob?.cancel()
            videoJob = null
            _uiState.update {
                it.copy(
                    feedSource = FeedSource.CAMERA,
                    videoFrame = null,
                    detections = emptyList(),
                    trackTrails = emptyList(),
                    activeCropRect = null,
                    fps = 0f,
                    processingFps = 0f
                )
            }
        } else {
            videoControls.isPlaying.set(true)
            videoControls.targetFps.set(_uiState.value.videoProfile.cameraTargetFps)
            _uiState.update {
                it.copy(
                    feedSource = FeedSource.VIDEO_TEST,
                    selectedVideoUri = videoUri,
                    showAlignmentGuide = false,
                    videoFrame = if (videoUri == null) null else it.videoFrame,
                    videoPlayback = VideoPlaybackState(
                        isPlaying = videoUri != null,
                        loopEnabled = videoControls.loopEnabled.get(),
                        speedMultiplier = videoControls.speedMultiplier.get(),
                        decoderBackend = if (videoUri == null) "No Video" else "Hardware Decoder"
                    ),
                    detections = emptyList(),
                    trackTrails = emptyList(),
                    activeCropRect = null,
                    fps = 0f,
                    processingFps = 0f
                )
            }
            startVideoTestLoop(videoUri)
        }
    }

    fun selectTestVideoUri(uri: Uri?) {
        switchFeedSource(FeedSource.VIDEO_TEST, uri)
    }

    private fun startVideoTestLoop(uri: Uri?) {
        val prev = videoJob
        videoJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                prev?.cancelAndJoin()
            } catch (_: Throwable) {}
            if (!isActive || isCleared.get() || uri == null) return@launch
            videoRunner.streamFrames(uri, videoControls) { frame ->
                if (!isActive || isCleared.get()) return@streamFrames
                when (frame) {
                    is VideoDecodedFrame.YuvFrame -> analyzeVideoYuvFrame(frame)
                    is VideoDecodedFrame.ArgbFrame -> analyzeVideoArgbFrame(frame)
                }
            }
        }
    }

    fun startAutoCalibration() {
        if (nativeHandle == 0L) return
        NativeCore.nativeClearCalibrationSamples(nativeHandle)
        calibFrameCount = 0
        calibTargetObs.clear()
        calibLumaSamples.clear()
        calibInferMsSamples.clear()
        _uiState.update {
            it.copy(
                isCalibrating = true,
                calibrationProgress = 0f,
                calibrationStatusNote = "Analyzing scene noise & learning target places...",
                showTransferReady = false,
                statusMessage = "Smart Auto-Calibration active — keep people/cars/animals moving in target spot"
            )
        }
    }

    fun applyCalibrationToAllRois() {
        val cal = _uiState.value.lastCalibResult ?: return
        val updated = _uiState.value.rois.map { r ->
            if (!r.isMask) {
                r.copy(
                    useGlobalConfig = false,
                    sensitivity = cal.recommendedSensitivity,
                    minAreaPct = cal.recommendedMinAreaPct,
                    confidenceThreshold = cal.recommendedConfidence,
                    paceFps = cal.recommendedProcFps
                ).normalized()
            } else r
        }
        store.saveRois(updated)
        _uiState.update {
            it.copy(
                rois = updated,
                statusMessage = "Applied S${cal.recommendedSensitivity}% · Conf ${(cal.recommendedConfidence * 100).toInt()}% to all Watch ROIs"
            )
        }
    }

    fun transferVideoCalibrationToCamera(switchToLiveCamera: Boolean = true) {
        val vp = _uiState.value.videoProfile.copy(calibratedFrom = "Transferred from Video")
        store.saveCameraProfile(vp)
        store.saveRois(_uiState.value.rois)
        store.saveTripwire(_uiState.value.tripwire)
        val watchCount = _uiState.value.rois.count { it.enabled && !it.isMask }
        _uiState.update {
            it.copy(
                cameraProfile = vp,
                showTransferReady = false,
                showAlignmentGuide = true,
                statusMessage = "Transferred all configs & $watchCount place ROI(s) to Live Camera — align camera view"
            )
        }
        if (switchToLiveCamera && _uiState.value.feedSource != FeedSource.CAMERA) {
            switchFeedSource(FeedSource.CAMERA)
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun clearEvents() {
        store.saveEvents(emptyList())
        _uiState.update { it.copy(events = emptyList()) }
    }

    private fun buildScanActiveFlags(rois: List<RoiConfig>, nowNs: Long): BooleanArray {
        return BooleanArray(rois.size) { idx ->
            val roi = rois[idx]
            if (!roi.enabled || roi.isMask) {
                false
            } else {
                val intervalNs = 1_000_000_000L / roi.paceFps.coerceIn(1, 30)
                val last = roiLastScanNs[roi.id] ?: 0L
                if (nowNs - last >= intervalNs) {
                    roiLastScanNs[roi.id] = nowNs
                    true
                } else {
                    false
                }
            }
        }
    }

    private fun shouldProcessNow(profile: SensitivityProfile, nowNs: Long): Boolean {
        val minIntervalNs = 1_000_000_000L / profile.processingTargetFps.coerceIn(1, 30)
        return if (nowNs - lastProcTickTsNs >= minIntervalNs) {
            lastProcTickTsNs = nowNs
            true
        } else {
            false
        }
    }

    private fun filterBoxesByMotionGate(
        boxes: List<DetectionBox>,
        profile: SensitivityProfile,
        nowMs: Long,
        avgLuma: Float = 128f
    ): List<DetectionBox> {
        if (nativeHandle == 0L) return boxes
        val isNight = profile.autoNightBoost && avgLuma < 74f
        val energyCutoff = if (isNight) 0.036f else 0.065f
        val graceMs = if (isNight) 1200L else 800L
        return boxes.filter { b ->
            val boxEnergy = NativeCore.nativeGetBoxMotionEnergy(nativeHandle, b.x0, b.y0, b.x1, b.y1)
            if (b.category == TargetCategory.CAR && profile.ignoreStationaryCars) {
                if (!stationaryCarFilter.evaluateCar(b, boxEnergy, nowMs, true)) {
                    return@filter false
                }
            }
            if (!profile.motionGateEnabled) {
                return@filter true
            }
            if (boxEnergy >= energyCutoff) {
                true
            } else if (b.category == TargetCategory.CAR && profile.ignoreStationaryCars) {
                false
            } else {
                val cx = (b.x0 + b.x1) * 0.5f
                val cy = (b.y0 + b.y1) * 0.5f
                synchronized(activeTracks) {
                    activeTracks.any { tr ->
                        tr.category == b.category &&
                            hypot(tr.cx - cx, tr.cy - cy) < 0.15f &&
                            (nowMs - tr.lastMotionMs <= graceMs)
                    }
                }
            }
        }
    }

    fun analyzeCameraImage(imageProxy: ImageProxy) {
        if (_uiState.value.feedSource != FeedSource.CAMERA) {
            imageProxy.close()
            return
        }
        try {
            if (nativeHandle == 0L || imageProxy.planes.size < 3) return
            val state = _uiState.value
            val profile = state.cameraProfile
            val nowNs = SystemClock.elapsedRealtimeNanos()
            updateFeedFps(nowNs)

            if (!shouldProcessNow(profile, nowNs)) {
                return
            }
            updateProcFps(nowNs)
            totalFramesProcessed++

            val yPlane = imageProxy.planes[0]
            val uPlane = imageProxy.planes[1]
            val vPlane = imageProxy.planes[2]
            val w = imageProxy.width
            val h = imageProxy.height
            val rot = imageProxy.imageInfo.rotationDegrees

            val rois = state.rois
            val scanFlags = buildScanActiveFlags(rois, nowNs)
            val roiFlat = NativeCore.flattenRois(rois, profile, scanFlags)

            val yOff = yPlane.buffer.position()
            val uOff = uPlane.buffer.position()
            val vOff = vPlane.buffer.position()

            val rawMotion = NativeCore.nativeAnalyzeYPlane(
                nativeHandle,
                yPlane.buffer,
                yOff,
                w,
                h,
                yPlane.rowStride,
                rot,
                roiFlat,
                profile.sensitivity,
                profile.minAreaPct,
                profile.strideStep
            )
            val motion = NativeCore.parseMotionAnalysis(rawMotion, rois.size)
            lastStage1Ms = motion.stage1Ms
            val hmapBmp = if (state.heatmapEnabled && !state.hideAllUi) refreshHeatmapBitmap(state.heatmapPalette) else null
            updateStage1Ui(motion, hmapBmp)

            if (state.isCalibrating) {
                NativeCore.nativeAddCalibrationSampleY(
                    nativeHandle, yPlane.buffer, yOff, w, h, yPlane.rowStride, rot, roiFlat
                )
                calibLumaSamples.add(motion.avgLuma)
                if (motion.maxMotionScore > 0.03f && calibTargetObs.size < 45 && isAiRunning.compareAndSet(false, true)) {
                    val useFullProbe = (calibFrameCount % 2 == 0)
                    val px0 = if (useFullProbe) 0f else motion.cropX0
                    val py0 = if (useFullProbe) 0f else motion.cropY0
                    val px1 = if (useFullProbe) 1f else motion.cropX1
                    val py1 = if (useFullProbe) 1f else motion.cropY1
                    synchronized(detector.rgbBufferLock) {
                        val (probeGain, _) = computeNightAdaptation(profile, motion.avgLuma)
                        NativeCore.nativeExtractYuvCropToRgb(
                            yPlane.buffer, yOff, uPlane.buffer, uOff, vPlane.buffer, vOff,
                            w, h, yPlane.rowStride, uPlane.rowStride, uPlane.pixelStride,
                            rot, px0, py0, px1, py1, probeGain,
                            detector.rgbInputBuffer, detector.activeInputSize
                        )
                        detector.snapshotRgbBufferIntoWorker()
                    }
                    viewModelScope.launch(tfliteDispatcher) {
                        try {
                            runCalibrationDiscoveryProbe(px0, py0, px1, py1, profile, rois, motion.avgLuma)
                        } finally {
                            isAiRunning.set(false)
                        }
                    }
                }
                advanceCalibrationStep(isVideo = false)
                return
            }

            if (!state.isArmed || !motion.triggered) {
                skippedAiFrames++
                if (motion.maxMotionScore < 0.04f && !isAiRunning.get()) {
                    pruneStaleDetections(profile.detectionHoldMs)
                }
                return
            }

            if (!isAiRunning.compareAndSet(false, true)) {
                return
            }

            val (nightGain, nightRelax) = computeNightAdaptation(profile, motion.avgLuma)

            val useFullScan = profile.enableDualScaleScan && alternateFullFrameScan
            val cx0 = if (useFullScan) 0f else motion.cropX0
            val cy0 = if (useFullScan) 0f else motion.cropY0
            val cx1 = if (useFullScan) 1f else motion.cropX1
            val cy1 = if (useFullScan) 1f else motion.cropY1

            synchronized(detector.rgbBufferLock) {
                NativeCore.nativeExtractYuvCropToRgb(
                    yPlane.buffer, yOff, uPlane.buffer, uOff, vPlane.buffer, vOff,
                    w, h, yPlane.rowStride, uPlane.rowStride, uPlane.pixelStride,
                    rot, cx0, cy0, cx1, cy1, nightGain,
                    detector.rgbInputBuffer, detector.activeInputSize
                )
                detector.snapshotRgbBufferIntoWorker()
            }

            val snapW = if (rot == 90 || rot == 270) h else w
            val snapH = if (rot == 90 || rot == 270) w else h
            val snapshotArgb = IntArray(snapW * snapH)
            NativeCore.nativeYuvToArgbRotated(
                yPlane.buffer, yOff, uPlane.buffer, uOff, vPlane.buffer, vOff,
                w, h, yPlane.rowStride, uPlane.rowStride, uPlane.pixelStride,
                rot, snapW, snapH, snapshotArgb
            )
            synchronized(snapLock) {
                latestSnapshotArgb = snapshotArgb
                latestSnapW = snapW
                latestSnapH = snapH
            }

            val triggeredRoiId = motion.triggeredRoiId
            viewModelScope.launch(tfliteDispatcher) {
                try {
                    val (roiFilteredBoxes, inferMs) = detector.detectFromWorkerBuffer(
                        cx0, cy0, cx1, cy1, triggeredRoiId, profile, allRois = rois,
                        confidenceRelaxOffset = nightRelax
                    )
                    val gatedBoxes = filterBoxesByMotionGate(roiFilteredBoxes, profile, System.currentTimeMillis(), motion.avgLuma)
                    alternateFullFrameScan = profile.enableDualScaleScan && gatedBoxes.isEmpty() && !useFullScan
                    processStage2Results(
                        boxes = gatedBoxes,
                        inferMs = inferMs,
                        cropRect = floatArrayOf(cx0, cy0, cx1, cy1),
                        profile = profile,
                        rois = rois,
                        snapshotArgb = snapshotArgb,
                        snapW = snapW,
                        snapH = snapH,
                        sourceLabel = "Camera",
                        fallbackRoiId = triggeredRoiId,
                        allowVideoClip = true,
                        confidenceRelaxOffset = nightRelax
                    )
                } finally {
                    isAiRunning.set(false)
                }
            }
        } finally {
            imageProxy.close()
        }
    }

    private fun ensureVideoDispBuffersLocked(srcW: Int, srcH: Int, rot: Int): Pair<Int, Int> {
        val rawDispW = if (rot == 90 || rot == 270) srcH else srcW
        val rawDispH = if (rot == 90 || rot == 270) srcW else srcH
        val targetW = rawDispW.coerceIn(64, 640)
        val targetH = ((rawDispH.toFloat() / rawDispW.coerceAtLeast(1)) * targetW).toInt().coerceIn(64, 1140)
        if (targetW != videoDispW || targetH != videoDispH || videoBmpRing == null) {
            videoDispW = targetW
            videoDispH = targetH
            videoArgbBuf = IntArray(targetW * targetH)
            videoBmpRing = Array(3) { Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888) }
        }
        return Pair(targetW, targetH)
    }

    private fun analyzeVideoYuvFrame(frame: VideoDecodedFrame.YuvFrame) {
        if (isCleared.get() || nativeHandle == 0L || !isVideoFrameRunning.compareAndSet(false, true)) {
            return
        }
        try {
            val state = _uiState.value
            if (state.feedSource != FeedSource.VIDEO_TEST) return
            val profile = state.videoProfile
            val nowNs = SystemClock.elapsedRealtimeNanos()
            updateFeedFps(nowNs)

            val img = frame.image
            if (img.planes.size < 3 || img.width < 16 || img.height < 16) return
            val yPlane = img.planes[0]
            val uPlane = img.planes[1]
            val vPlane = img.planes[2]
            if (!yPlane.buffer.isDirect || !uPlane.buffer.isDirect || !vPlane.buffer.isDirect) return

            val yOff = yPlane.buffer.position()
            val uOff = uPlane.buffer.position()
            val vOff = vPlane.buffer.position()
            val w = img.width
            val h = img.height
            val rot = frame.rotationDeg

            val dispBmp: Bitmap
            val outW: Int
            val outH: Int
            val snapCopy: IntArray
            synchronized(videoBufLock) {
                val dims = ensureVideoDispBuffersLocked(w, h, rot)
                outW = dims.first
                outH = dims.second
                NativeCore.nativeYuvToArgbRotated(
                    yPlane.buffer, yOff, uPlane.buffer, uOff, vPlane.buffer, vOff,
                    w, h, yPlane.rowStride, uPlane.rowStride, uPlane.pixelStride,
                    rot, outW, outH, videoArgbBuf
                )
                val ring = videoBmpRing!!
                dispBmp = ring[videoRingIdx % 3]
                videoRingIdx++
                dispBmp.setPixels(videoArgbBuf, 0, outW, 0, 0, outW, outH)
                snapCopy = videoArgbBuf.copyOf()
            }
            synchronized(snapLock) {
                latestSnapshotArgb = snapCopy
                latestSnapW = outW
                latestSnapH = outH
            }

            _uiState.update {
                it.copy(
                    videoFrame = dispBmp,
                    videoPlayback = it.videoPlayback.copy(
                        positionMs = frame.positionMs,
                        durationMs = frame.durationMs,
                        decoderBackend = frame.decoderBackend,
                        videoWidth = outW,
                        videoHeight = outH
                    )
                )
            }

            if (!shouldProcessNow(profile, nowNs)) {
                return
            }
            updateProcFps(nowNs)
            totalFramesProcessed++

            val rois = state.rois
            val scanFlags = buildScanActiveFlags(rois, nowNs)
            val roiFlat = NativeCore.flattenRois(rois, profile, scanFlags)

            val rawMotion = NativeCore.nativeAnalyzeYPlane(
                nativeHandle,
                yPlane.buffer, yOff, w, h, yPlane.rowStride, rot,
                roiFlat, profile.sensitivity, profile.minAreaPct, profile.strideStep
            )
            val motion = NativeCore.parseMotionAnalysis(rawMotion, rois.size)
            lastStage1Ms = motion.stage1Ms
            val hmapBmp = if (state.heatmapEnabled && !state.hideAllUi) refreshHeatmapBitmap(state.heatmapPalette) else null
            updateStage1Ui(motion, hmapBmp, videoFrame = dispBmp)

            if (state.isCalibrating) {
                NativeCore.nativeAddCalibrationSampleY(
                    nativeHandle, yPlane.buffer, yOff, w, h, yPlane.rowStride, rot, roiFlat
                )
                calibLumaSamples.add(motion.avgLuma)
                if (motion.maxMotionScore > 0.03f && calibTargetObs.size < 45 && isAiRunning.compareAndSet(false, true)) {
                    val useFullProbe = (calibFrameCount % 2 == 0)
                    val px0 = if (useFullProbe) 0f else motion.cropX0
                    val py0 = if (useFullProbe) 0f else motion.cropY0
                    val px1 = if (useFullProbe) 1f else motion.cropX1
                    val py1 = if (useFullProbe) 1f else motion.cropY1
                    synchronized(detector.rgbBufferLock) {
                        val (probeGain, _) = computeNightAdaptation(profile, motion.avgLuma)
                        NativeCore.nativeExtractYuvCropToRgb(
                            yPlane.buffer, yOff, uPlane.buffer, uOff, vPlane.buffer, vOff,
                            w, h, yPlane.rowStride, uPlane.rowStride, uPlane.pixelStride,
                            rot, px0, py0, px1, py1, probeGain,
                            detector.rgbInputBuffer, detector.activeInputSize
                        )
                        detector.snapshotRgbBufferIntoWorker()
                    }
                    viewModelScope.launch(tfliteDispatcher) {
                        try {
                            runCalibrationDiscoveryProbe(px0, py0, px1, py1, profile, rois, motion.avgLuma)
                        } finally {
                            isAiRunning.set(false)
                        }
                    }
                }
                advanceCalibrationStep(isVideo = true)
                return
            }

            if (!state.isArmed || !motion.triggered) {
                skippedAiFrames++
                if (motion.maxMotionScore < 0.04f && !isAiRunning.get()) {
                    pruneStaleDetections(profile.detectionHoldMs)
                }
                return
            }

            if (!isAiRunning.compareAndSet(false, true)) {
                return
            }

            val (nightGain, nightRelax) = computeNightAdaptation(profile, motion.avgLuma)

            val useFullScan = profile.enableDualScaleScan && alternateFullFrameScan
            val cx0 = if (useFullScan) 0f else motion.cropX0
            val cy0 = if (useFullScan) 0f else motion.cropY0
            val cx1 = if (useFullScan) 1f else motion.cropX1
            val cy1 = if (useFullScan) 1f else motion.cropY1

            synchronized(detector.rgbBufferLock) {
                NativeCore.nativeExtractYuvCropToRgb(
                    yPlane.buffer, yOff, uPlane.buffer, uOff, vPlane.buffer, vOff,
                    w, h, yPlane.rowStride, uPlane.rowStride, uPlane.pixelStride,
                    rot, cx0, cy0, cx1, cy1, nightGain,
                    detector.rgbInputBuffer, detector.activeInputSize
                )
                detector.snapshotRgbBufferIntoWorker()
            }

            val triggeredRoiId = motion.triggeredRoiId
            viewModelScope.launch(tfliteDispatcher) {
                try {
                    val (roiFilteredBoxes, inferMs) = detector.detectFromWorkerBuffer(
                        cx0, cy0, cx1, cy1, triggeredRoiId, profile, allRois = rois,
                        confidenceRelaxOffset = nightRelax
                    )
                    val gatedBoxes = filterBoxesByMotionGate(roiFilteredBoxes, profile, System.currentTimeMillis(), motion.avgLuma)
                    alternateFullFrameScan = profile.enableDualScaleScan && gatedBoxes.isEmpty() && !useFullScan
                    processStage2Results(
                        boxes = gatedBoxes,
                        inferMs = inferMs,
                        cropRect = floatArrayOf(cx0, cy0, cx1, cy1),
                        profile = profile,
                        rois = rois,
                        snapshotArgb = snapCopy,
                        snapW = outW,
                        snapH = outH,
                        sourceLabel = "Video Test",
                        fallbackRoiId = triggeredRoiId,
                        allowVideoClip = false,
                        confidenceRelaxOffset = nightRelax
                    )
                } finally {
                    isAiRunning.set(false)
                }
            }
        } finally {
            isVideoFrameRunning.set(false)
        }
    }

    private fun analyzeVideoArgbFrame(frame: VideoDecodedFrame.ArgbFrame) {
        if (isCleared.get() || nativeHandle == 0L || !isVideoFrameRunning.compareAndSet(false, true)) {
            return
        }
        try {
            val state = _uiState.value
            if (state.feedSource != FeedSource.VIDEO_TEST) return
            val profile = state.videoProfile
            val nowNs = SystemClock.elapsedRealtimeNanos()
            updateFeedFps(nowNs)

            if (frame.width < 16 || frame.height < 16 || frame.argb.size < frame.width * frame.height) return
            val snapCopy = frame.argb.copyOf()
            synchronized(snapLock) {
                latestSnapshotArgb = snapCopy
                latestSnapW = frame.width
                latestSnapH = frame.height
            }

            _uiState.update {
                it.copy(
                    videoFrame = frame.previewBitmap,
                    videoPlayback = it.videoPlayback.copy(
                        positionMs = frame.positionMs,
                        durationMs = frame.durationMs,
                        decoderBackend = frame.decoderBackend,
                        videoWidth = frame.width,
                        videoHeight = frame.height
                    )
                )
            }

            if (!shouldProcessNow(profile, nowNs)) {
                return
            }
            updateProcFps(nowNs)
            totalFramesProcessed++

            val rois = state.rois
            val scanFlags = buildScanActiveFlags(rois, nowNs)
            val roiFlat = NativeCore.flattenRois(rois, profile, scanFlags)

            val rawMotion = NativeCore.nativeAnalyzeArgb(
                nativeHandle,
                snapCopy,
                frame.width,
                frame.height,
                roiFlat,
                profile.sensitivity,
                profile.minAreaPct,
                profile.strideStep
            )
            val motion = NativeCore.parseMotionAnalysis(rawMotion, rois.size)
            lastStage1Ms = motion.stage1Ms
            val hmapBmp = if (state.heatmapEnabled && !state.hideAllUi) refreshHeatmapBitmap(state.heatmapPalette) else null
            updateStage1Ui(motion, hmapBmp, videoFrame = frame.previewBitmap)

            if (state.isCalibrating) {
                NativeCore.nativeAddCalibrationSampleArgb(
                    nativeHandle, snapCopy, frame.width, frame.height, roiFlat
                )
                calibLumaSamples.add(motion.avgLuma)
                if (motion.maxMotionScore > 0.03f && calibTargetObs.size < 45 && isAiRunning.compareAndSet(false, true)) {
                    val useFullProbe = (calibFrameCount % 2 == 0)
                    val px0 = if (useFullProbe) 0f else motion.cropX0
                    val py0 = if (useFullProbe) 0f else motion.cropY0
                    val px1 = if (useFullProbe) 1f else motion.cropX1
                    val py1 = if (useFullProbe) 1f else motion.cropY1
                    synchronized(detector.rgbBufferLock) {
                        val (probeGain, _) = computeNightAdaptation(profile, motion.avgLuma)
                        NativeCore.nativeExtractArgbCropToRgb(
                            snapCopy, frame.width, frame.height,
                            px0, py0, px1, py1, probeGain,
                            detector.rgbInputBuffer, detector.activeInputSize
                        )
                        detector.snapshotRgbBufferIntoWorker()
                    }
                    viewModelScope.launch(tfliteDispatcher) {
                        try {
                            runCalibrationDiscoveryProbe(px0, py0, px1, py1, profile, rois, motion.avgLuma)
                        } finally {
                            isAiRunning.set(false)
                        }
                    }
                }
                advanceCalibrationStep(isVideo = true)
                return
            }

            if (!state.isArmed || !motion.triggered) {
                skippedAiFrames++
                if (motion.maxMotionScore < 0.04f && !isAiRunning.get()) {
                    pruneStaleDetections(profile.detectionHoldMs)
                }
                return
            }

            if (!isAiRunning.compareAndSet(false, true)) {
                return
            }

            val (nightGain, nightRelax) = computeNightAdaptation(profile, motion.avgLuma)

            val useFullScan = profile.enableDualScaleScan && alternateFullFrameScan
            val cx0 = if (useFullScan) 0f else motion.cropX0
            val cy0 = if (useFullScan) 0f else motion.cropY0
            val cx1 = if (useFullScan) 1f else motion.cropX1
            val cy1 = if (useFullScan) 1f else motion.cropY1

            synchronized(detector.rgbBufferLock) {
                NativeCore.nativeExtractArgbCropToRgb(
                    snapCopy, frame.width, frame.height,
                    cx0, cy0, cx1, cy1, nightGain,
                    detector.rgbInputBuffer, detector.activeInputSize
                )
                detector.snapshotRgbBufferIntoWorker()
            }

            val triggeredRoiId = motion.triggeredRoiId
            viewModelScope.launch(tfliteDispatcher) {
                try {
                    val (roiFilteredBoxes, inferMs) = detector.detectFromWorkerBuffer(
                        cx0, cy0, cx1, cy1, triggeredRoiId, profile, allRois = rois,
                        confidenceRelaxOffset = nightRelax
                    )
                    val gatedBoxes = filterBoxesByMotionGate(roiFilteredBoxes, profile, System.currentTimeMillis(), motion.avgLuma)
                    alternateFullFrameScan = profile.enableDualScaleScan && gatedBoxes.isEmpty() && !useFullScan
                    processStage2Results(
                        boxes = gatedBoxes,
                        inferMs = inferMs,
                        cropRect = floatArrayOf(cx0, cy0, cx1, cy1),
                        profile = profile,
                        rois = rois,
                        snapshotArgb = snapCopy,
                        snapW = frame.width,
                        snapH = frame.height,
                        sourceLabel = "Video Test",
                        fallbackRoiId = triggeredRoiId,
                        allowVideoClip = false,
                        confidenceRelaxOffset = nightRelax
                    )
                } finally {
                    isAiRunning.set(false)
                }
            }
        } finally {
            isVideoFrameRunning.set(false)
        }
    }

    private fun runCalibrationDiscoveryProbe(
        px0: Float,
        py0: Float,
        px1: Float,
        py1: Float,
        profile: SensitivityProfile,
        rois: List<RoiConfig>,
        avgLuma: Float
    ) {
        val (probeBoxes, inferMs) = detector.detectFromWorkerBuffer(
            cropX0 = px0,
            cropY0 = py0,
            cropX1 = px1,
            cropY1 = py1,
            roiId = -1,
            profile = profile,
            allRois = rois,
            overrideConfidence = 0.36f,
            discoveryProbeMode = true
        )
        calibInferMsSamples.add(inferMs)
        val nowProbeMs = System.currentTimeMillis()
        val verifiedMoving = probeBoxes.filter { b ->
            val energy = if (nativeHandle != 0L) {
                NativeCore.nativeGetBoxMotionEnergy(nativeHandle, b.x0, b.y0, b.x1, b.y1)
            } else 0f
            if (b.category == TargetCategory.CAR && profile.ignoreStationaryCars) {
                energy >= 0.08f && stationaryCarFilter.evaluateCar(b, energy, nowProbeMs, true)
            } else {
                energy >= 0.06f
            }
        }
        for (b in verifiedMoving) {
            val energy = NativeCore.nativeGetBoxMotionEnergy(nativeHandle, b.x0, b.y0, b.x1, b.y1)
            calibTargetObs.add(
                CalibTargetObs(
                    category = b.category,
                    confidence = b.confidence,
                    x0 = b.x0,
                    y0 = b.y0,
                    x1 = b.x1,
                    y1 = b.y1,
                    motionEnergy = energy,
                    luma = avgLuma,
                    inferMs = inferMs
                )
            )
        }
        if (verifiedMoving.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    detections = verifiedMoving,
                    calibrationStatusNote = "Locked ${calibTargetObs.size} moving target sample(s)"
                )
            }
        }
    }

    @Synchronized
    private fun refreshHeatmapBitmap(palette: HeatmapPalette): Bitmap? {
        if (isCleared.get() || nativeHandle == 0L) return null
        NativeCore.nativeGetHeatmapArgb(nativeHandle, palette.code, heatmapArgbBuffer)
        val target = heatmapRing[heatmapRingIdx % 3]
        if (target.isRecycled) return null
        heatmapRingIdx++
        target.setPixels(
            heatmapArgbBuffer, 0, NativeCore.HEATMAP_W, 0, 0, NativeCore.HEATMAP_W, NativeCore.HEATMAP_H
        )
        return target
    }

    private fun updateStage1Ui(
        motion: MotionAnalysis,
        heatmapBmp: Bitmap?,
        videoFrame: Bitmap? = null
    ) {
        val savedPct = if (totalFramesProcessed > 0) {
            ((skippedAiFrames * 100L) / totalFramesProcessed).toInt().coerceIn(0, 99)
        } else 95

        _uiState.update { state ->
            val updatedRois = state.rois.mapIndexed { idx, roi ->
                val e = motion.perRoiEnergy.getOrElse(idx) { 0f }
                if (e < 0f) roi else roi.copy(motionEnergy = e)
            }
            state.copy(
                rois = updatedRois,
                motionScore = motion.maxMotionScore,
                stage1Ms = motion.stage1Ms,
                avgSceneLuma = motion.avgLuma,
                cpuSavedPct = savedPct,
                heatmapBitmap = heatmapBmp ?: state.heatmapBitmap,
                videoFrame = videoFrame ?: state.videoFrame
            )
        }
    }

    private fun pruneStaleDetections(holdMs: Int) {
        val now = System.currentTimeMillis()
        synchronized(activeTracks) {
            activeTracks.removeAll { now - it.lastSeenMs > holdMs.toLong() }
        }
        if (_uiState.value.detections.isNotEmpty()) {
            val emptyWait = synchronized(activeTracks) { activeTracks.isEmpty() }
            if (emptyWait) {
                _uiState.update {
                    it.copy(
                        detections = emptyList(),
                        activeCropRect = null,
                        trackTrails = emptyList()
                    )
                }
            }
        }
    }

    private fun processStage2Results(
        boxes: List<DetectionBox>,
        inferMs: Float,
        cropRect: FloatArray,
        profile: SensitivityProfile,
        rois: List<RoiConfig>,
        snapshotArgb: IntArray,
        snapW: Int,
        snapH: Int,
        sourceLabel: String,
        fallbackRoiId: Int,
        allowVideoClip: Boolean,
        confidenceRelaxOffset: Float = 0f
    ) {
        val now = System.currentTimeMillis()
        lastStage2Ms = inferMs
        val trackedBoxes = updateTracksAndCheckTripwire(boxes, now)
        val trails = synchronized(activeTracks) {
            activeTracks.map { TrackTrail(it.id, it.category, it.history.toList()) }
        }

        val optimal = profiler.chooseOptimalAccelerator(
            _uiState.value.requestedAccelerator,
            inferMs,
            fastestBenchmarkedBackend
        )
        if (optimal != activeBackend) {
            activeBackend = detector.init(optimal)
        }

        _uiState.update {
            it.copy(
                detections = trackedBoxes,
                trackTrails = trails,
                inferenceMs = inferMs,
                activeCropRect = cropRect
            )
        }

        // Strict secondary check: only boxes strictly passing matched Watch ROI effectiveConfidence alert & record
        val alertBoxes = trackedBoxes.filter { box ->
            val roi = rois.firstOrNull { it.id == box.roiId && it.enabled && !it.isMask }
            val baseCutoff = roi?.effectiveConfidence(profile) ?: profile.confidenceThreshold
            val cutoff = (baseCutoff - confidenceRelaxOffset.coerceIn(0f, 0.20f)).coerceAtLeast(0.28f)
            box.confidence >= cutoff
        }

        if (alertBoxes.isNotEmpty()) {
            val primaryRoiId = alertBoxes.maxByOrNull { it.confidence }?.roiId ?: fallbackRoiId
            val targetRoi = rois.firstOrNull { it.id == primaryRoiId }
            val dwellSec = targetRoi?.let { if (it.useGlobalConfig) profile.dwellSeconds else it.dwellSeconds }
                ?: profile.dwellSeconds
            val dwellMet = if (dwellSec <= 0) {
                true
            } else {
                synchronized(activeTracks) {
                    activeTracks.any { now - it.firstSeenMs >= dwellSec * 1000L }
                }
            }
            if (dwellMet && snapW > 0 && snapH > 0 && snapshotArgb.size >= snapW * snapH) {
                val frameBmp = Bitmap.createBitmap(snapshotArgb, snapW, snapH, Bitmap.Config.ARGB_8888)
                handleConfirmedDetections(
                    boxes = alertBoxes,
                    frameBitmap = frameBmp,
                    sourceLabel = sourceLabel,
                    roiId = primaryRoiId,
                    targetRoi = targetRoi,
                    allowVideoClip = allowVideoClip
                )
            }
        }
    }

    private fun updateTracksAndCheckTripwire(boxes: List<DetectionBox>, now: Long): List<DetectionBox> {
        val tw = _uiState.value.tripwire
        var crossedCountDelta = 0
        val out = ArrayList<DetectionBox>(boxes.size)

        synchronized(activeTracks) {
            activeTracks.removeAll { now - it.lastSeenMs > 2400L }

            for (b in boxes) {
                val cx = (b.x0 + b.x1) * 0.5f
                val cy = (b.y0 + b.y1) * 0.5f
                val boxMotion = if (nativeHandle != 0L) {
                    NativeCore.nativeGetBoxMotionEnergy(nativeHandle, b.x0, b.y0, b.x1, b.y1)
                } else 0.1f

                val matched = activeTracks
                    .filter { it.category == b.category }
                    .minByOrNull { hypot(it.cx - cx, it.cy - cy) }
                    ?.takeIf { hypot(it.cx - cx, it.cy - cy) < 0.18f }

                val trackId = if (matched != null) {
                    if (tw.enabled && segmentsIntersectWithDir(
                            matched.cx, matched.cy, cx, cy,
                            tw.x0, tw.y0, tw.x1, tw.y1, tw.direction
                        )
                    ) {
                        crossedCountDelta++
                    }
                    matched.cx = cx
                    matched.cy = cy
                    matched.lastSeenMs = now
                    if (boxMotion >= 0.070f) {
                        matched.lastMotionMs = now
                    }
                    matched.history.add(cx to cy)
                    if (matched.history.size > 16) matched.history.removeAt(0)
                    matched.id
                } else {
                    val id = nextTrackId++
                    activeTracks.add(
                        ActiveTrack(
                            id = id,
                            category = b.category,
                            cx = cx,
                            cy = cy,
                            firstSeenMs = now,
                            lastSeenMs = now,
                            lastMotionMs = if (boxMotion >= 0.070f) now else 0L,
                            history = mutableListOf(cx to cy)
                        )
                    )
                    id
                }
                out.add(b.copy(trackId = trackId))
            }
        }

        if (crossedCountDelta > 0) {
            val updatedTw = tw.copy(crossingCount = tw.crossingCount + crossedCountDelta)
            store.saveTripwire(updatedTw)
            _uiState.update {
                it.copy(
                    tripwire = updatedTw,
                    statusMessage = "Tripwire crossed! Total: ${updatedTw.crossingCount}"
                )
            }
        }
        return out
    }

    private fun segmentsIntersectWithDir(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
        dir: TripwireDirection
    ): Boolean {
        fun ccw(p1x: Float, p1y: Float, p2x: Float, p2y: Float, p3x: Float, p3y: Float): Float =
            (p3y - p1y) * (p2x - p1x) - (p2y - p1y) * (p3x - p1x)

        val d1 = ccw(cx, cy, dx, dy, ax, ay)
        val d2 = ccw(cx, cy, dx, dy, bx, by)
        val d3 = ccw(ax, ay, bx, by, cx, cy)
        val d4 = ccw(ax, ay, bx, by, dx, dy)
        val intersects = ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) &&
            ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
        if (!intersects) return false
        return when (dir) {
            TripwireDirection.ANY -> true
            TripwireDirection.A_TO_B -> d1 > 0f && d2 < 0f
            TripwireDirection.B_TO_A -> d1 < 0f && d2 > 0f
        }
    }

    private fun advanceCalibrationStep(isVideo: Boolean) {
        calibFrameCount++
        val progress = (calibFrameCount.toFloat() / calibTargetFrames.toFloat()).coerceIn(0f, 1f)
        if (calibFrameCount < calibTargetFrames) {
            _uiState.update { it.copy(calibrationProgress = progress) }
            return
        }

        val raw = NativeCore.nativeComputeAutoCalibration(nativeHandle)
        val rustBase = NativeCore.parseAutoCalibration(raw)
        val sourceTag = if (isVideo) "Video Full-Config Calib" else "Camera Full-Config Calib"
        val obsSnapshot = synchronized(calibTargetObs) { calibTargetObs.toList() }
        val lumaSnapshot = synchronized(calibLumaSamples) { calibLumaSamples.toList() }
        val inferSnapshot = synchronized(calibInferMsSamples) { calibInferMsSamples.toList() }

        _uiState.update { state ->
            val currentProf = if (isVideo) state.videoProfile else state.cameraProfile
            val plan = buildFullCalibPlan(
                rustBase = rustBase,
                currentProfile = currentProf,
                currentRois = state.rois,
                observations = obsSnapshot,
                lumaSamples = lumaSnapshot,
                inferMsSamples = inferSnapshot,
                sourceTag = sourceTag
            )
            store.saveRois(plan.updatedRois)

            if (isVideo) {
                store.saveVideoProfile(plan.profile)
                state.copy(
                    rois = plan.updatedRois,
                    selectedRoiId = plan.updatedRois.firstOrNull { !it.isMask }?.id ?: state.selectedRoiId,
                    videoProfile = plan.profile,
                    isCalibrating = false,
                    calibrationProgress = 1f,
                    calibrationStatusNote = "",
                    lastCalibResult = plan.result,
                    showTransferReady = true,
                    statusMessage = plan.result.summary
                )
            } else {
                store.saveCameraProfile(plan.profile)
                state.copy(
                    rois = plan.updatedRois,
                    selectedRoiId = plan.updatedRois.firstOrNull { !it.isMask }?.id ?: state.selectedRoiId,
                    cameraProfile = plan.profile,
                    isCalibrating = false,
                    calibrationProgress = 1f,
                    calibrationStatusNote = "",
                    lastCalibResult = plan.result,
                    statusMessage = plan.result.summary
                )
            }
        }
    }

    private fun isInsideQuietHours(settings: PushSettings): Boolean {
        if (!settings.quietHoursEnabled) return false
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val start = settings.quietStartHour
        val end = settings.quietEndHour
        return if (start <= end) {
            hr in start until end
        } else {
            hr >= start || hr < end
        }
    }

    private fun handleConfirmedDetections(
        boxes: List<DetectionBox>,
        frameBitmap: Bitmap?,
        sourceLabel: String,
        roiId: Int,
        targetRoi: RoiConfig?,
        allowVideoClip: Boolean
    ) {
        val now = System.currentTimeMillis()
        val settings = _uiState.value.pushSettings
        val effCooldownSec = targetRoi?.let { if (it.useGlobalConfig) settings.cooldownSec else it.cooldownSec }
            ?: settings.cooldownSec
        val lastRoiMs = roiLastAlertMs[roiId] ?: 0L
        if (now - lastRoiMs < effCooldownSec * 1000L && now - lastGlobalAlertMs < settings.cooldownSec * 1000L) {
            return
        }
        roiLastAlertMs[roiId] = now
        lastGlobalAlertMs = now

        val primary = boxes.maxByOrNull { it.confidence } ?: return
        val roiName = targetRoi?.name ?: "Zone $roiId"
        val quiet = isInsideQuietHours(settings)

        if (!quiet && settings.playSirenOnDetect) {
            playAlertTone()
        }

        val annotated = if (frameBitmap != null) {
            mediaCapture.renderAnnotatedSnapshot(frameBitmap, boxes, _uiState.value.rois)
        } else {
            null
        }

        var savedImageUri: String? = null
        if (settings.saveSnapshots && annotated != null) {
            savedImageUri = mediaCapture.saveSnapshotToLocation(
                annotated,
                primary.category.label.lowercase(),
                settings
            )?.toString()
        }

        if (allowVideoClip && settings.saveVideoClips) {
            val started = mediaCapture.startOrExtendClipRecording(videoCaptureRef, settings) { finalizedUri ->
                _uiState.update { s ->
                    val updatedEvents = s.events.mapIndexed { idx, ev ->
                        if (idx == 0 && ev.videoUri == null) ev.copy(videoUri = finalizedUri) else ev
                    }
                    store.saveEvents(updatedEvents)
                    s.copy(isRecordingClip = false, events = updatedEvents)
                }
            }
            if (started) {
                _uiState.update { it.copy(isRecordingClip = true) }
                clipStopJob?.cancel()
                clipStopJob = viewModelScope.launch {
                    delay(settings.clipDurationSec * 1000L)
                    mediaCapture.stopClipRecording()
        store.flushBlocking()
                }
            }
        }

        if (!quiet && settings.localNotificationsEnabled) {
            pushManager.sendLocalNotification(primary, roiName, annotated)
        }

        val jpegBytes = annotated?.let { mediaCapture.bitmapToJpegBytes(it, settings.jpegQuality) }
        if (!quiet && (settings.remoteNtfyTopic.isNotBlank() || settings.customWebhookUrl.isNotBlank())) {
            viewModelScope.launch {
                pushManager.dispatchRemotePush(settings, primary, roiName, jpegBytes)
            }
        }

        val event = DetectionEvent(
            id = now,
            timestampMs = now,
            category = primary.category,
            rawLabel = primary.rawLabel,
            confidence = primary.confidence,
            roiName = roiName,
            estimatedMeters = primary.estimatedMeters,
            source = sourceLabel,
            imageUri = savedImageUri
        )

        _uiState.update { state ->
            val updated = (listOf(event) + state.events).take(80)
            store.saveEvents(updated)
            state.copy(
                events = updated,
                personCount = state.personCount + boxes.count { it.category == TargetCategory.PERSON },
                carCount = state.carCount + boxes.count { it.category == TargetCategory.CAR },
                animalCount = state.animalCount + boxes.count { it.category == TargetCategory.ANIMAL }
            )
        }
    }

    private fun playAlertTone() {
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)
        } catch (_: Throwable) {
        }
    }

    private fun updateFeedFps(nowNs: Long) {
        if (lastFeedFrameTsNs != 0L) {
            val dt = (nowNs - lastFeedFrameTsNs) / 1_000_000_000f
            if (dt > 0.001f && dt < 2.5f) {
                val inst = 1f / dt
                _uiState.update { it.copy(fps = if (it.fps == 0f) inst else it.fps * 0.85f + inst * 0.15f) }
            }
        }
        lastFeedFrameTsNs = nowNs
    }

    private fun updateProcFps(nowNs: Long) {
        if (lastProcFrameTsNs != 0L) {
            val dt = (nowNs - lastProcFrameTsNs) / 1_000_000_000f
            if (dt > 0.001f && dt < 3.0f) {
                val inst = 1f / dt
                _uiState.update {
                    it.copy(processingFps = if (it.processingFps == 0f) inst else it.processingFps * 0.85f + inst * 0.15f)
                }
            }
        }
        lastProcFrameTsNs = nowNs
    }

    override fun onCleared() {
        isCleared.set(true)
        super.onCleared()
        videoJob?.cancel()
        clipStopJob?.cancel()
        telemetryJob?.cancel()
        mediaCapture.stopClipRecording()
        store.flushBlocking()
        try { toneGenerator?.release() } catch (_: Throwable) {}
        tfliteExecutor.execute {
            detector.closeInterpreter()
        }
        tfliteExecutor.shutdown()
        val h = nativeHandle
        nativeHandle = 0L
        if (h != 0L && !isVideoFrameRunning.get() && !isAiRunning.get()) {
            NativeCore.nativeDestroyEngine(h)
        }
    }
}
