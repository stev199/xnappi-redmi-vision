package com.xnappi.vision.hardware

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.ChipsetInfo
import com.xnappi.vision.nativecore.NativeCore
import org.tensorflow.lite.gpu.CompatibilityList

class ChipsetProfiler(private val context: Context) {

    private val gpuSupported: Boolean by lazy {
        try {
            CompatibilityList().isDelegateSupportedOnThisDevice
        } catch (_: Throwable) {
            false
        }
    }

    private var avgInferenceMs = 0f
    private var sampleCount = 0
    private var benchmarkSummary = ""

    fun updateBenchmarkSummary(summary: String) {
        benchmarkSummary = summary
    }

    fun detectChipset(activeDelegate: AcceleratorMode): ChipsetInfo {
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val board = Build.BOARD
        val device = Build.DEVICE.lowercase()
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }

        val isRedmiNote10Pro = device == "sweet" ||
            device == "sweetin" ||
            model.contains("M2101K6", ignoreCase = true) ||
            model.contains("Redmi Note 10 Pro", ignoreCase = true) ||
            soc.contains("SM7150", ignoreCase = true)

        val socLabel = if (isRedmiNote10Pro) {
            "Snapdragon 732G · Adreno 618 · Hexagon 688"
        } else {
            "$soc (${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"})"
        }

        val abiInfo = try {
            NativeCore.nativeGetAbiInfo()
        } catch (_: Throwable) {
            "rust-unloaded"
        }

        return ChipsetInfo(
            deviceModel = model,
            hardwareBoard = board,
            socName = socLabel,
            isRedmiNote10Pro = isRedmiNote10Pro,
            gpuSupported = gpuSupported,
            thermalStatusLabel = readThermalLabel(),
            activeDelegate = activeDelegate,
            rustAbi = abiInfo,
            benchmarkSummary = benchmarkSummary
        )
    }

    fun chooseOptimalAccelerator(
        requested: AcceleratorMode,
        lastLatencyMs: Float,
        fastestBenchmarked: AcceleratorMode
    ): AcceleratorMode {
        if (requested != AcceleratorMode.AUTO) {
            return requested
        }

        if (lastLatencyMs > 0f) {
            sampleCount++
            avgInferenceMs = if (sampleCount == 1) lastLatencyMs else avgInferenceMs * 0.8f + lastLatencyMs * 0.2f
        }

        val thermalStatus = readThermalCode()
        if (thermalStatus >= 3) {
            return AcceleratorMode.CPU
        }

        if (sampleCount >= 4 && avgInferenceMs > 120f && fastestBenchmarked != AcceleratorMode.CPU) {
            return AcceleratorMode.CPU
        }
        return fastestBenchmarked
    }

    private fun readThermalCode(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return 0
        return try {
            pm.currentThermalStatus
        } catch (_: Throwable) {
            0
        }
    }

    fun readThermalLabel(): String {
        return when (readThermalCode()) {
            0 -> "Nominal"
            1 -> "Light"
            2 -> "Moderate"
            3 -> "Severe"
            4, 5, 6 -> "Critical"
            else -> "Nominal"
        }
    }
}
