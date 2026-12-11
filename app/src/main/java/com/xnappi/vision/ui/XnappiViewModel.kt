package com.xnappi.vision.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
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
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

data class XnappiUiState(
    val isArmed: Boolean = true,
    val feedSource: FeedSource = FeedSource.CAMERA,
    val selectedVideoUri: Uri? = null,
    val videoFrame: Bitmap? = null,
    val rois: List<RoiConfig> = emptyList(),
    val selectedRoiId: Int? = null,
    val drawRoiMode: Boolean = false,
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
    val fps: Float = 0f,
    val inferenceMs: Float = 0f,
    val motionScore: Float = 0f,
    val digitalZoomRatio: Float = 1.0f,
    val pushSettings: PushSettings = PushSettings(),
    val events: List<DetectionEvent> = emptyList(),
    val statusMessage: String? = null
) {
    val activeProfile: SensitivityProfile
        get() = if (feedSource == FeedSource.CAMERA) cameraProfile else videoProfile
}

class XnappiViewModel(application: Application) : AndroidViewModel(application) {

    private val store = ProfileStore(application)
    private val profiler = ChipsetProfiler(application)
    private val detector = ObjectDetectorEngine(application)
    private val mediaCapture = MediaCaptureManager(application)
    private val pushManager = PushAlertManager(application)
    private val videoRunner = VideoTestRunner(application)

    private var nativeHandle: Long = 0L
    private var activeBackend: AcceleratorMode = AcceleratorMode.CPU
    private var videoJob: Job? = null
    private var clipStopJob: Job? = null
    private var videoCaptureRef: VideoCapture<Recorder>? = null

    private var calibFrameCount = 0
    private val calibTargetFrames = 24
    private var lastFrameTsNs = 0L
    private var lastAlertMs = 0L
    private val isProcessing = AtomicBoolean(false)

    private val roiPalette = longArrayOf(0xFF38BDF8, 0xFFF59E0B, 0xFF34D399, 0xFFF472B6, 0xFFA78BFA)

    private val _uiState = MutableStateFlow(
        XnappiUiState(
            rois = store.loadRois(),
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
            val initialBackend = profiler.chooseOptimalAccelerator(_uiState.value.requestedAccelerator, 0f)
            activeBackend = detector.init(initialBackend)
            _uiState.update {
                it.copy(chipsetInfo = profiler.detectChipset(activeBackend))
            }
        }
    }

    fun attachVideoCapture(vc: VideoCapture<Recorder>?) {
        videoCaptureRef = vc
    }

    fun toggleArmed() {
        _uiState.update { it.copy(isArmed = !it.isArmed, detections = emptyList()) }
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

    fun addRoi(x0: Float, y0: Float, x1: Float, y1: Float) {
        val current = _uiState.value.rois
        val nextId = (current.maxOfOrNull { it.id } ?: 0) + 1
        val color = roiPalette[(nextId - 1) % roiPalette.size]
        val roi = RoiConfig(
            id = nextId,
            name = "Zone $nextId",
            x0 = x0,
            y0 = y0,
            x1 = x1,
            y1 = y1,
            enabled = true,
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

    fun renameRoi(id: Int, newName: String) {
        val clean = newName.trim().take(24).ifEmpty { "Zone $id" }
        val updated = _uiState.value.rois.map { r ->
            if (r.id == id) r.copy(name = clean) else r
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
            val optimal = profiler.chooseOptimalAccelerator(mode, _uiState.value.inferenceMs)
            activeBackend = detector.init(optimal)
            _uiState.update {
                it.copy(
                    chipsetInfo = profiler.detectChipset(activeBackend),
                    statusMessage = "Accelerator switched to ${activeBackend.label}"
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
        if (source == FeedSource.CAMERA) {
            videoJob?.cancel()
            videoJob = null
            _uiState.update {
                it.copy(
                    feedSource = FeedSource.CAMERA,
                    videoFrame = null,
                    detections = emptyList(),
                    activeCropRect = null
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    feedSource = FeedSource.VIDEO_TEST,
                    selectedVideoUri = videoUri,
                    detections = emptyList(),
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
            videoRunner.streamFrames(uri, fps = 8) { bmp ->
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

    fun analyzeCameraImage(imageProxy: ImageProxy) {
        if (_uiState.value.feedSource != FeedSource.CAMERA || !isProcessing.compareAndSet(false, true)) {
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

            updateFps()

            if (state.isCalibrating) {
                NativeCore.nativeAddCalibrationSampleY(
                    nativeHandle,
                    yPlane.buffer,
                    w,
                    h,
                    yPlane.rowStride,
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
                roiFlat,
                profile.sensitivity,
                profile.minAreaPct,
                profile.strideStep
            )
            val motion = NativeCore.parseMotionAnalysis(rawMotion, rois.size)
            updateRoiEnergies(motion.perRoiEnergy, motion.maxMotionScore)

            if (!state.isArmed || !motion.triggered) {
                _uiState.update {
                    it.copy(
                        detections = if (motion.maxMotionScore < 0.05f) emptyList() else it.detections,
                        activeCropRect = null
                    )
                }
                return
            }

            NativeCore.nativeExtractYuvCropToRgb(
                yPlane.buffer,
                uPlane.buffer,
                vPlane.buffer,
                w,
                h,
                yPlane.rowStride,
                uPlane.rowStride,
                uPlane.pixelStride,
                motion.cropX0,
                motion.cropY0,
                motion.cropX1,
                motion.cropY1,
                detector.rgbInputBuffer,
                ObjectDetectorEngine.INPUT_SIZE
            )

            val (boxes, inferMs) = detector.detectFromRgbBuffer(
                motion.cropX0,
                motion.cropY0,
                motion.cropX1,
                motion.cropY1,
                motion.triggeredRoiId,
                profile
            )

            maybeSwitchAccelerator(inferMs)

            _uiState.update {
                it.copy(
                    detections = boxes,
                    inferenceMs = inferMs,
                    activeCropRect = floatArrayOf(motion.cropX0, motion.cropY0, motion.cropX1, motion.cropY1)
                )
            }

            if (boxes.isNotEmpty()) {
                val frameBmp = yuvToBitmap(imageProxy)
                handleConfirmedDetections(
                    boxes = boxes,
                    frameBitmap = frameBmp,
                    sourceLabel = "Camera",
                    roiId = motion.triggeredRoiId,
                    allowVideoClip = true
                )
                frameBmp?.recycle()
            }
        } finally {
            isProcessing.set(false)
            imageProxy.close()
        }
    }

    private fun analyzeVideoBitmap(bitmap: Bitmap) {
        if (nativeHandle == 0L || !isProcessing.compareAndSet(false, true)) {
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
            updateRoiEnergies(motion.perRoiEnergy, motion.maxMotionScore)

            var detectedBoxes: List<DetectionBox> = emptyList()
            var inferMs = state.inferenceMs
            var cropRect: FloatArray? = null

            if (state.isArmed && motion.triggered) {
                NativeCore.nativeExtractArgbCropToRgb(
                    pixels,
                    w,
                    h,
                    motion.cropX0,
                    motion.cropY0,
                    motion.cropX1,
                    motion.cropY1,
                    detector.rgbInputBuffer,
                    ObjectDetectorEngine.INPUT_SIZE
                )
                val (boxes, ms) = detector.detectFromRgbBuffer(
                    motion.cropX0,
                    motion.cropY0,
                    motion.cropX1,
                    motion.cropY1,
                    motion.triggeredRoiId,
                    profile
                )
                detectedBoxes = boxes
                inferMs = ms
                cropRect = floatArrayOf(motion.cropX0, motion.cropY0, motion.cropX1, motion.cropY1)
                maybeSwitchAccelerator(ms)

                if (boxes.isNotEmpty()) {
                    handleConfirmedDetections(
                        boxes = boxes,
                        frameBitmap = bitmap,
                        sourceLabel = "Video Test",
                        roiId = motion.triggeredRoiId,
                        allowVideoClip = false
                    )
                }
            }

            _uiState.update {
                it.copy(
                    videoFrame = bitmap,
                    detections = detectedBoxes,
                    inferenceMs = inferMs,
                    activeCropRect = cropRect
                )
            }
        } finally {
            isProcessing.set(false)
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
            state.copy(events = updated)
        }
    }

    private fun maybeSwitchAccelerator(inferMs: Float) {
        val desired = profiler.chooseOptimalAccelerator(_uiState.value.requestedAccelerator, inferMs)
        if (desired != activeBackend) {
            activeBackend = detector.init(desired)
            _uiState.update {
                it.copy(chipsetInfo = profiler.detectChipset(activeBackend))
            }
        }
    }

    private fun updateRoiEnergies(energies: FloatArray, maxScore: Float) {
        _uiState.update { state ->
            val updatedRois = state.rois.mapIndexed { idx, roi ->
                val e = energies.getOrElse(idx) { 0f }
                if (kotlin.math.abs(roi.motionEnergy - e) > 0.02f) roi.copy(motionEnergy = e) else roi
            }
            state.copy(rois = updatedRois, motionScore = maxScore)
        }
    }

    private fun updateFps() {
        val now = SystemClock.elapsedRealtimeNanos()
        if (lastFrameTsNs != 0L) {
            val dt = (now - lastFrameTsNs) / 1_000_000_000f
            if (dt > 0.001f) {
                val instantFps = 1f / dt
                _uiState.update { it.copy(fps = if (it.fps == 0f) instantFps else it.fps * 0.8f + instantFps * 0.2f) }
            }
        }
        lastFrameTsNs = now
    }

    private fun yuvToBitmap(image: ImageProxy): Bitmap? {
        return try {
            val w = image.width
            val h = image.height
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val ySize = yPlane.buffer.remaining()
            val uSize = uPlane.buffer.remaining()
            val vSize = vPlane.buffer.remaining()

            val nv21 = ByteArray(ySize + uSize + vSize)
            yPlane.buffer.duplicate().get(nv21, 0, ySize)
            vPlane.buffer.duplicate().get(nv21, ySize, vSize)
            uPlane.buffer.duplicate().get(nv21, ySize + vSize, uSize)

            val yuvImage = YuvImage(nv21, ImageFormat.NV21, w, h, null)
            val out = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, w, h), 85, out)
            val bytes = out.toByteArray()
            val rawBmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val rot = image.imageInfo.rotationDegrees
            if (rot == 0) {
                rawBmp
            } else {
                val m = Matrix().apply { postRotate(rot.toFloat()) }
                val rotated = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true)
                rawBmp.recycle()
                rotated
            }
        } catch (_: Throwable) {
            null
        }
    }

    override fun onCleared() {
        super.onCleared()
        videoJob?.cancel()
        clipStopJob?.cancel()
        mediaCapture.stopClipRecording()
        detector.closeInterpreter()
        if (nativeHandle != 0L) {
            NativeCore.nativeDestroyEngine(nativeHandle)
            nativeHandle = 0L
        }
    }
}
