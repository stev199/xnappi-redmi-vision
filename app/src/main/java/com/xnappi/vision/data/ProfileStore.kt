package com.xnappi.vision.data

import android.content.Context
import android.content.SharedPreferences
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.AiModelMode
import com.xnappi.vision.model.AnalysisResolution
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.FeedSource
import com.xnappi.vision.model.HeatmapPalette
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SaveLocationMode
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import com.xnappi.vision.model.TripwireDirection
import com.xnappi.vision.model.TripwireLine
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class ProfileStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("xnappi_prefs_v1", Context.MODE_PRIVATE)
    private val commitExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CamShieldPrefsCommit").apply { isDaemon = true }
    }

    companion object {
        private const val KEY_SCHEMA_VERSION = "prefs_schema_version"
        private const val CURRENT_SCHEMA_VERSION = 2
        private const val KEY_ROIS = "rois_json"
        private const val KEY_TRIPWIRE = "tripwire_json"
        private const val KEY_HEATMAP_ENABLED = "heatmap_enabled"
        private const val KEY_HEATMAP_PALETTE = "heatmap_palette"
        private const val KEY_HEATMAP_ALPHA = "heatmap_alpha"
        private const val KEY_CAMERA_PROFILE = "camera_profile_json"
        private const val KEY_VIDEO_PROFILE = "video_profile_json"
        private const val KEY_ACCEL_MODE = "accel_mode"
        private const val KEY_AI_MODEL_MODE = "ai_model_mode"
        private const val KEY_PUSH_SETTINGS = "push_settings_json"
        private const val KEY_EVENTS = "events_json"
        private const val KEY_ARMED = "ui_armed"
        private const val KEY_SHOW_TRAILS = "ui_show_trails"
        private const val KEY_DIGITAL_ZOOM = "ui_digital_zoom"
        private const val KEY_SELECTED_ROI_ID = "ui_selected_roi_id"
        private const val KEY_FEED_SOURCE = "ui_feed_source"
        private const val KEY_VIDEO_URI = "ui_video_uri"
    }

    init {
        migrateSchemaIfNeeded()
    }

    private fun writeEdit(block: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs.edit()
        editor.block()
        // Immediate background synchronous commit ensures MIUI/Android app-kill never drops edits
        commitExecutor.execute {
            try {
                editor.commit()
            } catch (_: Throwable) {}
        }
    }

    fun flushBlocking() {
        try {
            commitExecutor.submit {
                prefs.edit().commit()
            }.get()
        } catch (_: Throwable) {}
    }

    private fun migrateSchemaIfNeeded() {
        val ver = prefs.getInt(KEY_SCHEMA_VERSION, 1)
        if (ver >= CURRENT_SCHEMA_VERSION) return

        val rois = loadRoisInternal()
        if (rois.isNotEmpty()) {
            val migratedRois = rois.map { r ->
                if (!r.useGlobalConfig && r.confidenceThreshold < 0.42f &&
                    (r.name == "50m Entry Gate" || r.name == "Driveway 50m")
                ) {
                    r.copy(useGlobalConfig = true, confidenceThreshold = 0.54f)
                } else {
                    r
                }
            }
            saveRois(migratedRois)
        }
        listOf(KEY_CAMERA_PROFILE, KEY_VIDEO_PROFILE).forEach { key ->
            val p = loadProfile(key)
            if (p.confidenceThreshold < 0.42f || p.calibratedFrom == "Default") {
                saveProfile(
                    key,
                    p.copy(
                        confidenceThreshold = maxOf(p.confidenceThreshold, 0.54f),
                        motionGateEnabled = true,
                        autoNightBoost = false,
                        minBoxSizePct = maxOf(p.minBoxSizePct, 1.6f)
                    )
                )
            }
        }
        prefs.edit().putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION).commit()
    }

    fun loadRois(): List<RoiConfig> = loadRoisInternal()

    private fun loadRoisInternal(): List<RoiConfig> {
        val raw = prefs.getString(KEY_ROIS, null)
        if (raw.isNullOrBlank()) {
            return listOf(
                RoiConfig(
                    id = 1,
                    name = "50m Entry Gate",
                    x0 = 0.08f,
                    y0 = 0.34f,
                    x1 = 0.56f,
                    y1 = 0.78f,
                    enabled = true,
                    isMask = false,
                    colorHex = 0xFF38BDF8,
                    useGlobalConfig = true,
                    sensitivity = 74,
                    minAreaPct = 0.25f,
                    confidenceThreshold = 0.54f,
                    paceFps = 15
                ),
                RoiConfig(
                    id = 2,
                    name = "Driveway 50m",
                    x0 = 0.58f,
                    y0 = 0.38f,
                    x1 = 0.94f,
                    y1 = 0.80f,
                    enabled = true,
                    isMask = false,
                    colorHex = 0xFFF59E0B,
                    useGlobalConfig = true,
                    sensitivity = 72,
                    minAreaPct = 0.25f,
                    confidenceThreshold = 0.54f,
                    paceFps = 12
                )
            )
        }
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
                        colorHex = o.optLong("colorHex", 0xFF38BDF8),
                        useGlobalConfig = o.optBoolean("useGlobalConfig", true),
                        sensitivity = o.optInt("sensitivity", 74),
                        minAreaPct = o.optDouble("minAreaPct", 0.25).toFloat(),
                        confidenceThreshold = o.optDouble("confidenceThreshold", 0.54).toFloat(),
                        paceFps = o.optInt("paceFps", 15),
                        detectPerson = o.optBoolean("detectPerson", true),
                        detectCar = o.optBoolean("detectCar", true),
                        detectAnimal = o.optBoolean("detectAnimal", true),
                        dwellSeconds = o.optInt("dwellSeconds", 0),
                        cooldownSec = o.optInt("cooldownSec", 6)
                    ).normalized()
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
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
                put("useGlobalConfig", r.useGlobalConfig)
                put("sensitivity", r.sensitivity)
                put("minAreaPct", r.minAreaPct.toDouble())
                put("confidenceThreshold", r.confidenceThreshold.toDouble())
                put("paceFps", r.paceFps)
                put("detectPerson", r.detectPerson)
                put("detectCar", r.detectCar)
                put("detectAnimal", r.detectAnimal)
                put("dwellSeconds", r.dwellSeconds)
                put("cooldownSec", r.cooldownSec)
            })
        }
        writeEdit { putString(KEY_ROIS, arr.toString()) }
    }

    fun loadTripwire(): TripwireLine {
        val raw = prefs.getString(KEY_TRIPWIRE, null) ?: return TripwireLine()
        return try {
            val o = JSONObject(raw)
            val dirStr = o.optString("direction", TripwireDirection.ANY.name)
            val dir = try {
                TripwireDirection.valueOf(dirStr)
            } catch (_: Throwable) {
                TripwireDirection.ANY
            }
            TripwireLine(
                enabled = o.optBoolean("enabled", false),
                x0 = o.optDouble("x0", 0.18).toFloat(),
                y0 = o.optDouble("y0", 0.62).toFloat(),
                x1 = o.optDouble("x1", 0.82).toFloat(),
                y1 = o.optDouble("y1", 0.62).toFloat(),
                crossingCount = o.optInt("crossingCount", 0),
                direction = dir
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
            put("direction", t.direction.name)
        }
        writeEdit { putString(KEY_TRIPWIRE, o.toString()) }
    }

    fun loadArmed(): Boolean = prefs.getBoolean(KEY_ARMED, true)
    fun saveArmed(v: Boolean) = writeEdit { putBoolean(KEY_ARMED, v) }

    fun loadShowTrails(): Boolean = prefs.getBoolean(KEY_SHOW_TRAILS, true)
    fun saveShowTrails(v: Boolean) = writeEdit { putBoolean(KEY_SHOW_TRAILS, v) }

    fun loadDigitalZoom(): Float = prefs.getFloat(KEY_DIGITAL_ZOOM, 1.0f).coerceIn(1.0f, 4.0f)
    fun saveDigitalZoom(z: Float) = writeEdit { putFloat(KEY_DIGITAL_ZOOM, z.coerceIn(1.0f, 4.0f)) }

    fun loadSelectedRoiId(): Int? {
        val id = prefs.getInt(KEY_SELECTED_ROI_ID, -1)
        return if (id >= 0) id else null
    }

    fun saveSelectedRoiId(id: Int?) = writeEdit { putInt(KEY_SELECTED_ROI_ID, id ?: -1) }

    fun loadFeedSource(): FeedSource {
        val name = prefs.getString(KEY_FEED_SOURCE, FeedSource.CAMERA.name) ?: FeedSource.CAMERA.name
        return try {
            FeedSource.valueOf(name)
        } catch (_: Throwable) {
            FeedSource.CAMERA
        }
    }

    fun saveFeedSource(src: FeedSource) = writeEdit { putString(KEY_FEED_SOURCE, src.name) }

    fun loadSelectedVideoUri(): String? = prefs.getString(KEY_VIDEO_URI, null)?.ifBlank { null }
    fun saveSelectedVideoUri(uri: String?) = writeEdit { putString(KEY_VIDEO_URI, uri ?: "") }

    fun loadHeatmapEnabled(): Boolean = prefs.getBoolean(KEY_HEATMAP_ENABLED, true)
    fun saveHeatmapEnabled(v: Boolean) = writeEdit { putBoolean(KEY_HEATMAP_ENABLED, v) }

    fun loadHeatmapPalette(): HeatmapPalette {
        val name = prefs.getString(KEY_HEATMAP_PALETTE, HeatmapPalette.THERMAL.name) ?: HeatmapPalette.THERMAL.name
        return try {
            HeatmapPalette.valueOf(name)
        } catch (_: Throwable) {
            HeatmapPalette.THERMAL
        }
    }

    fun saveHeatmapPalette(p: HeatmapPalette) = writeEdit { putString(KEY_HEATMAP_PALETTE, p.name) }
    fun loadHeatmapAlpha(): Float = prefs.getFloat(KEY_HEATMAP_ALPHA, 0.72f).coerceIn(0.15f, 1.0f)
    fun saveHeatmapAlpha(a: Float) = writeEdit { putFloat(KEY_HEATMAP_ALPHA, a) }

    fun loadCameraProfile(): SensitivityProfile = loadProfile(KEY_CAMERA_PROFILE)
    fun saveCameraProfile(profile: SensitivityProfile) = saveProfile(KEY_CAMERA_PROFILE, profile)
    fun loadVideoProfile(): SensitivityProfile = loadProfile(KEY_VIDEO_PROFILE)
    fun saveVideoProfile(profile: SensitivityProfile) = saveProfile(KEY_VIDEO_PROFILE, profile)

    private fun loadProfile(key: String): SensitivityProfile {
        val raw = prefs.getString(key, null) ?: return SensitivityProfile()
        return try {
            val o = JSONObject(raw)
            val resName = o.optString("analysisResolution", AnalysisResolution.HD_720P.name)
            val res = try {
                AnalysisResolution.valueOf(resName)
            } catch (_: Throwable) {
                AnalysisResolution.HD_720P
            }
            SensitivityProfile(
                sensitivity = o.optInt("sensitivity", 74).coerceIn(1, 100),
                minAreaPct = o.optDouble("minAreaPct", 0.25).toFloat(),
                confidenceThreshold = o.optDouble("confidenceThreshold", 0.54).toFloat().coerceIn(0.20f, 0.95f),
                strideStep = o.optInt("strideStep", 2).coerceIn(1, 5),
                detectPerson = o.optBoolean("detectPerson", true),
                detectCar = o.optBoolean("detectCar", true),
                detectAnimal = o.optBoolean("detectAnimal", true),
                nightBoostGain = o.optDouble("nightBoostGain", 1.0).toFloat(),
                autoNightBoost = o.optBoolean("autoNightBoost", true),
                motionGateEnabled = o.optBoolean("motionGateEnabled", true),
                ignoreStationaryCars = o.optBoolean("ignoreStationaryCars", true),
                dwellSeconds = o.optInt("dwellSeconds", 0).coerceIn(0, 15),
                cameraTargetFps = o.optInt("cameraTargetFps", 30).coerceIn(15, 60),
                processingTargetFps = o.optInt("processingTargetFps", 15).coerceIn(1, 30),
                analysisResolution = res,
                useFrontCamera = o.optBoolean("useFrontCamera", false),
                exposureEv = o.optInt("exposureEv", 0).coerceIn(-4, 4),
                enableDualScaleScan = o.optBoolean("enableDualScaleScan", true),
                nmsIouThreshold = o.optDouble("nmsIouThreshold", 0.45).toFloat().coerceIn(0.20f, 0.80f),
                minBoxSizePct = o.optDouble("minBoxSizePct", 1.6).toFloat().coerceIn(0.5f, 15.0f),
                maxBoxSizePct = o.optDouble("maxBoxSizePct", 88.0).toFloat().coerceIn(30.0f, 100.0f),
                detectionHoldMs = o.optInt("detectionHoldMs", 1600).coerceIn(500, 5000),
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
            put("motionGateEnabled", p.motionGateEnabled)
            put("ignoreStationaryCars", p.ignoreStationaryCars)
            put("dwellSeconds", p.dwellSeconds)
            put("cameraTargetFps", p.cameraTargetFps)
            put("processingTargetFps", p.processingTargetFps)
            put("analysisResolution", p.analysisResolution.name)
            put("useFrontCamera", p.useFrontCamera)
            put("exposureEv", p.exposureEv)
            put("enableDualScaleScan", p.enableDualScaleScan)
            put("nmsIouThreshold", p.nmsIouThreshold.toDouble())
            put("minBoxSizePct", p.minBoxSizePct.toDouble())
            put("maxBoxSizePct", p.maxBoxSizePct.toDouble())
            put("detectionHoldMs", p.detectionHoldMs)
            put("calibratedFrom", p.calibratedFrom)
        }
        writeEdit { putString(key, o.toString()) }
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
        writeEdit { putString(KEY_ACCEL_MODE, mode.name) }
    }

    fun loadAiModelMode(): AiModelMode {
        val name = prefs.getString(KEY_AI_MODEL_MODE, AiModelMode.FAST_30MS.name) ?: AiModelMode.FAST_30MS.name
        return try {
            AiModelMode.valueOf(name)
        } catch (_: Throwable) {
            AiModelMode.FAST_30MS
        }
    }

    fun saveAiModelMode(mode: AiModelMode) {
        writeEdit { putString(KEY_AI_MODEL_MODE, mode.name) }
    }

    fun loadPushSettings(): PushSettings {
        val raw = prefs.getString(KEY_PUSH_SETTINGS, null) ?: return PushSettings()
        return try {
            val o = JSONObject(raw)
            val locName = o.optString("saveLocationMode", SaveLocationMode.PUBLIC_GALLERY.name)
            val locMode = try {
                SaveLocationMode.valueOf(locName)
            } catch (_: Throwable) {
                SaveLocationMode.PUBLIC_GALLERY
            }
            PushSettings(
                localNotificationsEnabled = o.optBoolean("localNotificationsEnabled", true),
                remoteNtfyTopic = o.optString("remoteNtfyTopic", ""),
                customWebhookUrl = o.optString("customWebhookUrl", ""),
                saveSnapshots = o.optBoolean("saveSnapshots", true),
                saveVideoClips = o.optBoolean("saveVideoClips", true),
                clipDurationSec = o.optInt("clipDurationSec", 10).coerceIn(4, 60),
                cooldownSec = o.optInt("cooldownSec", 6).coerceIn(2, 60),
                playSirenOnDetect = o.optBoolean("playSirenOnDetect", false),
                jpegQuality = o.optInt("jpegQuality", 85).coerceIn(55, 100),
                quietHoursEnabled = o.optBoolean("quietHoursEnabled", false),
                quietStartHour = o.optInt("quietStartHour", 23).coerceIn(0, 23),
                quietEndHour = o.optInt("quietEndHour", 7).coerceIn(0, 23),
                saveLocationMode = locMode,
                customFolderUri = o.optString("customFolderUri", ""),
                customFolderLabel = o.optString("customFolderLabel", "")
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
            put("jpegQuality", s.jpegQuality)
            put("quietHoursEnabled", s.quietHoursEnabled)
            put("quietStartHour", s.quietStartHour)
            put("quietEndHour", s.quietEndHour)
            put("saveLocationMode", s.saveLocationMode.name)
            put("customFolderUri", s.customFolderUri)
            put("customFolderLabel", s.customFolderLabel)
        }
        writeEdit { putString(KEY_PUSH_SETTINGS, o.toString()) }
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
        writeEdit { putString(KEY_EVENTS, arr.toString()) }
    }
}
