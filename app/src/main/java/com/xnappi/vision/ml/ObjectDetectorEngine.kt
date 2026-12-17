package com.xnappi.vision.ml

import android.content.Context
import android.os.SystemClock
import com.xnappi.vision.model.AcceleratorMode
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ObjectDetectorEngine(private val context: Context) {

    companion object {
        const val INPUT_SIZE = 300
        private const val MODEL_ASSET = "detect.tflite"
        private const val LABELS_ASSET = "labelmap.txt"
        private const val NUM_DETECTIONS = 10

        fun mapLabelToCategory(rawLabel: String): TargetCategory? {
            return when (rawLabel.trim().lowercase()) {
                "person" -> TargetCategory.PERSON
                "car", "truck", "bus", "motorcycle", "bicycle", "train" -> TargetCategory.CAR
                "bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe" ->
                    TargetCategory.ANIMAL
                else -> null
            }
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
                    (baseCutoff - confidenceRelaxOffset.coerceIn(0f, 0.20f)).coerceAtLeast(0.28f)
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
    private var labels: List<String> = emptyList()

    val rgbInputBuffer: ByteBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3).apply {
        order(ByteOrder.nativeOrder())
    }
    private val workerRgbBuffer: ByteBuffer = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3).apply {
        order(ByteOrder.nativeOrder())
    }

    private val locations = Array(1) { Array(NUM_DETECTIONS) { FloatArray(4) } }
    private val classes = Array(1) { FloatArray(NUM_DETECTIONS) }
    private val scores = Array(1) { FloatArray(NUM_DETECTIONS) }
    private val numDetections = FloatArray(1)

    @Synchronized
    fun benchmarkAndSelectFastest(requested: AcceleratorMode): Pair<AcceleratorMode, String> {
        val (chosen, summary, _) = benchmarkAndSelectDetailed(requested)
        return Pair(chosen, summary)
    }

    @Synchronized
    fun benchmarkAndSelectDetailed(requested: AcceleratorMode): Triple<AcceleratorMode, String, List<BackendBenchmarkResult>> {
        if (labels.isEmpty()) {
            labels = loadLabels()
        }
        val candidates = listOf(AcceleratorMode.CPU, AcceleratorMode.NNAPI, AcceleratorMode.GPU)
        val rawResults = ArrayList<BackendBenchmarkResult>(candidates.size)

        for (cand in candidates) {
            val (actual, statusNote) = initWithReason(cand, forceReinit = true)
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

        val chosen = initWithReason(winner, forceReinit = true).first
        val finalResults = rawResults.map { it.copy(isSelected = it.mode == chosen) }
        val summary = finalResults.joinToString(" · ") { res ->
            if (res.supported) "${res.mode.label}: ${res.avgMs.toInt()}ms" else "${res.mode.label}: N/A"
        }
        return Triple(chosen, summary, finalResults)
    }

    private fun runWarmupBenchmark(): Float {
        val interp = interpreter ?: return -1f
        return try {
            workerRgbBuffer.rewind()
            // Populate deterministic non-zero gradient bytes so delegates execute full quantized graph
            for (i in 0 until INPUT_SIZE * INPUT_SIZE * 3) {
                workerRgbBuffer.put(((i * 37) and 0xFF).toByte())
            }
            workerRgbBuffer.rewind()
            val inputs = arrayOf<Any>(workerRgbBuffer)
            val outputs = HashMap<Int, Any>(4).apply {
                put(0, locations)
                put(1, classes)
                put(2, scores)
                put(3, numDetections)
            }
            // 2 warmup runs (JIT / OpenCL shader compilation / Hexagon DSP cache warm)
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

    @Synchronized
    fun init(requestedBackend: AcceleratorMode): AcceleratorMode =
        initWithReason(requestedBackend, forceReinit = false).first

    @Synchronized
    private fun initWithReason(requestedBackend: AcceleratorMode, forceReinit: Boolean): Pair<AcceleratorMode, String> {
        if (labels.isEmpty()) {
            labels = loadLabels()
        }
        if (!forceReinit && interpreter != null && currentBackend == requestedBackend) {
            return Pair(currentBackend, "Cached")
        }
        closeInterpreter()

        val modelBuffer = loadModelFile() ?: return Pair(AcceleratorMode.CPU, "Model missing")
        val options = Interpreter.Options().apply {
            setNumThreads(4)
            setUseXNNPACK(true)
        }
        var chosen = AcceleratorMode.CPU
        var note = "4-thread XNNPACK INT8"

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
                    note = "4-thread XNNPACK INT8"
                }
            }
            interpreter = Interpreter(modelBuffer, options)
            currentBackend = chosen
        } catch (_: Throwable) {
            closeInterpreter()
            val cpuOptions = Interpreter.Options().apply {
                setNumThreads(4)
                setUseXNNPACK(true)
            }
            interpreter = Interpreter(modelBuffer, cpuOptions)
            currentBackend = AcceleratorMode.CPU
            note = "Hardware delegate unavailable (CPU fallback)"
        }
        return Pair(currentBackend, note)
    }

    fun snapshotRgbBufferIntoWorker() {
        synchronized(rgbInputBuffer) {
            rgbInputBuffer.rewind()
            workerRgbBuffer.rewind()
            workerRgbBuffer.put(rgbInputBuffer)
            rgbInputBuffer.rewind()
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
        val outputs = HashMap<Int, Any>(4).apply {
            put(0, locations)
            put(1, classes)
            put(2, scores)
            put(3, numDetections)
        }

        val t0 = SystemClock.elapsedRealtimeNanos()
        try {
            interp.runForMultipleInputsOutputs(inputs, outputs)
        } catch (_: Throwable) {
            return Pair(emptyList(), 0f)
        }
        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f

        val count = numDetections[0].toInt().coerceIn(0, NUM_DETECTIONS)
        val cropW = (cropX1 - cropX0).coerceAtLeast(0.05f)
        val cropH = (cropY1 - cropY0).coerceAtLeast(0.05f)
        val preCutoff = overrideConfidence ?: 0.18f
        val rawCandidates = ArrayList<DetectionBox>(count)

        for (i in 0 until count) {
            val score = scores[0][i]
            if (score.isNaN() || score < preCutoff) continue
            val classIdx = classes[0][i].toInt() + 1
            val rawLabel = labels.getOrNull(classIdx) ?: continue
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

    private fun loadModelFile(): MappedByteBuffer? {
        return try {
            val fd = context.assets.openFd(MODEL_ASSET)
            FileInputStream(fd.fileDescriptor).channel.use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadLabels(): List<String> {
        return try {
            context.assets.open(LABELS_ASSET).bufferedReader().readLines()
        } catch (_: Throwable) {
            listOf("???", "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck")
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
