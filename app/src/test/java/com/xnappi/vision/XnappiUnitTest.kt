package com.xnappi.vision

import com.xnappi.vision.ml.ObjectDetectorEngine
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.AutoCalibResult
import com.xnappi.vision.model.BackendBenchmarkResult
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.SaveLocationMode
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import com.xnappi.vision.ui.CalibTargetObs
import com.xnappi.vision.ui.StationaryVehicleFilter
import com.xnappi.vision.ui.XnappiViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XnappiUnitTest {
    @Test
    fun labelMappingCategorizesPersonCarAnimalAccurately() {
        assertEquals(TargetCategory.PERSON, ObjectDetectorEngine.mapLabelToCategory("person"))
        assertEquals(TargetCategory.CAR, ObjectDetectorEngine.mapLabelToCategory("car"))
        assertEquals(TargetCategory.CAR, ObjectDetectorEngine.mapLabelToCategory("truck"))
        assertEquals(TargetCategory.CAR, ObjectDetectorEngine.mapLabelToCategory("motorcycle"))
        assertEquals(TargetCategory.ANIMAL, ObjectDetectorEngine.mapLabelToCategory("dog"))
        assertEquals(TargetCategory.ANIMAL, ObjectDetectorEngine.mapLabelToCategory("cat"))
        assertEquals(TargetCategory.ANIMAL, ObjectDetectorEngine.mapLabelToCategory("bird"))
        assertNull(ObjectDetectorEngine.mapLabelToCategory("chair"))
    }

    @Test
    fun distanceEstimatorScales50mPerson() {
        val est50m = ObjectDetectorEngine.estimateDistanceMeters(0.035f, TargetCategory.PERSON)
        assertTrue("Expected ~50m estimate, got $est50m", est50m in 40..65)
    }

    @Test
    fun roiNormalizationClampsAndRespectsPerRoiConfig() {
        val raw = RoiConfig(
            id = 1,
            name = "Gate",
            x0 = 0.8f,
            y0 = 0.7f,
            x1 = 0.2f,
            y1 = 0.3f,
            useGlobalConfig = false,
            sensitivity = 150,
            paceFps = 99
        )
        val norm = raw.normalized()
        assertTrue(norm.x0 < norm.x1)
        assertTrue(norm.y0 < norm.y1)
        assertEquals(100, norm.sensitivity)
        assertEquals(30, norm.paceFps)

        val global = SensitivityProfile(sensitivity = 45, confidenceThreshold = 0.65f)
        assertEquals(100, norm.effectiveSensitivity(global))
        assertEquals(0.54f, norm.effectiveConfidence(global), 0.001f)
        val synced = norm.copy(useGlobalConfig = true)
        assertEquals(45, synced.effectiveSensitivity(global))
        assertEquals(0.65f, synced.effectiveConfidence(global), 0.001f)
    }

    @Test
    fun strictFilterDropsSubThresholdOutsideRoiAndMaskedBoxes() {
        val profile = SensitivityProfile(
            confidenceThreshold = 0.60f,
            minBoxSizePct = 1.5f,
            maxBoxSizePct = 88f
        )
        val rois = listOf(
            RoiConfig(
                id = 1,
                name = "Entry",
                x0 = 0.10f,
                y0 = 0.20f,
                x1 = 0.50f,
                y1 = 0.80f,
                enabled = true,
                isMask = false,
                useGlobalConfig = true
            ),
            RoiConfig(
                id = 2,
                name = "TreeMask",
                x0 = 0.12f,
                y0 = 0.22f,
                x1 = 0.24f,
                y1 = 0.42f,
                enabled = true,
                isMask = true
            )
        )
        val candidates = listOf(
            // 1. Sub-threshold (0.55 < 0.60) inside Entry -> MUST BE DROPPED
            DetectionBox(TargetCategory.PERSON, "person", 0.55f, 0.30f, 0.30f, 0.42f, 0.70f, 10, 1),
            // 2. High score (0.92) outside all Watch ROIs -> MUST BE DROPPED
            DetectionBox(TargetCategory.PERSON, "person", 0.92f, 0.70f, 0.30f, 0.85f, 0.75f, 10, 1),
            // 3. High score (0.90) centered inside TreeMask -> MUST BE DROPPED
            DetectionBox(TargetCategory.PERSON, "person", 0.90f, 0.14f, 0.25f, 0.22f, 0.40f, 12, 1),
            // 4. Valid high score (0.72 >= 0.60) inside Entry and unmasked -> MUST PASS
            DetectionBox(TargetCategory.CAR, "car", 0.72f, 0.32f, 0.45f, 0.48f, 0.75f, 18, 1)
        )

        val kept = ObjectDetectorEngine.filterDetectionsByRoiAndThreshold(
            candidates = candidates,
            rois = rois,
            profile = profile,
            preferredRoiId = 1
        )
        assertEquals("Only 1 valid box should survive strict filter", 1, kept.size)
        assertEquals(TargetCategory.CAR, kept[0].category)
        assertEquals(0.72f, kept[0].confidence, 0.001f)
    }

    @Test
    fun fullConfigAutoCalibrationTunesAllParamsAndLearnsTargetPlaces() {
        val rustBase = AutoCalibResult(
            recommendedSensitivity = 70,
            recommendedMinAreaPct = 0.22f,
            ambientNoiseRms = 1.9f,
            peakNoiseDelta = 5.4f
        )
        val initialProfile = SensitivityProfile(confidenceThreshold = 0.54f, autoNightBoost = true)
        val initialRois = listOf(
            RoiConfig(1, "DefaultZone", 0.05f, 0.05f, 0.95f, 0.95f, enabled = true, isMask = false),
            RoiConfig(2, "StaticSignMask", 0.80f, 0.05f, 0.95f, 0.25f, enabled = true, isMask = true)
        )
        val observations = listOf(
            CalibTargetObs(TargetCategory.PERSON, 0.62f, 0.14f, 0.32f, 0.24f, 0.64f, 0.30f, 118f, 32f),
            CalibTargetObs(TargetCategory.PERSON, 0.66f, 0.15f, 0.33f, 0.25f, 0.65f, 0.28f, 120f, 34f),
            CalibTargetObs(TargetCategory.CAR, 0.71f, 0.62f, 0.44f, 0.86f, 0.68f, 0.42f, 119f, 30f)
        )
        val plan = XnappiViewModel.buildFullCalibPlan(
            rustBase = rustBase,
            currentProfile = initialProfile,
            currentRois = initialRois,
            observations = observations,
            lumaSamples = listOf(118f, 120f, 119f),
            inferMsSamples = listOf(32f, 34f, 30f),
            sourceTag = "Video Full-Config Calib"
        )

        assertTrue(plan.profile.motionGateEnabled)
        assertFalse("Daylight scene luma 119 must disable autoNightBoost", plan.profile.autoNightBoost)
        assertTrue("Recommended conf should sit safely below 0.62f target", plan.result.recommendedConfidence in 0.48f..0.58f)
        assertEquals(2, plan.result.learnedZonesCount)
        assertTrue("Ignore mask must be preserved", plan.updatedRois.any { it.isMask && it.name == "StaticSignMask" })
        val learnedWatch = plan.updatedRois.filter { !it.isMask }
        assertEquals(2, learnedWatch.size)
        // Person zone placed around x=0.14..0.25, Car zone around x=0.62..0.86
        assertTrue(learnedWatch.any { it.detectPerson && !it.detectCar && it.x0 < 0.16f && it.x1 > 0.24f })
        assertTrue(learnedWatch.any { it.detectCar && !it.detectPerson && it.x0 < 0.63f && it.x1 > 0.85f })
    }

    @Test
    fun nmsSuppressesOverlappingDuplicateBoxes() {
        val boxes = listOf(
            DetectionBox(TargetCategory.PERSON, "person", 0.90f, 0.2f, 0.2f, 0.4f, 0.6f, 12, 1),
            DetectionBox(TargetCategory.PERSON, "person", 0.60f, 0.21f, 0.21f, 0.39f, 0.59f, 12, 1),
            DetectionBox(TargetCategory.CAR, "car", 0.80f, 0.6f, 0.5f, 0.85f, 0.75f, 20, 2)
        )
        val filtered = ObjectDetectorEngine.applyNms(boxes, 0.45f)
        assertEquals(2, filtered.size)
        assertEquals(0.90f, filtered[0].confidence, 0.001f)
        assertEquals(TargetCategory.CAR, filtered[1].category)
    }

    @Test
    fun saveLocationModesAndBenchmarkResultDefaultsAreValid() {
        val settings = PushSettings()
        assertEquals(SaveLocationMode.PUBLIC_GALLERY, settings.saveLocationMode)
        assertEquals("", settings.customFolderUri)
        assertEquals(4, SaveLocationMode.values().size)
        val bench = BackendBenchmarkResult(
            mode = AcceleratorMode.CPU,
            avgMs = 28.4f,
            maxFps = 35,
            supported = true,
            note = "4-thread XNNPACK INT8",
            isSelected = true
        )
        assertTrue(bench.supported)
        assertEquals(35, bench.maxFps)
    }

    @Test
    fun stationaryVehicleFilterSuppressesParkedCarsEvenWithNearbyMotionAndUnlocksOnDriveOff() {
        val filter = StationaryVehicleFilter()
        val parked = DetectionBox(TargetCategory.CAR, "car", 0.88f, 0.20f, 0.40f, 0.44f, 0.68f, 18, 1)

        // Frame 1..4: parked car sits in exact spot with low/no motion -> must NOT trigger
        assertFalse(filter.evaluateCar(parked, 0.02f, 1000L, ignoreStationaryCars = true))
        assertFalse(filter.evaluateCar(parked, 0.04f, 1400L, ignoreStationaryCars = true))
        assertFalse(filter.evaluateCar(parked, 0.03f, 2200L, ignoreStationaryCars = true))

        // Pedestrian walks past bumper spiking energy temporarily to 0.28 while car box stays at anchor -> STILL suppressed!
        assertFalse(filter.evaluateCar(parked, 0.28f, 3000L, ignoreStationaryCars = true))

        // Parked car turns on and drives forward (center shifts +5% and energy is high) -> UNLOCKS immediately!
        val driving = DetectionBox(TargetCategory.CAR, "car", 0.89f, 0.27f, 0.40f, 0.51f, 0.68f, 18, 1)
        assertTrue(filter.evaluateCar(driving, 0.36f, 3400L, ignoreStationaryCars = true))
    }

    @Test
    fun stationaryVehicleFilterTracksMovingCarThenSuppressesOnceParked() {
        val filter = StationaryVehicleFilter()
        // Moving car entering scene with strong core pixel motion
        val c1 = DetectionBox(TargetCategory.CAR, "car", 0.84f, 0.10f, 0.45f, 0.26f, 0.65f, 25, 1)
        val c2 = DetectionBox(TargetCategory.CAR, "car", 0.85f, 0.18f, 0.45f, 0.34f, 0.65f, 24, 1)
        assertTrue(filter.evaluateCar(c1, 0.35f, 1000L, ignoreStationaryCars = true))
        assertTrue(filter.evaluateCar(c2, 0.38f, 1300L, ignoreStationaryCars = true))

        // Car stops at (0.18..0.34) and sits still for > 1.2s -> must lock as parked & disappear
        assertFalse(filter.evaluateCar(c2, 0.02f, 2600L, ignoreStationaryCars = true))
    }

    @Test
    fun nightAdaptationLiftsGainAndRelaxesThresholdInDarknessOnly() {
        val profile = SensitivityProfile(autoNightBoost = true, confidenceThreshold = 0.54f)
        val (dayGain, dayRelax) = XnappiViewModel.computeNightAdaptation(profile, avgLuma = 120f)
        assertEquals(1.0f, dayGain, 0.001f)
        assertEquals(0f, dayRelax, 0.001f)

        val (nightGain, nightRelax) = XnappiViewModel.computeNightAdaptation(profile, avgLuma = 18f)
        assertTrue("Expected >= 2.0x night gain at luma 18, got $nightGain", nightGain >= 2.0f)
        assertTrue("Expected night confidence relax > 0.12, got $nightRelax", nightRelax > 0.12f)

        // Low-confidence silhouette (0.40) at night passes with nightRelax, while noise (0.25) is dropped
        val roi = RoiConfig(1, "Yard", 0.1f, 0.1f, 0.9f, 0.9f, enabled = true)
        val candidates = listOf(
            DetectionBox(TargetCategory.PERSON, "person", 0.40f, 0.30f, 0.30f, 0.45f, 0.75f, 15, 1),
            DetectionBox(TargetCategory.PERSON, "person", 0.25f, 0.60f, 0.30f, 0.75f, 0.75f, 15, 1)
        )
        val kept = ObjectDetectorEngine.filterDetectionsByRoiAndThreshold(
            candidates = candidates,
            rois = listOf(roi),
            profile = profile,
            preferredRoiId = 1,
            confidenceRelaxOffset = nightRelax
        )
        assertEquals(1, kept.size)
        assertEquals(0.40f, kept[0].confidence, 0.001f)
    }

    @Test
    fun labelMapperHandlesBothZeroIndexedEfficientDetAndOneIndexedCocoSsd() {
        val effdetLabels = listOf("person", "bicycle", "car", "motorcycle")
        assertEquals("person", ObjectDetectorEngine.mapClassIndexToLabel(0, effdetLabels))
        assertEquals("car", ObjectDetectorEngine.mapClassIndexToLabel(2, effdetLabels))

        val cocoLabels = listOf("???", "person", "bicycle", "car", "motorcycle")
        assertEquals("person", ObjectDetectorEngine.mapClassIndexToLabel(0, cocoLabels))
        assertEquals("car", ObjectDetectorEngine.mapClassIndexToLabel(2, cocoLabels))

        // Dim backlit night frame (~55 avg luma due to streetlamp glare) still activates boost + relax
        val (backlitGain, backlitRelax) = XnappiViewModel.computeNightAdaptation(
            SensitivityProfile(autoNightBoost = true, confidenceThreshold = 0.54f),
            avgLuma = 55f
        )
        assertTrue("Backlit night scene must stay boosted: gain=$backlitGain", backlitGain >= 1.85f)
        assertTrue("Backlit night scene must relax cutoff slightly: relax=$backlitRelax", backlitRelax >= 0.06f)
    }
}
