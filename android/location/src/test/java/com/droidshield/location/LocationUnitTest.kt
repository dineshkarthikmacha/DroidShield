package com.droidshield.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationUnitTest {
    @Test
    fun validatesRealisticCoordinatesAndRejectsOriginPlaceholder() {
        assertTrue(LocationValidation.isValidCoordinate(17.3850, 78.4867))
        assertFalse(LocationValidation.isValidCoordinate(0.0, 0.0))
        assertFalse(LocationValidation.isValidCoordinate(95.0, 78.0))
        assertFalse(LocationValidation.isValidCoordinate(17.0, 185.0))
    }
}
