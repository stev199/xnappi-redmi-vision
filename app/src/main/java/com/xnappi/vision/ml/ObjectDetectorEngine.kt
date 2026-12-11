package com.xnappi.vision.ml

import android.content.Context
import android.os.SystemClock
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import org.tensorflow.lite.Delegate
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.nnapi.NnApiDelegate
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

class ObjectDetectorEngine(private val context: Context) {

    companion object {
        const val INPUT_SIZE = 300
        private const val NUM_DETECTIONS = 10
        private const val MODEL_ASSET = "detect.tflite"
        private const val LABELS_ASSET = "labelmap.txt"

        fun mapLabelToCategory(rawLabel: String): TargetCategory? {
            return when (rawLabel.trim().lowercase()) {
                "person" -> TargetCategory.PERSON
                "car", "truck", "bus", "motorcycle", "bicycle", "train" -> TargetCategory.CAR
                "bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe" ->
                    TargetCategory.ANIMAL
                else -> null
            }
        }

        fun estimateDistanceMeters(boxHeightNorm: Float, category: TargetCategory): Int {
            val realHeightM = when (category) {
                TargetCategory.PERSON -> 1.70f
                TargetCategory.CAR -> 1.55f
                TargetCategory.ANIMAL -> 0.70f
            }
            val safeNorm = boxHeightNorm.coerceIn(0.015f, 0.95f)
            val dist = (realHeightM * 1.05f) / safeNorm
            return dist.toInt().coerceIn(2, 120)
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
        if (labels.isEmpty()) {
            labels = loadLabels()
        }
        if (requested != AcceleratorMode.AUTO) {
            val chosen = init(requested)
            return Pair(chosen, "Manual: ${chosen.label}")
        }

        val candidates = listOf(AcceleratorMode.CPU, AcceleratorMode.NNAPI, AcceleratorMode.GPU)
        val timings = LinkedHashMap<AcceleratorMode, Float>()

        for (cand in candidates) {
            val actual = init(cand)
            if (actual != cand && timings.containsKey(actual)) continue
            val ms = runWarmupBenchmark()
            if (ms > 0f) {
                val existing = timings[actual]
                if (existing == null || ms < existing) {
                    timings[actual] = ms
                }
            }
        }

        val winner = timings.minByOrNull { it.value }?.key ?: AcceleratorMode.CPU
        val chosen = init(winner)
        val summary = timings.entries.joinToString(" · ") { "${it.key.label}: ${it.value.toInt()}ms" }
        return Pair(chosen, summary)
    }

    private fun runWarmupBenchmark(): Float {
        val interp = interpreter ?: return -1f
        return try {
            workerRgbBuffer.rewind()
            val inputs = arrayOf<Any>(workerRgbBuffer)
            val outputs = HashMap<Int, Any>(4).apply {
                put(0, locations)
                put(1, classes)
                put(2, scores)
                put(3, numDetections)
            }
            // Warmup pass
            interp.runForMultipleInputsOutputs(inputs, outputs)
            workerRgbBuffer.rewind()
            val t0 = SystemClock.elapsedRealtimeNanos()
            interp.runForMultipleInputsOutputs(inputs, outputs)
            (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f
        } catch (_: Throwable) {
            -1f
        }
    }

    @Synchronized
    fun init(requestedBackend: AcceleratorMode): AcceleratorMode {
        if (labels.isEmpty()) {
            labels = loadLabels()
        }
        if (interpreter != null && currentBackend == requestedBackend) {
            return currentBackend
        }
        closeInterpreter()

        val modelBuffer = loadModelFile() ?: return AcceleratorMode.CPU
        val options = Interpreter.Options().apply {
            setNumThreads(4)
            setUseXNNPACK(true)
        }

        var chosen = AcceleratorMode.CPU
        try {
            when (requestedBackend) {
                AcceleratorMode.GPU -> {
                    val gpu = GpuDelegate()
                    options.addDelegate(gpu)
                    activeDelegate = gpu
                    chosen = AcceleratorMode.GPU
                }
                AcceleratorMode.NNAPI -> {
                    val nnapi = NnApiDelegate()
                    options.addDelegate(nnapi)
                    activeDelegate = nnapi
                    chosen = AcceleratorMode.NNAPI
                }
                AcceleratorMode.CPU, AcceleratorMode.AUTO -> {
                    chosen = AcceleratorMode.CPU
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
        }
        return currentBackend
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
        profile: SensitivityProfile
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
        val results = ArrayList<DetectionBox>(count)

        for (i in 0 until count) {
            val score = scores[0][i]
            if (score < profile.confidenceThreshold) continue

            val classIdx = classes[0][i].toInt() + 1
            val rawLabel = labels.getOrNull(classIdx) ?: continue
            val category = mapLabelToCategory(rawLabel) ?: continue

            val allowed = when (category) {
                TargetCategory.PERSON -> profile.detectPerson
                TargetCategory.CAR -> profile.detectCar
                TargetCategory.ANIMAL -> profile.detectAnimal
            }
            if (!allowed) continue

            val loc = locations[0][i]
            val ly0 = loc[0].coerceIn(0f, 1f)
            val lx0 = loc[1].coerceIn(0f, 1f)
            val ly1 = loc[2].coerceIn(0f, 1f)
            val lx1 = loc[3].coerceIn(0f, 1f)

            val fx0 = (cropX0 + lx0 * cropW).coerceIn(0f, 1f)
            val fy0 = (cropY0 + ly0 * cropH).coerceIn(0f, 1f)
            val fx1 = (cropX0 + lx1 * cropW).coerceIn(0f, 1f)
            val fy1 = (cropY0 + ly1 * cropH).coerceIn(0f, 1f)
            if (fx1 <= fx0 || fy1 <= fy0) continue

            val estMeters = estimateDistanceMeters(fy1 - fy0, category)
            results.add(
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
        return Pair(results, elapsedMs)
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
