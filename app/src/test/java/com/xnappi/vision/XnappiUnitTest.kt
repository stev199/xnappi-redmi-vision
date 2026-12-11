package com.xnappi.vision

import com.xnappi.vision.ml.ObjectDetectorEngine
import com.xnappi.vision.model.RoiConfig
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
    fun roiNormalizationClampsAndOrdersCorners() {
        val raw = RoiConfig(id = 1, name = "Gate", x0 = 0.8f, y0 = 0.7f, x1 = 0.2f, y1 = 0.3f)
        val norm = raw.normalized()
        assertTrue(norm.x0 < norm.x1)
        assertTrue(norm.y0 < norm.y1)
    }
}
