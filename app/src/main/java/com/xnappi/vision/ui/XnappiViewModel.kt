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
import com.xnappi.vision.model.AutoCalibResult
import com.xnappi.vision.model.ChipsetInfo
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.FeedSource
import com.xnappi.vision.model.HeatmapPalette
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import com.xnappi.vision.model.TrackTrail
import com.xnappi.vision.model.TripwireLine
import com.xnappi.vision.nativecore.NativeCore
import com.xnappi.vision.notify.PushAlertManager
import com.xnappi.vision.video.VideoTestRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

data class XnappiUiState(
    val isArmed: Boolean = true,
    val hideAllUi: Boolean = false,
    val feedSource: FeedSource = FeedSource.CAMERA,
    val selectedVideoUri: Uri? = null,
    val videoFrame: Bitmap? = null,
    val heatmapBitmap: Bitmap? = null,
    val heatmapEnabled: Boolean = true,
    val heatmapPalette: HeatmapPalette = HeatmapPalette.THERMAL,
    val heatmapAlpha: Float = 0.72f,
    val rois: List<RoiConfig> = emptyList(),
    val selectedRoiId: Int? = null,
    val drawRoiMode: Boolean = false,
    val tripwire: TripwireLine = TripwireLine(),
    val showTrails: Boolean = true,
    val trackTrails: List<TrackTrail> = emptyList(),
    val cameraProfile: SensitivityProfile = SensitivityProfile(),
    val videoProfile: SensitivityProfile = SensitivityProfile(),
    val requestedAccelerator: AcceleratorMode = AcceleratorMode.AUTO,
    val chipsetInfo: ChipsetInfo? = null,
    val detections: List<DetectionBox> = emptyList(),
    val activeCropRect: FloatArray? = null,
    val isCalibrating: Boolean = false,
    val calibrationProgress: Float = 0f,
    val lastCalibResult: AutoCalibResult? = null,
    val showTransferReady: Boolean = false,
    val isRecordingClip: Boolean = false,
    val torchEnabled: Boolean = false,
    val fps: Float = 0f,
    val inferenceMs: Float = 0f,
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
}

private data class ActiveTrack(
    val id: Int,
    val category: TargetCategory,
    var cx: Float,
    var cy: Float,
    var firstSeenMs: Long,
    var lastSeenMs: Long,
    val history: MutableList<Pair<Float, Float>>
)

class XnappiViewModel(application: Application) : AndroidViewModel(application) {

    private val store = ProfileStore(application)
    private val profiler = ChipsetProfiler(application)
    private val detector = ObjectDetectorEngine(application)
    private val mediaCapture = MediaCaptureManager(application)
    private val pushManager = PushAlertManager(application)
    private val videoRunner = VideoTestRunner(application)

    private var nativeHandle: Long = 0L
    private var activeBackend: AcceleratorMode = AcceleratorMode.CPU
    private var fastestBenchmarkedBackend: AcceleratorMode = AcceleratorMode.CPU
    private var videoJob: Job? = null
    private var clipStopJob: Job? = null
    private var videoCaptureRef: VideoCapture<Recorder>? = null

    private var calibFrameCount = 0
    private val calibTargetFrames = 24
    private var lastFrameTsNs = 0L
    private var lastAlertMs = 0L
    private var totalFramesProcessed = 0L
    private var skippedAiFrames = 0L
    private var alternateFullFrameScan = false

    private val isAiRunning = AtomicBoolean(false)
    private val isVideoFrameRunning = AtomicBoolean(false)
    private val isCleared = AtomicBoolean(false)

    private val heatmapArgbBuffer = IntArray(NativeCore.HEATMAP_W * NativeCore.HEATMAP_H)
    private var heatmapBmpA: Bitmap = Bitmap.createBitmap(NativeCore.HEATMAP_W, NativeCore.HEATMAP_H, Bitmap.Config.ARGB_8888)
    private var heatmapBmpB: Bitmap = Bitmap.createBitmap(NativeCore.HEATMAP_W, NativeCore.HEATMAP_H, Bitmap.Config.ARGB_8888)
    private var useHeatmapA = true

    private val activeTracks = mutableListOf<ActiveTrack>()
    private var nextTrackId = 1

    private val roiPalette = longArrayOf(0xFF38BDF8, 0xFFF59E0B, 0xFF34D399, 0xFFF472B6, 0xFFA78BFA)

    private val _uiState = MutableStateFlow(
        XnappiUiState(
            heatmapEnabled = store.loadHeatmapEnabled(),
            heatmapPalette = store.loadHeatmapPalette(),
            heatmapAlpha = store.loadHeatmapAlpha(),
            rois = store.loadRois(),
            tripwire = store.loadTripwire(),
            cameraProfile = store.loadCameraProfile(),
            videoProfile = store.loadVideoProfile(),
            requestedAccelerator = store.loadAcceleratorMode(),
            pushSettings = store.loadPushSettings(),
            events = store.loadEvents()
        )
    )
    val uiState: StateFlow<XnappiUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.Default) {
            nativeHandle = try {
                NativeCore.nativeCreateEngine()
            } catch (_: Throwable) {
                0L
            }
            val (winner, summary) = detector.benchmarkAndSelectFastest(_uiState.value.requestedAccelerator)
            fastestBenchmarkedBackend = winner
            activeBackend = winner
            profiler.updateBenchmarkSummary(summary)
            _uiState.update {
                it.copy(chipsetInfo = profiler.detectChipset(activeBackend))
            }
        }
    }

    fun attachVideoCapture(vc: VideoCapture<Recorder>?) {
        videoCaptureRef = vc
    }

    fun toggleHideAllUi() {
        _uiState.update { it.copy(hideAllUi = !it.hideAllUi) }
    }

    fun toggleArmed() {
        _uiState.update { it.copy(isArmed = !it.isArmed, detections = emptyList()) }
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
        _uiState.update { it.copy(showTrails = !it.showTrails) }
    }

    fun toggleTripwire() {
        val cur = _uiState.value.tripwire
        val next = cur.copy(enabled = !cur.enabled)
        store.saveTripwire(next)
        _uiState.update {
            it.copy(
                tripwire = next,
                statusMessage = if (next.enabled) "Tripwire line active — drag endpoints on screen" else "Tripwire disabled"
            )
        }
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

    fun toggleDrawRoiMode() {
        _uiState.update {
            it.copy(
                drawRoiMode = !it.drawRoiMode,
                statusMessage = if (!it.drawRoiMode) "Drag on preview to draw a new ROI" else null
            )
        }
    }

    fun selectRoi(id: Int?) {
        _uiState.update { it.copy(selectedRoiId = id) }
    }

    fun addRoi(x0: Float, y0: Float, x1: Float, y1: Float, isMask: Boolean = false) {
        val current = _uiState.value.rois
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
            colorHex = color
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
                selectedRoiId = if (it.selectedRoiId == id) null else it.selectedRoiId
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
                store.saveVideoProfile(next)
                state.copy(videoProfile = next)
            }
        }
    }

    fun setAcceleratorMode(mode: AcceleratorMode) {
        store.saveAcceleratorMode(mode)
        _uiState.update { it.copy(requestedAccelerator = mode) }
        viewModelScope.launch(Dispatchers.Default) {
            val (winner, summary) = detector.benchmarkAndSelectFastest(mode)
            fastestBenchmarkedBackend = winner
            activeBackend = winner
            profiler.updateBenchmarkSummary(summary)
            _uiState.update {
                it.copy(
                    chipsetInfo = profiler.detectChipset(activeBackend),
                    statusMessage = "Accelerator: ${activeBackend.label}"
                )
            }
        }
    }

    fun setDigitalZoomRatio(zoom: Float) {
        _uiState.update { it.copy(digitalZoomRatio = zoom.coerceIn(1.0f, 4.0f)) }
    }

    fun updatePushSettings(transform: (PushSettings) -> PushSettings) {
        _uiState.update { state ->
            val next = transform(state.pushSettings)
            store.savePushSettings(next)
            state.copy(pushSettings = next)
        }
    }

    fun switchFeedSource(source: FeedSource, videoUri: Uri? = _uiState.value.selectedVideoUri) {
        if (nativeHandle != 0L) {
            NativeCore.nativeResetBackground(nativeHandle)
        }
        activeTracks.clear()
        if (source == FeedSource.CAMERA) {
            videoJob?.cancel()
            videoJob = null
            _uiState.update {
                it.copy(
                    feedSource = FeedSource.CAMERA,
                    videoFrame = null,
                    detections = emptyList(),
                    trackTrails = emptyList(),
                    activeCropRect = null
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    feedSource = FeedSource.VIDEO_TEST,
                    selectedVideoUri = videoUri,
                    detections = emptyList(),
                    trackTrails = emptyList(),
                    activeCropRect = null
                )
            }
            startVideoTestLoop(videoUri)
        }
    }

    fun selectTestVideoUri(uri: Uri?) {
        switchFeedSource(FeedSource.VIDEO_TEST, uri)
    }

    private fun startVideoTestLoop(uri: Uri?) {
        videoJob?.cancel()
        videoJob = viewModelScope.launch(Dispatchers.Default) {
            videoRunner.streamFrames(uri, fps = 15) { bmp ->
                analyzeVideoBitmap(bmp)
            }
        }
    }

    fun startAutoCalibration() {
        if (nativeHandle == 0L) return
        NativeCore.nativeClearCalibrationSamples(nativeHandle)
        calibFrameCount = 0
        _uiState.update {
            it.copy(
                isCalibrating = true,
                calibrationProgress = 0f,
                showTransferReady = false,
                statusMessage = "Sampling ambient noise & motion floor..."
            )
        }
    }

    fun transferVideoCalibrationToCamera() {
        val vp = _uiState.value.videoProfile.copy(calibratedFrom = "Transferred from Video")
        store.saveCameraProfile(vp)
        store.saveRois(_uiState.value.rois)
        _uiState.update {
            it.copy(
                cameraProfile = vp,
                showTransferReady = false,
                statusMessage = "Transferred sensitivity (${vp.sensitivity}%) & ROIs to Live Camera"
            )
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun clearEvents() {
        store.saveEvents(emptyList())
        _uiState.update { it.copy(events = emptyList()) }
    }

    /**
     * Ultra-fast 30 FPS Stage-1 CameraX Analyzer:
     * 1. Runs Rust Y-plane ROI motion gate + rotation-aligned heatmap in <0.4ms.
     * 2. NEVER blocks CameraX waiting for TFLite — dispatches Stage-2 TFLite asynchronously
     *    only when motion triggers inside an active ROI.
     */
    fun analyzeCameraImage(imageProxy: ImageProxy) {
        if (_uiState.value.feedSource != FeedSource.CAMERA) {
            imageProxy.close()
            return
        }
        try {
            if (nativeHandle == 0L || imageProxy.planes.size < 3) return
            val state = _uiState.value
            val profile = state.cameraProfile
            val rois = state.rois
            val roiFlat = NativeCore.flattenRois(rois)

            val yPlane = imageProxy.planes[0]
            val uPlane = imageProxy.planes[1]
            val vPlane = imageProxy.planes[2]
            val w = imageProxy.width
            val h = imageProxy.height
            val rot = imageProxy.imageInfo.rotationDegrees

            updateFps()
            totalFramesProcessed++

            if (state.isCalibrating) {
                NativeCore.nativeAddCalibrationSampleY(
                    nativeHandle,
                    yPlane.buffer,
                    w,
                    h,
                    yPlane.rowStride,
                    rot,
                    roiFlat
                )
                advanceCalibrationStep(isVideo = false)
            }

            val rawMotion = NativeCore.nativeAnalyzeYPlane(
                nativeHandle,
                yPlane.buffer,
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
            val hmapBmp = if (state.heatmapEnabled) refreshHeatmapBitmap(state.heatmapPalette) else null

            updateStage1Ui(motion, hmapBmp)

            if (!state.isArmed || !motion.triggered) {
                skippedAiFrames++
                if (motion.maxMotionScore < 0.04f && !isAiRunning.get()) {
                    pruneStaleDetections()
                }
                return
            }

            // Stage-2 AI runs asynchronously so CameraX stays at 30 FPS!
            if (!isAiRunning.compareAndSet(false, true)) {
                return
            }

            // Compute night gain if scene is dark and Auto Night Boost is enabled
            val nightGain = if (profile.autoNightBoost && motion.avgLuma < 75f) {
                (1.0f + ((75f - motion.avgLuma) / 75f) * 1.15f).coerceIn(1.0f, 2.2f)
            } else {
                profile.nightBoostGain
            }

            // Alternate between tight 50m crop and full-frame scan when previous scan missed close targets
            val useFullScan = alternateFullFrameScan
            val cx0 = if (useFullScan) 0f else motion.cropX0
            val cy0 = if (useFullScan) 0f else motion.cropY0
            val cx1 = if (useFullScan) 1f else motion.cropX1
            val cy1 = if (useFullScan) 1f else motion.cropY1

            synchronized(detector.rgbInputBuffer) {
                NativeCore.nativeExtractYuvCropToRgb(
                    yPlane.buffer,
                    uPlane.buffer,
                    vPlane.buffer,
                    w,
                    h,
                    yPlane.rowStride,
                    uPlane.rowStride,
                    uPlane.pixelStride,
                    rot,
                    cx0,
                    cy0,
                    cx1,
                    cy1,
                    nightGain,
                    detector.rgbInputBuffer,
                    ObjectDetectorEngine.INPUT_SIZE
                )
                detector.snapshotRgbBufferIntoWorker()
            }

            // Prepare fast rotated ARGB snapshot only if needed when detection confirms
            val snapW = if (rot == 90 || rot == 270) h else w
            val snapH = if (rot == 90 || rot == 270) w else h
            val snapshotArgb = IntArray(snapW * snapH)
            NativeCore.nativeYuvToArgbRotated(
                yPlane.buffer,
                uPlane.buffer,
                vPlane.buffer,
                w,
                h,
                yPlane.rowStride,
                uPlane.rowStride,
                uPlane.pixelStride,
                rot,
                snapW,
                snapH,
                snapshotArgb
            )

            val triggeredRoiId = motion.triggeredRoiId
            viewModelScope.launch(Dispatchers.Default) {
                try {
                    val (boxes, inferMs) = detector.detectFromWorkerBuffer(
                        cx0, cy0, cx1, cy1, triggeredRoiId, profile
                    )
                    alternateFullFrameScan = boxes.isEmpty() && !useFullScan
                    processStage2Results(
                        boxes = boxes,
                        inferMs = inferMs,
                        cropRect = floatArrayOf(cx0, cy0, cx1, cy1),
                        profile = profile,
                        snapshotArgb = snapshotArgb,
                        snapW = snapW,
                        snapH = snapH,
                        sourceLabel = "Camera",
                        roiId = triggeredRoiId,
                        allowVideoClip = true
                    )
                } finally {
                    isAiRunning.set(false)
                }
            }
        } finally {
            imageProxy.close()
        }
    }

    private fun analyzeVideoBitmap(bitmap: Bitmap) {
        if (nativeHandle == 0L || !isVideoFrameRunning.compareAndSet(false, true)) {
            return
        }
        try {
            val state = _uiState.value
            val profile = state.videoProfile
            val rois = state.rois
            val roiFlat = NativeCore.flattenRois(rois)
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            updateFps()
            totalFramesProcessed++

            if (state.isCalibrating) {
                NativeCore.nativeAddCalibrationSampleArgb(nativeHandle, pixels, w, h, roiFlat)
                advanceCalibrationStep(isVideo = true)
            }

            val rawMotion = NativeCore.nativeAnalyzeArgb(
                nativeHandle,
                pixels,
                w,
                h,
                roiFlat,
                profile.sensitivity,
                profile.minAreaPct,
                profile.strideStep
            )
            val motion = NativeCore.parseMotionAnalysis(rawMotion, rois.size)
            val hmapBmp = if (state.heatmapEnabled) refreshHeatmapBitmap(state.heatmapPalette) else null
            updateStage1Ui(motion, hmapBmp, videoFrame = bitmap)

            if (!state.isArmed || !motion.triggered) {
                skippedAiFrames++
                if (motion.maxMotionScore < 0.04f && !isAiRunning.get()) {
                    pruneStaleDetections()
                }
                return
            }

            if (!isAiRunning.compareAndSet(false, true)) {
                return
            }

            val nightGain = if (profile.autoNightBoost && motion.avgLuma < 75f) {
                (1.0f + ((75f - motion.avgLuma) / 75f) * 1.15f).coerceIn(1.0f, 2.2f)
            } else {
                profile.nightBoostGain
            }

            val useFullScan = alternateFullFrameScan
            val cx0 = if (useFullScan) 0f else motion.cropX0
            val cy0 = if (useFullScan) 0f else motion.cropY0
            val cx1 = if (useFullScan) 1f else motion.cropX1
            val cy1 = if (useFullScan) 1f else motion.cropY1

            synchronized(detector.rgbInputBuffer) {
                NativeCore.nativeExtractArgbCropToRgb(
                    pixels,
                    w,
                    h,
                    cx0,
                    cy0,
                    cx1,
                    cy1,
                    nightGain,
                    detector.rgbInputBuffer,
                    ObjectDetectorEngine.INPUT_SIZE
                )
                detector.snapshotRgbBufferIntoWorker()
            }

            val triggeredRoiId = motion.triggeredRoiId
            viewModelScope.launch(Dispatchers.Default) {
                try {
                    val (boxes, inferMs) = detector.detectFromWorkerBuffer(
                        cx0, cy0, cx1, cy1, triggeredRoiId, profile
                    )
                    alternateFullFrameScan = boxes.isEmpty() && !useFullScan
                    processStage2Results(
                        boxes = boxes,
                        inferMs = inferMs,
                        cropRect = floatArrayOf(cx0, cy0, cx1, cy1),
                        profile = profile,
                        snapshotArgb = pixels,
                        snapW = w,
                        snapH = h,
                        sourceLabel = "Video Test",
                        roiId = triggeredRoiId,
                        allowVideoClip = false
                    )
                } finally {
                    isAiRunning.set(false)
                }
            }
        } finally {
            isVideoFrameRunning.set(false)
        }
    }

    @Synchronized
    private fun refreshHeatmapBitmap(palette: HeatmapPalette): Bitmap? {
        if (isCleared.get() || nativeHandle == 0L) return null
        NativeCore.nativeGetHeatmapArgb(nativeHandle, palette.code, heatmapArgbBuffer)
        val target = if (useHeatmapA) heatmapBmpA else heatmapBmpB
        if (target.isRecycled) return null
        useHeatmapA = !useHeatmapA
        target.setPixels(
            heatmapArgbBuffer,
            0,
            NativeCore.HEATMAP_W,
            0,
            0,
            NativeCore.HEATMAP_W,
            NativeCore.HEATMAP_H
        )
        return target
    }

    private fun updateStage1Ui(
        motion: com.xnappi.vision.model.MotionAnalysis,
        heatmapBmp: Bitmap?,
        videoFrame: Bitmap? = null
    ) {
        val savedPct = if (totalFramesProcessed > 0) {
            ((skippedAiFrames * 100L) / totalFramesProcessed).toInt().coerceIn(0, 99)
        } else 95

        _uiState.update { state ->
            val updatedRois = state.rois.mapIndexed { idx, roi ->
                val e = motion.perRoiEnergy.getOrElse(idx) { 0f }
                roi.copy(motionEnergy = e)
            }
            state.copy(
                rois = updatedRois,
                motionScore = motion.maxMotionScore,
                avgSceneLuma = motion.avgLuma,
                cpuSavedPct = savedPct,
                heatmapBitmap = heatmapBmp ?: state.heatmapBitmap,
                videoFrame = videoFrame ?: state.videoFrame
            )
        }
    }

    private fun pruneStaleDetections() {
        val now = System.currentTimeMillis()
        synchronized(activeTracks) {
            activeTracks.removeAll { now - it.lastSeenMs > 1800L }
        }
        if (_uiState.value.detections.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    detections = emptyList(),
                    activeCropRect = null,
                    trackTrails = activeTracks.map { t -> TrackTrail(t.id, t.category, t.history.toList()) }
                )
            }
        }
    }

    private fun processStage2Results(
        boxes: List<DetectionBox>,
        inferMs: Float,
        cropRect: FloatArray,
        profile: SensitivityProfile,
        snapshotArgb: IntArray,
        snapW: Int,
        snapH: Int,
        sourceLabel: String,
        roiId: Int,
        allowVideoClip: Boolean
    ) {
        val now = System.currentTimeMillis()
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
                activeCropRect = cropRect,
                chipsetInfo = profiler.detectChipset(activeBackend)
            )
        }

        if (trackedBoxes.isNotEmpty()) {
            // Check dwell time threshold before triggering alert
            val dwellMet = if (profile.dwellSeconds <= 0) {
                true
            } else {
                synchronized(activeTracks) {
                    activeTracks.any { now - it.firstSeenMs >= profile.dwellSeconds * 1000L }
                }
            }
            if (dwellMet) {
                val frameBmp = Bitmap.createBitmap(snapshotArgb, snapW, snapH, Bitmap.Config.ARGB_8888)
                handleConfirmedDetections(
                    boxes = trackedBoxes,
                    frameBitmap = frameBmp,
                    sourceLabel = sourceLabel,
                    roiId = roiId,
                    allowVideoClip = allowVideoClip
                )
                frameBmp.recycle()
            }
        }
    }

    private fun updateTracksAndCheckTripwire(boxes: List<DetectionBox>, now: Long): List<DetectionBox> {
        val tw = _uiState.value.tripwire
        var crossedCountDelta = 0
        val out = ArrayList<DetectionBox>(boxes.size)

        synchronized(activeTracks) {
            activeTracks.removeAll { now - it.lastSeenMs > 2200L }

            for (b in boxes) {
                val cx = (b.x0 + b.x1) * 0.5f
                val cy = (b.y0 + b.y1) * 0.5f

                val matched = activeTracks
                    .filter { it.category == b.category }
                    .minByOrNull { hypot(it.cx - cx, it.cy - cy) }
                    ?.takeIf { hypot(it.cx - cx, it.cy - cy) < 0.18f }

                val trackId = if (matched != null) {
                    if (tw.enabled && segmentsIntersect(matched.cx, matched.cy, cx, cy, tw.x0, tw.y0, tw.x1, tw.y1)) {
                        crossedCountDelta++
                    }
                    matched.cx = cx
                    matched.cy = cy
                    matched.lastSeenMs = now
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

    private fun segmentsIntersect(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float
    ): Boolean {
        fun ccw(p1x: Float, p1y: Float, p2x: Float, p2y: Float, p3x: Float, p3y: Float): Float {
            return (p3y - p1y) * (p2x - p1x) - (p2y - p1y) * (p3x - p1x)
        }
        val d1 = ccw(cx, cy, dx, dy, ax, ay)
        val d2 = ccw(cx, cy, dx, dy, bx, by)
        val d3 = ccw(ax, ay, bx, by, cx, cy)
        val d4 = ccw(ax, ay, bx, by, dx, dy)
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) &&
            ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
    }

    private fun advanceCalibrationStep(isVideo: Boolean) {
        calibFrameCount++
        val progress = (calibFrameCount.toFloat() / calibTargetFrames.toFloat()).coerceIn(0f, 1f)
        if (calibFrameCount < calibTargetFrames) {
            _uiState.update { it.copy(calibrationProgress = progress) }
            return
        }

        val raw = NativeCore.nativeComputeAutoCalibration(nativeHandle)
        val res = NativeCore.parseAutoCalibration(raw)
        val sourceTag = if (isVideo) "Video Auto-Calib" else "Camera Auto-Calib"

        _uiState.update { state ->
            if (isVideo) {
                val updated = state.videoProfile.copy(
                    sensitivity = res.recommendedSensitivity,
                    minAreaPct = res.recommendedMinAreaPct,
                    calibratedFrom = sourceTag
                )
                store.saveVideoProfile(updated)
                state.copy(
                    videoProfile = updated,
                    isCalibrating = false,
                    calibrationProgress = 1f,
                    lastCalibResult = res,
                    showTransferReady = true,
                    statusMessage = "Calibrated on video: Sensitivity ${res.recommendedSensitivity}% (noise RMS ${"%.1f".format(res.ambientNoiseRms)})"
                )
            } else {
                val updated = state.cameraProfile.copy(
                    sensitivity = res.recommendedSensitivity,
                    minAreaPct = res.recommendedMinAreaPct,
                    calibratedFrom = sourceTag
                )
                store.saveCameraProfile(updated)
                state.copy(
                    cameraProfile = updated,
                    isCalibrating = false,
                    calibrationProgress = 1f,
                    lastCalibResult = res,
                    statusMessage = "Camera auto-calibrated: Sensitivity ${res.recommendedSensitivity}%"
                )
            }
        }
    }

    private fun handleConfirmedDetections(
        boxes: List<DetectionBox>,
        frameBitmap: Bitmap?,
        sourceLabel: String,
        roiId: Int,
        allowVideoClip: Boolean
    ) {
        val now = System.currentTimeMillis()
        val settings = _uiState.value.pushSettings
        if (now - lastAlertMs < settings.cooldownSec * 1000L) {
            return
        }
        lastAlertMs = now

        val primary = boxes.maxByOrNull { it.confidence } ?: return
        val roiName = _uiState.value.rois.firstOrNull { it.id == roiId }?.name ?: "Zone $roiId"

        if (settings.playSirenOnDetect) {
            playAlertTone()
        }

        val annotated = if (frameBitmap != null) {
            mediaCapture.renderAnnotatedSnapshot(frameBitmap, boxes, _uiState.value.rois)
        } else {
            null
        }

        var savedImageUri: String? = null
        if (settings.saveSnapshots && annotated != null) {
            savedImageUri = mediaCapture.saveSnapshotToGallery(
                annotated,
                primary.category.label.lowercase()
            )?.toString()
        }

        if (allowVideoClip && settings.saveVideoClips) {
            val started = mediaCapture.startOrExtendClipRecording(videoCaptureRef) { finalizedUri ->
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
                }
            }
        }

        if (settings.localNotificationsEnabled) {
            pushManager.sendLocalNotification(primary, roiName, annotated)
        }

        val jpegBytes = annotated?.let { mediaCapture.bitmapToJpegBytes(it) }
        if (settings.remoteNtfyTopic.isNotBlank() || settings.customWebhookUrl.isNotBlank()) {
            viewModelScope.launch {
                pushManager.dispatchRemotePush(settings, primary, roiName, jpegBytes)
            }
        }

        annotated?.recycle()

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
            val tg = ToneGenerator(AudioManager.STREAM_ALARM, 80)
            tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)
        } catch (_: Throwable) {
        }
    }

    private fun updateFps() {
        val now = SystemClock.elapsedRealtimeNanos()
        if (lastFrameTsNs != 0L) {
            val dt = (now - lastFrameTsNs) / 1_000_000_000f
            if (dt > 0.001f && dt < 2.0f) {
                val instantFps = 1f / dt
                _uiState.update { it.copy(fps = if (it.fps == 0f) instantFps else it.fps * 0.85f + instantFps * 0.15f) }
            }
        }
        lastFrameTsNs = now
    }

    override fun onCleared() {
        isCleared.set(true)
        super.onCleared()
        videoJob?.cancel()
        clipStopJob?.cancel()
        mediaCapture.stopClipRecording()
        detector.closeInterpreter()
        val h = nativeHandle
        nativeHandle = 0L
        if (h != 0L && !isVideoFrameRunning.get() && !isAiRunning.get()) {
            NativeCore.nativeDestroyEngine(h)
        }
    }
}
