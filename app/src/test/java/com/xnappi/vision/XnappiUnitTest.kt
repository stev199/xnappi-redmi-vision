package com.xnappi.vision

import com.xnappi.vision.ml.ObjectDetectorEngine
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import org.junit.Assert.assertEquals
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

        val global = SensitivityProfile(sensitivity = 45, confidenceThreshold = 0.55f)
        assertEquals(100, norm.effectiveSensitivity(global))
        assertEquals(45, norm.copy(useGlobalConfig = true).effectiveSensitivity(global))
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
}
