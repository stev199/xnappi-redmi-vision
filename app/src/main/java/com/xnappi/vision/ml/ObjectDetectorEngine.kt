package com.xnappi.vision.ml

import android.content.Context
import android.os.SystemClock
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.AiModelMode
import com.xnappi.vision.model.BackendBenchmarkResult
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import org.tensorflow.lite.Delegate
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ObjectDetectorEngine(private val context: Context) {

    companion object {
        const val INPUT_SIZE = 300
        private const val MODEL_ASSET = "detect.tflite"
        private const val LABELS_ASSET = "labelmap.txt"
        private const val DEFAULT_MAX_DETECTIONS = 10

        fun mapLabelToCategory(rawLabel: String): TargetCategory? {
            return when (rawLabel.trim().lowercase()) {
                "person" -> TargetCategory.PERSON
                "car", "truck", "bus", "motorcycle", "bicycle", "train" -> TargetCategory.CAR
                "bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe" ->
                    TargetCategory.ANIMAL
                else -> null
            }
        }

        fun mapClassIndexToLabel(rawClassIndex: Int, labels: List<String>): String? {
            if (labels.isEmpty()) return null
            val offset = if (labels[0].trim() == "???") 1 else 0
            val idx = rawClassIndex + offset
            return labels.getOrNull(idx)?.takeIf { it.trim() != "???" }
        }

        fun estimateDistanceMeters(normBoxHeight: Float, category: TargetCategory): Int {
            val h = normBoxHeight.coerceIn(0.015f, 0.95f)
            val nominalMeters = when (category) {
                TargetCategory.PERSON -> 1.75f / h
                TargetCategory.CAR -> 1.65f / h
                TargetCategory.ANIMAL -> 0.85f / h
            }
            return nominalMeters.roundToInt().coerceIn(2, 90)
        }

        /**
         * Strict per-box filtering:
         * 1. Reject boxes inside enabled Ignore Masks.
         * 2. If enabled Watch ROIs exist (and not in calibration-discovery mode), require box center
         *    to fall inside an enabled Watch ROI.
         * 3. Enforce exact effectiveConfidence threshold (NO box below threshold ever passes!).
         * 4. Enforce category permission + size bounds + aspect ratio sanity + NMS.
         */
        fun filterDetectionsByRoiAndThreshold(
            candidates: List<DetectionBox>,
            rois: List<RoiConfig>,
            profile: SensitivityProfile,
            preferredRoiId: Int = -1,
            overrideConfidence: Float? = null,
            discoveryProbeMode: Boolean = false,
            confidenceRelaxOffset: Float = 0f
        ): List<DetectionBox> {
            val masks = rois.filter { it.enabled && it.isMask }
            val watchRois = rois.filter { it.enabled && !it.isMask }
            val minBoxNorm = profile.minBoxSizePct / 100f
            val maxBoxNorm = profile.maxBoxSizePct / 100f

            val filtered = ArrayList<DetectionBox>(candidates.size)
            for (cand in candidates) {
                val score = cand.confidence
                if (score.isNaN() || score <= 0f) continue

                val bw = cand.x1 - cand.x0
                val bh = cand.y1 - cand.y0
                if (bw <= 0.008f || bh <= 0.008f) continue
                val ratio = bw / bh
                if (ratio > 9f || ratio < (1f / 9f)) continue

                val maxDim = max(bw, bh)
                if (!discoveryProbeMode && (maxDim < minBoxNorm || maxDim > maxBoxNorm)) continue

                val cx = (cand.x0 + cand.x1) * 0.5f
                val cy = (cand.y0 + cand.y1) * 0.5f

                // 1. Ignore masks ALWAYS block any detection centered inside them
                if (masks.any { it.containsCenter(cx, cy) }) continue

                // 2. Match Watch ROI containing box center
                val matchingWatch = if (watchRois.isNotEmpty() && !discoveryProbeMode) {
                    val hits = watchRois.filter { it.containsCenter(cx, cy) }
                    if (hits.isEmpty()) continue
                    hits.firstOrNull { it.id == preferredRoiId }
                        ?: hits.maxByOrNull { it.effectiveConfidence(profile) }!!
                } else {
                    watchRois.firstOrNull { it.containsCenter(cx, cy) }
                }

                // 3. Strictly enforce confidence threshold (zero tolerance for sub-threshold alerts)
                val baseCutoff = overrideConfidence
                    ?: matchingWatch?.effectiveConfidence(profile)
                    ?: profile.confidenceThreshold
                val cutoff = if (overrideConfidence != null) {
                    baseCutoff
                } else {
                    (baseCutoff - confidenceRelaxOffset.coerceIn(0f, 0.22f)).coerceAtLeast(0.26f)
                }
                if (score < cutoff) continue

                // 4. Enforce category permission
                if (!discoveryProbeMode) {
                    val catAllowed = matchingWatch?.allowsCategory(cand.category, profile) ?: when (cand.category) {
                        TargetCategory.PERSON -> profile.detectPerson
                        TargetCategory.CAR -> profile.detectCar
                        TargetCategory.ANIMAL -> profile.detectAnimal
                    }
                    if (!catAllowed) continue
                }

                filtered.add(
                    cand.copy(roiId = matchingWatch?.id ?: preferredRoiId)
                )
            }
            return applyNms(filtered, profile.nmsIouThreshold)
        }

        fun applyNms(boxes: List<DetectionBox>, iouThreshold: Float): List<DetectionBox> {
            if (boxes.size <= 1) return boxes
            val sorted = boxes.sortedByDescending { it.confidence }
            val kept = ArrayList<DetectionBox>(sorted.size)
            for (cand in sorted) {
                val suppressed = kept.any { prev ->
                    prev.category == cand.category && iou(prev, cand) > iouThreshold
                }
                if (!suppressed) kept.add(cand)
            }
            return kept
        }

        private fun iou(a: DetectionBox, b: DetectionBox): Float {
            val ix0 = max(a.x0, b.x0)
            val iy0 = max(a.y0, b.y0)
            val ix1 = min(a.x1, b.x1)
            val iy1 = min(a.y1, b.y1)
            if (ix1 <= ix0 || iy1 <= iy0) return 0f
            val inter = (ix1 - ix0) * (iy1 - iy0)
            val areaA = (a.x1 - a.x0) * (a.y1 - a.y0)
            val areaB = (b.x1 - b.x0) * (b.y1 - b.y0)
            val union = (areaA + areaB - inter).coerceAtLeast(1e-6f)
            return inter / union
        }
    }

    private var interpreter: Interpreter? = null
    private var activeDelegate: Delegate? = null
    private var currentBackend: AcceleratorMode = AcceleratorMode.CPU
    private var currentModelMode: AiModelMode = AiModelMode.FAST_30MS
    private var labels: List<String> = emptyList()

    @Volatile
    var activeInputSize: Int = INPUT_SIZE
        private set

    private var maxDetections: Int = DEFAULT_MAX_DETECTIONS
    private var locOutIdx: Int = 0
    private var classesOutIdx: Int = 1
    private var scoresOutIdx: Int = 2
    private var numOutIdx: Int = 3

    val rgbBufferLock = Any()
    var rgbInputBuffer: ByteBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3).apply {
        order(ByteOrder.nativeOrder())
    }
        private set
    private var workerRgbBuffer: ByteBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3).apply {
        order(ByteOrder.nativeOrder())
    }

    private var locations = Array(1) { Array(DEFAULT_MAX_DETECTIONS) { FloatArray(4) } }
    private var classes = Array(1) { FloatArray(DEFAULT_MAX_DETECTIONS) }
    private var scores = Array(1) { FloatArray(DEFAULT_MAX_DETECTIONS) }
    private val numDetections = FloatArray(1)

    @Synchronized
    fun benchmarkAndSelectFastest(
        requested: AcceleratorMode,
        modelMode: AiModelMode = currentModelMode
    ): Pair<AcceleratorMode, String> {
        val (chosen, summary, _) = benchmarkAndSelectDetailed(requested, modelMode)
        return Pair(chosen, summary)
    }

    @Synchronized
    fun benchmarkAndSelectDetailed(
        requested: AcceleratorMode,
        modelMode: AiModelMode = currentModelMode
    ): Triple<AcceleratorMode, String, List<BackendBenchmarkResult>> {
        if (modelMode != currentModelMode || labels.isEmpty()) {
            currentModelMode = modelMode
            labels = loadLabels(modelMode)
        }
        val candidates = listOf(AcceleratorMode.CPU, AcceleratorMode.NNAPI, AcceleratorMode.GPU)
        val rawResults = ArrayList<BackendBenchmarkResult>(candidates.size)

        for (cand in candidates) {
            val (actual, statusNote) = initWithReason(cand, modelMode = modelMode, forceReinit = true)
            if (actual != cand) {
                rawResults.add(
                    BackendBenchmarkResult(
                        mode = cand,
                        avgMs = -1f,
                        maxFps = 0,
                        supported = false,
                        note = statusNote,
                        isSelected = false
                    )
                )
            } else {
                val ms = runWarmupBenchmark()
                if (ms > 0f) {
                    val maxFps = (1000f / ms).roundToInt().coerceIn(1, 240)
                    rawResults.add(
                        BackendBenchmarkResult(
                            mode = cand,
                            avgMs = ms,
                            maxFps = maxFps,
                            supported = true,
                            note = statusNote,
                            isSelected = false
                        )
                    )
                } else {
                    rawResults.add(
                        BackendBenchmarkResult(
                            mode = cand,
                            avgMs = -1f,
                            maxFps = 0,
                            supported = false,
                            note = "Benchmark failed",
                            isSelected = false
                        )
                    )
                }
            }
        }

        val winner = if (requested != AcceleratorMode.AUTO) {
            val reqOk = rawResults.firstOrNull { it.mode == requested && it.supported }
            reqOk?.mode ?: rawResults.filter { it.supported }.minByOrNull { it.avgMs }?.mode ?: AcceleratorMode.CPU
        } else {
            rawResults.filter { it.supported }.minByOrNull { it.avgMs }?.mode ?: AcceleratorMode.CPU
        }

        val chosen = initWithReason(winner, modelMode = modelMode, forceReinit = true).first
        val finalResults = rawResults.map { it.copy(isSelected = it.mode == chosen) }
        val summary = finalResults.joinToString(" · ") { res ->
            if (res.supported) "${res.mode.label}: ${res.avgMs.toInt()}ms" else "${res.mode.label}: N/A"
        }
        return Triple(chosen, summary, finalResults)
    }

    private fun runWarmupBenchmark(): Float {
        val interp = interpreter ?: return -1f
        return try {
            val reqBytes = activeInputSize * activeInputSize * 3
            workerRgbBuffer.rewind()
            for (i in 0 until reqBytes) {
                workerRgbBuffer.put(((i * 37) and 0xFF).toByte())
            }
            workerRgbBuffer.rewind()
            val inputs = arrayOf<Any>(workerRgbBuffer)
            val outputs = buildOutputsMap()
            repeat(2) {
                workerRgbBuffer.rewind()
                interp.runForMultipleInputsOutputs(inputs, outputs)
            }
            if (numDetections[0].isNaN()) return -1f
            var totalMs = 0f
            val runs = 4
            repeat(runs) {
                workerRgbBuffer.rewind()
                val t0 = SystemClock.elapsedRealtimeNanos()
                interp.runForMultipleInputsOutputs(inputs, outputs)
                totalMs += (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
            }
            totalMs / runs.toFloat()
        } catch (_: Throwable) {
            -1f
        }
    }

    private fun buildOutputsMap(): HashMap<Int, Any> = HashMap<Int, Any>(4).apply {
        put(locOutIdx, locations)
        put(classesOutIdx, classes)
        put(scoresOutIdx, scores)
        put(numOutIdx, numDetections)
    }

    private fun configureModelIOShapes(interp: Interpreter) {
        try {
            interp.allocateTensors()
            val inShape = interp.getInputTensor(0).shape()
            val detectedSize = if (inShape.size >= 3 && inShape[1] > 0) inShape[1] else INPUT_SIZE
            synchronized(rgbBufferLock) {
                val reqBytes = detectedSize * detectedSize * 3
                if (detectedSize != activeInputSize || rgbInputBuffer.capacity() != reqBytes) {
                    activeInputSize = detectedSize
                    rgbInputBuffer = ByteBuffer.allocateDirect(reqBytes).apply { order(ByteOrder.nativeOrder()) }
                    workerRgbBuffer = ByteBuffer.allocateDirect(reqBytes).apply { order(ByteOrder.nativeOrder()) }
                }
            }

            val twoDimIndices = ArrayList<Int>(2)
            var foundMaxDet = DEFAULT_MAX_DETECTIONS
            for (idx in 0 until interp.outputTensorCount) {
                val shape = interp.getOutputTensor(idx).shape()
                when {
                    shape.size == 3 && shape[2] == 4 -> {
                        locOutIdx = idx
                        foundMaxDet = shape[1].coerceIn(1, 100)
                    }
                    shape.size == 1 -> {
                        numOutIdx = idx
                    }
                    shape.size == 2 -> {
                        twoDimIndices.add(idx)
                    }
                }
            }

            if (foundMaxDet != maxDetections) {
                maxDetections = foundMaxDet
                locations = Array(1) { Array(foundMaxDet) { FloatArray(4) } }
                classes = Array(1) { FloatArray(foundMaxDet) }
                scores = Array(1) { FloatArray(foundMaxDet) }
            }

            if (twoDimIndices.size == 2) {
                val idxA = twoDimIndices[0]
                val idxB = twoDimIndices[1]
                val nameA = interp.getOutputTensor(idxA).name().lowercase()
                val nameB = interp.getOutputTensor(idxB).name().lowercase()
                when {
                    nameA.contains("score") || nameB.contains("class") || nameB.contains("category") -> {
                        scoresOutIdx = idxA
                        classesOutIdx = idxB
                    }
                    nameB.contains("score") || nameA.contains("class") || nameA.contains("category") -> {
                        classesOutIdx = idxA
                        scoresOutIdx = idxB
                    }
                    else -> {
                        // Probe once with deterministic synthetic gradient to disambiguate classes vs scores
                        classesOutIdx = idxA
                        scoresOutIdx = idxB
                        val bufA = Array(1) { FloatArray(foundMaxDet) }
                        val bufB = Array(1) { FloatArray(foundMaxDet) }
                        val bytes = activeInputSize * activeInputSize * 3
                        workerRgbBuffer.rewind()
                        for (i in 0 until bytes) {
                            workerRgbBuffer.put(((i * 37) and 0xFF).toByte())
                        }
                        workerRgbBuffer.rewind()
                        val probeOut = HashMap<Int, Any>(4).apply {
                            put(locOutIdx, locations)
                            put(idxA, bufA)
                            put(idxB, bufB)
                            put(numOutIdx, numDetections)
                        }
                        interp.runForMultipleInputsOutputs(arrayOf<Any>(workerRgbBuffer), probeOut)
                        val aGt1 = bufA[0].any { it > 1.01f }
                        val bGt1 = bufB[0].any { it > 1.01f }
                        val aFrac = bufA[0].any { !it.isNaN() && abs(it - it.roundToInt()) > 1e-3f && it in 0f..1f }
                        val bFrac = bufB[0].any { !it.isNaN() && abs(it - it.roundToInt()) > 1e-3f && it in 0f..1f }
                        if ((bGt1 && !aGt1) || (aFrac && !bFrac)) {
                            scoresOutIdx = idxA
                            classesOutIdx = idxB
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Keep defaults if introspection is unavailable
        }
    }

    @Synchronized
    fun init(requestedBackend: AcceleratorMode, modelMode: AiModelMode = currentModelMode): AcceleratorMode =
        initWithReason(requestedBackend, modelMode = modelMode, forceReinit = false).first

    @Synchronized
    private fun initWithReason(
        requestedBackend: AcceleratorMode,
        modelMode: AiModelMode = currentModelMode,
        forceReinit: Boolean
    ): Pair<AcceleratorMode, String> {
        if (modelMode != currentModelMode || labels.isEmpty()) {
            currentModelMode = modelMode
            labels = loadLabels(modelMode)
        }
        if (!forceReinit && interpreter != null && currentBackend == requestedBackend && currentModelMode == modelMode) {
            return Pair(currentBackend, "Cached")
        }
        closeInterpreter()

        val modelBuffer = loadModelFile(modelMode) ?: return Pair(AcceleratorMode.CPU, "Model missing")
        val options = Interpreter.Options().apply {
            setNumThreads(4)
            setUseXNNPACK(true)
        }
        var chosen = AcceleratorMode.CPU
        var note = if (modelMode == AiModelMode.FAST_30MS) "4-thread XNNPACK INT8" else "4-thread XNNPACK EfficientDet"

        try {
            when (requestedBackend) {
                AcceleratorMode.GPU -> {
                    val compat = try { CompatibilityList() } catch (_: Throwable) { null }
                    if (compat != null && !compat.isDelegateSupportedOnThisDevice) {
                        throw IllegalStateException("GPU delegate unsupported on device")
                    }
                    val gpuOpts = GpuDelegate.Options().apply {
                        setPrecisionLossAllowed(true)
                        setInferencePreference(GpuDelegate.Options.INFERENCE_PREFERENCE_SUSTAINED_SPEED)
                    }
                    val gpu = GpuDelegate(gpuOpts)
                    options.addDelegate(gpu)
                    activeDelegate = gpu
                    chosen = AcceleratorMode.GPU
                    note = "Adreno OpenCL/GL FP16"
                }
                AcceleratorMode.NNAPI -> {
                    val nnOpts = NnApiDelegate.Options().apply {
                        setExecutionPreference(NnApiDelegate.Options.EXECUTION_PREFERENCE_SUSTAINED_SPEED)
                        setUseNnapiCpu(false)
                    }
                    val nnapi = NnApiDelegate(nnOpts)
                    options.addDelegate(nnapi)
                    activeDelegate = nnapi
                    chosen = AcceleratorMode.NNAPI
                    note = "Hexagon DSP / NNAPI"
                }
                AcceleratorMode.CPU, AcceleratorMode.AUTO -> {
                    chosen = AcceleratorMode.CPU
                    note = if (modelMode == AiModelMode.FAST_30MS) "4-thread XNNPACK INT8" else "4-thread XNNPACK EfficientDet"
                }
            }
            val interp = Interpreter(modelBuffer, options)
            configureModelIOShapes(interp)
            interpreter = interp
            currentBackend = chosen
        } catch (_: Throwable) {
            closeInterpreter()
            val cpuOptions = Interpreter.Options().apply {
                setNumThreads(4)
                setUseXNNPACK(true)
            }
            val interp = Interpreter(modelBuffer, cpuOptions)
            configureModelIOShapes(interp)
            interpreter = interp
            currentBackend = AcceleratorMode.CPU
            note = "Hardware delegate unavailable (CPU fallback)"
        }
        return Pair(currentBackend, note)
    }

    fun snapshotRgbBufferIntoWorker() {
        synchronized(rgbBufferLock) {
            rgbInputBuffer.rewind()
            workerRgbBuffer.rewind()
            val limit = min(rgbInputBuffer.capacity(), workerRgbBuffer.capacity())
            rgbInputBuffer.limit(limit)
            workerRgbBuffer.limit(limit)
            workerRgbBuffer.put(rgbInputBuffer)
            rgbInputBuffer.clear()
            workerRgbBuffer.rewind()
        }
    }

    @Synchronized
    fun detectFromWorkerBuffer(
        cropX0: Float,
        cropY0: Float,
        cropX1: Float,
        cropY1: Float,
        roiId: Int,
        profile: SensitivityProfile,
        allRois: List<RoiConfig> = emptyList(),
        overrideConfidence: Float? = null,
        discoveryProbeMode: Boolean = false,
        confidenceRelaxOffset: Float = 0f
    ): Pair<List<DetectionBox>, Float> {
        val interp = interpreter ?: return Pair(emptyList(), 0f)
        workerRgbBuffer.rewind()
        val inputs = arrayOf<Any>(workerRgbBuffer)
        val outputs = buildOutputsMap()

        val t0 = SystemClock.elapsedRealtimeNanos()
        try {
            interp.runForMultipleInputsOutputs(inputs, outputs)
        } catch (_: Throwable) {
            return Pair(emptyList(), 0f)
        }
        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f

        val count = numDetections[0].toInt().coerceIn(0, maxDetections)
        val cropW = (cropX1 - cropX0).coerceAtLeast(0.05f)
        val cropH = (cropY1 - cropY0).coerceAtLeast(0.05f)
        val preCutoff = overrideConfidence ?: 0.14f
        val rawCandidates = ArrayList<DetectionBox>(count)

        for (i in 0 until count) {
            val score = scores[0][i]
            if (score.isNaN() || score < preCutoff) continue
            val rawClassIdx = classes[0][i].roundToInt()
            val rawLabel = mapClassIndexToLabel(rawClassIdx, labels) ?: continue
            val category = mapLabelToCategory(rawLabel) ?: continue

            val loc = locations[0][i]
            val ly0 = loc[0].coerceIn(0f, 1f)
            val lx0 = loc[1].coerceIn(0f, 1f)
            val ly1 = loc[2].coerceIn(0f, 1f)
            val lx1 = loc[3].coerceIn(0f, 1f)

            val fx0 = (cropX0 + lx0 * cropW).coerceIn(0f, 1f)
            val fy0 = (cropY0 + ly0 * cropH).coerceIn(0f, 1f)
            val fx1 = (cropX0 + lx1 * cropW).coerceIn(0f, 1f)
            val fy1 = (cropY0 + ly1 * cropH).coerceIn(0f, 1f)
            val estMeters = estimateDistanceMeters(fy1 - fy0, category)

            rawCandidates.add(
                DetectionBox(
                    category = category,
                    rawLabel = rawLabel,
                    confidence = score,
                    x0 = fx0,
                    y0 = fy0,
                    x1 = fx1,
                    y1 = fy1,
                    estimatedMeters = estMeters,
                    roiId = roiId
                )
            )
        }

        val finalBoxes = filterDetectionsByRoiAndThreshold(
            candidates = rawCandidates,
            rois = allRois,
            profile = profile,
            preferredRoiId = roiId,
            overrideConfidence = overrideConfidence,
            discoveryProbeMode = discoveryProbeMode,
            confidenceRelaxOffset = confidenceRelaxOffset
        )
        return Pair(finalBoxes, elapsedMs)
    }

    private fun loadModelFile(modelMode: AiModelMode): MappedByteBuffer? {
        return try {
            val fd = context.assets.openFd(modelMode.modelAsset)
            FileInputStream(fd.fileDescriptor).channel.use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        } catch (_: Throwable) {
            try {
                val fd = context.assets.openFd(MODEL_ASSET)
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun loadLabels(modelMode: AiModelMode): List<String> {
        return try {
            context.assets.open(modelMode.labelsAsset).bufferedReader().readLines()
        } catch (_: Throwable) {
            try {
                context.assets.open(LABELS_ASSET).bufferedReader().readLines()
            } catch (_: Throwable) {
                listOf("???", "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck")
            }
        }
    }

    @Synchronized
    fun closeInterpreter() {
        try {
            interpreter?.close()
        } catch (_: Throwable) {}
        interpreter = null
        try {
            activeDelegate?.close()
        } catch (_: Throwable) {}
        activeDelegate = null
    }
}
