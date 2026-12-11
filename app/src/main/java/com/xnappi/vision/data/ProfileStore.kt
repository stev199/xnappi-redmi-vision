package com.xnappi.vision.data

import android.content.Context
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.HeatmapPalette
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import com.xnappi.vision.model.TripwireLine
import org.json.JSONArray
import org.json.JSONObject

class ProfileStore(context: Context) {

    private val prefs = context.getSharedPreferences("xnappi_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_ROIS = "rois_json_v2"
        private const val KEY_TRIPWIRE = "tripwire_json"
        private const val KEY_CAMERA_PROFILE = "camera_profile_json"
        private const val KEY_VIDEO_PROFILE = "video_profile_json"
        private const val KEY_ACCEL_MODE = "accel_mode"
        private const val KEY_PUSH_SETTINGS = "push_settings_json"
        private const val KEY_EVENTS = "events_json"
        private const val KEY_HEATMAP_ENABLED = "heatmap_enabled"
        private const val KEY_HEATMAP_PALETTE = "heatmap_palette"
        private const val KEY_HEATMAP_ALPHA = "heatmap_alpha"

        fun defaultRois(): List<RoiConfig> = listOf(
            RoiConfig(
                id = 1,
                name = "Zone A · Full 50m",
                x0 = 0.06f,
                y0 = 0.16f,
                x1 = 0.94f,
                y1 = 0.84f,
                enabled = true,
                isMask = false,
                colorHex = 0xFF38BDF8
            )
        )
    }

    fun loadRois(): List<RoiConfig> {
        val raw = prefs.getString(KEY_ROIS, null) ?: return defaultRois()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<RoiConfig>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    RoiConfig(
                        id = o.getInt("id"),
                        name = o.getString("name"),
                        x0 = o.getDouble("x0").toFloat(),
                        y0 = o.getDouble("y0").toFloat(),
                        x1 = o.getDouble("x1").toFloat(),
                        y1 = o.getDouble("y1").toFloat(),
                        enabled = o.optBoolean("enabled", true),
                        isMask = o.optBoolean("isMask", false),
                        colorHex = o.optLong("colorHex", 0xFF38BDF8)
                    )
                )
            }
            list.ifEmpty { defaultRois() }
        } catch (_: Throwable) {
            defaultRois()
        }
    }

    fun saveRois(rois: List<RoiConfig>) {
        val arr = JSONArray()
        rois.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("name", r.name)
                put("x0", r.x0.toDouble())
                put("y0", r.y0.toDouble())
                put("x1", r.x1.toDouble())
                put("y1", r.y1.toDouble())
                put("enabled", r.enabled)
                put("isMask", r.isMask)
                put("colorHex", r.colorHex)
            })
        }
        prefs.edit().putString(KEY_ROIS, arr.toString()).apply()
    }

    fun loadTripwire(): TripwireLine {
        val raw = prefs.getString(KEY_TRIPWIRE, null) ?: return TripwireLine()
        return try {
            val o = JSONObject(raw)
            TripwireLine(
                enabled = o.optBoolean("enabled", false),
                x0 = o.optDouble("x0", 0.18).toFloat(),
                y0 = o.optDouble("y0", 0.62).toFloat(),
                x1 = o.optDouble("x1", 0.82).toFloat(),
                y1 = o.optDouble("y1", 0.62).toFloat(),
                crossingCount = o.optInt("crossingCount", 0)
            )
        } catch (_: Throwable) {
            TripwireLine()
        }
    }

    fun saveTripwire(t: TripwireLine) {
        val o = JSONObject().apply {
            put("enabled", t.enabled)
            put("x0", t.x0.toDouble())
            put("y0", t.y0.toDouble())
            put("x1", t.x1.toDouble())
            put("y1", t.y1.toDouble())
            put("crossingCount", t.crossingCount)
        }
        prefs.edit().putString(KEY_TRIPWIRE, o.toString()).apply()
    }

    fun loadHeatmapEnabled(): Boolean = prefs.getBoolean(KEY_HEATMAP_ENABLED, true)
    fun saveHeatmapEnabled(v: Boolean) = prefs.edit().putBoolean(KEY_HEATMAP_ENABLED, v).apply()

    fun loadHeatmapPalette(): HeatmapPalette {
        val name = prefs.getString(KEY_HEATMAP_PALETTE, HeatmapPalette.THERMAL.name) ?: HeatmapPalette.THERMAL.name
        return try {
            HeatmapPalette.valueOf(name)
        } catch (_: Throwable) {
            HeatmapPalette.THERMAL
        }
    }

    fun saveHeatmapPalette(p: HeatmapPalette) = prefs.edit().putString(KEY_HEATMAP_PALETTE, p.name).apply()

    fun loadHeatmapAlpha(): Float = prefs.getFloat(KEY_HEATMAP_ALPHA, 0.72f).coerceIn(0.15f, 1.0f)
    fun saveHeatmapAlpha(a: Float) = prefs.edit().putFloat(KEY_HEATMAP_ALPHA, a).apply()

    fun loadCameraProfile(): SensitivityProfile = loadProfile(KEY_CAMERA_PROFILE)
    fun saveCameraProfile(profile: SensitivityProfile) = saveProfile(KEY_CAMERA_PROFILE, profile)

    fun loadVideoProfile(): SensitivityProfile = loadProfile(KEY_VIDEO_PROFILE)
    fun saveVideoProfile(profile: SensitivityProfile) = saveProfile(KEY_VIDEO_PROFILE, profile)

    private fun loadProfile(key: String): SensitivityProfile {
        val raw = prefs.getString(key, null) ?: return SensitivityProfile()
        return try {
            val o = JSONObject(raw)
            SensitivityProfile(
                sensitivity = o.optInt("sensitivity", 76).coerceIn(1, 100),
                minAreaPct = o.optDouble("minAreaPct", 0.22).toFloat(),
                confidenceThreshold = o.optDouble("confidenceThreshold", 0.32).toFloat(),
                strideStep = o.optInt("strideStep", 2).coerceIn(1, 5),
                detectPerson = o.optBoolean("detectPerson", true),
                detectCar = o.optBoolean("detectCar", true),
                detectAnimal = o.optBoolean("detectAnimal", true),
                nightBoostGain = o.optDouble("nightBoostGain", 1.0).toFloat(),
                autoNightBoost = o.optBoolean("autoNightBoost", true),
                dwellSeconds = o.optInt("dwellSeconds", 0).coerceIn(0, 15),
                calibratedFrom = o.optString("calibratedFrom", "Default")
            )
        } catch (_: Throwable) {
            SensitivityProfile()
        }
    }

    private fun saveProfile(key: String, p: SensitivityProfile) {
        val o = JSONObject().apply {
            put("sensitivity", p.sensitivity)
            put("minAreaPct", p.minAreaPct.toDouble())
            put("confidenceThreshold", p.confidenceThreshold.toDouble())
            put("strideStep", p.strideStep)
            put("detectPerson", p.detectPerson)
            put("detectCar", p.detectCar)
            put("detectAnimal", p.detectAnimal)
            put("nightBoostGain", p.nightBoostGain.toDouble())
            put("autoNightBoost", p.autoNightBoost)
            put("dwellSeconds", p.dwellSeconds)
            put("calibratedFrom", p.calibratedFrom)
        }
        prefs.edit().putString(key, o.toString()).apply()
    }

    fun loadAcceleratorMode(): AcceleratorMode {
        val name = prefs.getString(KEY_ACCEL_MODE, AcceleratorMode.AUTO.name) ?: AcceleratorMode.AUTO.name
        return try {
            AcceleratorMode.valueOf(name)
        } catch (_: Throwable) {
            AcceleratorMode.AUTO
        }
    }

    fun saveAcceleratorMode(mode: AcceleratorMode) {
        prefs.edit().putString(KEY_ACCEL_MODE, mode.name).apply()
    }

    fun loadPushSettings(): PushSettings {
        val raw = prefs.getString(KEY_PUSH_SETTINGS, null) ?: return PushSettings()
        return try {
            val o = JSONObject(raw)
            PushSettings(
                localNotificationsEnabled = o.optBoolean("localNotificationsEnabled", true),
                remoteNtfyTopic = o.optString("remoteNtfyTopic", ""),
                customWebhookUrl = o.optString("customWebhookUrl", ""),
                saveSnapshots = o.optBoolean("saveSnapshots", true),
                saveVideoClips = o.optBoolean("saveVideoClips", true),
                clipDurationSec = o.optInt("clipDurationSec", 10).coerceIn(4, 60),
                cooldownSec = o.optInt("cooldownSec", 6).coerceIn(2, 60),
                playSirenOnDetect = o.optBoolean("playSirenOnDetect", false)
            )
        } catch (_: Throwable) {
            PushSettings()
        }
    }

    fun savePushSettings(s: PushSettings) {
        val o = JSONObject().apply {
            put("localNotificationsEnabled", s.localNotificationsEnabled)
            put("remoteNtfyTopic", s.remoteNtfyTopic)
            put("customWebhookUrl", s.customWebhookUrl)
            put("saveSnapshots", s.saveSnapshots)
            put("saveVideoClips", s.saveVideoClips)
            put("clipDurationSec", s.clipDurationSec)
            put("cooldownSec", s.cooldownSec)
            put("playSirenOnDetect", s.playSirenOnDetect)
        }
        prefs.edit().putString(KEY_PUSH_SETTINGS, o.toString()).apply()
    }

    fun loadEvents(): List<DetectionEvent> {
        val raw = prefs.getString(KEY_EVENTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<DetectionEvent>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    DetectionEvent(
                        id = o.getLong("id"),
                        timestampMs = o.getLong("timestampMs"),
                        category = TargetCategory.valueOf(o.getString("category")),
                        rawLabel = o.getString("rawLabel"),
                        confidence = o.getDouble("confidence").toFloat(),
                        roiName = o.getString("roiName"),
                        estimatedMeters = o.getInt("estimatedMeters"),
                        source = o.optString("source", "Camera"),
                        imageUri = o.optString("imageUri", "").ifBlank { null },
                        videoUri = o.optString("videoUri", "").ifBlank { null }
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveEvents(events: List<DetectionEvent>) {
        val arr = JSONArray()
        events.take(80).forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("timestampMs", e.timestampMs)
                put("category", e.category.name)
                put("rawLabel", e.rawLabel)
                put("confidence", e.confidence.toDouble())
                put("roiName", e.roiName)
                put("estimatedMeters", e.estimatedMeters)
                put("source", e.source)
                put("imageUri", e.imageUri ?: "")
                put("videoUri", e.videoUri ?: "")
            })
        }
        prefs.edit().putString(KEY_EVENTS, arr.toString()).apply()
    }
}
