package com.droidshield.security

import android.hardware.SensorManager
import com.droidshield.security.service.MotionDetectionMath
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityUnitTest {
    @Test
    fun stationaryGravityProducesNearZeroDelta() {
        val delta = MotionDetectionMath.linearAccelerationDelta(0f, SensorManager.GRAVITY_EARTH, 0f)
        assertTrue(delta < 0.05f)
    }

    @Test
    fun suddenMovementExceedsAlertThreshold() {
        val delta = MotionDetectionMath.linearAccelerationDelta(7.5f, SensorManager.GRAVITY_EARTH + 5.0f, 3.0f)
        assertTrue(delta > 4.2f)
    }
}
