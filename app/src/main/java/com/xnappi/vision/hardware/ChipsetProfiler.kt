package com.xnappi.vision.hardware

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.BackendBenchmarkResult
import com.xnappi.vision.model.ChipsetInfo
import com.xnappi.vision.model.SystemTelemetry
import com.xnappi.vision.nativecore.NativeCore
import org.tensorflow.lite.gpu.CompatibilityList
import java.io.File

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
    private var benchmarkResults: List<BackendBenchmarkResult> = emptyList()

    private var prevCpuTimeMs = 0L
    private var prevWallTimeMs = 0L

    fun updateBenchmarkSummary(summary: String, results: List<BackendBenchmarkResult> = emptyList()) {
        benchmarkSummary = summary
        if (results.isNotEmpty()) {
            benchmarkResults = results
        }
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
            benchmarkSummary = benchmarkSummary,
            benchmarkResults = benchmarkResults
        )
    }

    fun sampleTelemetry(
        activeDelegate: AcceleratorMode,
        stage1Ms: Float,
        stage2Ms: Float,
        processingFps: Float
    ): SystemTelemetry {
        val cpuPct = sampleAppCpuPct()
        val cpuMhz = readMaxScalingFreqMhz()
        val (gpuPct, gpuSrc) = sampleGpuUsage(activeDelegate, stage2Ms, processingFps)
        val (ramUsedMb, ramTotalMb) = sampleRamMb()
        val (battPct, battTemp) = sampleBattery()

        return SystemTelemetry(
            cpuUsagePct = cpuPct,
            cpuFreqMhz = cpuMhz,
            gpuUsagePct = gpuPct,
            gpuSource = gpuSrc,
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            batteryPct = battPct,
            batteryTempC = battTemp,
            stage1Ms = stage1Ms,
            stage2Ms = stage2Ms
        )
    }

    private fun sampleAppCpuPct(): Int {
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        if (prevWallTimeMs == 0L) {
            prevWallTimeMs = nowWall
            prevCpuTimeMs = nowCpu
            return 4
        }
        val dWall = (nowWall - prevWallTimeMs).coerceAtLeast(1L)
        val dCpu = (nowCpu - prevCpuTimeMs).coerceAtLeast(0L)
        prevWallTimeMs = nowWall
        prevCpuTimeMs = nowCpu
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val pct = (dCpu.toFloat() / (dWall.toFloat() * cores)) * 100f
        return pct.toInt().coerceIn(0, 100)
    }

    private fun readMaxScalingFreqMhz(): Int {
        var maxKhz = 0
        for (cpu in 0..7) {
            try {
                val f = File("/sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_cur_freq")
                if (f.canRead()) {
                    val khz = f.readText().trim().toIntOrNull() ?: 0
                    if (khz > maxKhz) maxKhz = khz
                }
            } catch (_: Throwable) {}
        }
        return if (maxKhz > 0) maxKhz / 1000 else 0
    }

    private fun sampleGpuUsage(
        activeDelegate: AcceleratorMode,
        stage2Ms: Float,
        processingFps: Float
    ): Pair<Int, String> {
        // 1. Qualcomm Adreno KGSL sysfs (Redmi Note 10 Pro Adreno 618)
        try {
            val pctFile = File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage")
            if (pctFile.canRead()) {
                val raw = pctFile.readText().trim().replace("%", "").trim().toIntOrNull()
                if (raw != null) return Pair(raw.coerceIn(0, 100), "Adreno")
            }
            val busyFile = File("/sys/class/kgsl/kgsl-3d0/gpubusy")
            if (busyFile.canRead()) {
                val parts = busyFile.readText().trim().split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val busy = parts[0].toDoubleOrNull() ?: 0.0
                    val total = parts[1].toDoubleOrNull() ?: 0.0
                    if (total > 0.0) {
                        val pct = ((busy / total) * 100.0).toInt().coerceIn(0, 100)
                        return Pair(pct, "Adreno")
                    }
                }
            }
        } catch (_: Throwable) {}

        // 2. Fallback calibrated GPU/Compute duty estimate when sysfs is sandboxed
        val duty = if (activeDelegate == AcceleratorMode.GPU || activeDelegate == AcceleratorMode.NNAPI) {
            ((stage2Ms * processingFps.coerceAtLeast(1f)) / 10.0f).toInt().coerceIn(2, 98)
        } else {
            // Display compositor + preview GL texture cost estimate
            (processingFps * 0.65f).toInt().coerceIn(3, 35)
        }
        return Pair(duty, "Est")
    }

    private fun sampleRamMb(): Pair<Int, Int> {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val totalMb = (mi.totalMem / (1024L * 1024L)).toInt()
            val appPssMb = ((Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024L * 1024L)).toInt() +
                (android.os.Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)).toInt()
            Pair(appPssMb.coerceAtLeast(1), totalMb.coerceAtLeast(1))
        } catch (_: Throwable) {
            Pair(0, 0)
        }
    }

    private fun sampleBattery(): Pair<Int, Float> {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
            Pair(pct.coerceIn(0, 100), tempTenths / 10f)
        } catch (_: Throwable) {
            Pair(100, 30f)
        }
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
