package com.xnappi.vision.data

import android.content.Context
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import org.json.JSONArray
import org.json.JSONObject

class ProfileStore(context: Context) {

    private val prefs = context.getSharedPreferences("xnappi_prefs", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_ROIS = "rois_json"
        private const val KEY_CAMERA_PROFILE = "camera_profile_json"
        private const val KEY_VIDEO_PROFILE = "video_profile_json"
        private const val KEY_ACCEL_MODE = "accel_mode"
        private const val KEY_PUSH_SETTINGS = "push_settings_json"
        private const val KEY_EVENTS = "events_json"

        fun defaultRois(): List<RoiConfig> = listOf(
            RoiConfig(
                id = 1,
                name = "Zone A · Gate 50m",
                x0 = 0.08f,
                y0 = 0.22f,
                x1 = 0.48f,
                y1 = 0.68f,
                enabled = true,
                colorHex = 0xFF38BDF8
            ),
            RoiConfig(
                id = 2,
                name = "Zone B · Driveway",
                x0 = 0.54f,
                y0 = 0.28f,
                x1 = 0.92f,
                y1 = 0.76f,
                enabled = true,
                colorHex = 0xFFF59E0B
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
                put("colorHex", r.colorHex)
            })
        }
        prefs.edit().putString(KEY_ROIS, arr.toString()).apply()
    }

    fun loadCameraProfile(): SensitivityProfile = loadProfile(KEY_CAMERA_PROFILE)
    fun saveCameraProfile(profile: SensitivityProfile) = saveProfile(KEY_CAMERA_PROFILE, profile)

    fun loadVideoProfile(): SensitivityProfile = loadProfile(KEY_VIDEO_PROFILE)
    fun saveVideoProfile(profile: SensitivityProfile) = saveProfile(KEY_VIDEO_PROFILE, profile)

    private fun loadProfile(key: String): SensitivityProfile {
        val raw = prefs.getString(key, null) ?: return SensitivityProfile()
        return try {
            val o = JSONObject(raw)
            SensitivityProfile(
                sensitivity = o.optInt("sensitivity", 74).coerceIn(1, 100),
                minAreaPct = o.optDouble("minAreaPct", 0.28).toFloat(),
                confidenceThreshold = o.optDouble("confidenceThreshold", 0.44).toFloat(),
                strideStep = o.optInt("strideStep", 2).coerceIn(1, 6),
                detectPerson = o.optBoolean("detectPerson", true),
                detectCar = o.optBoolean("detectCar", true),
                detectAnimal = o.optBoolean("detectAnimal", true),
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
                cooldownSec = o.optInt("cooldownSec", 6).coerceIn(2, 60)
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
