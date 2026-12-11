package com.droidshield.app

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.droidshield.core.compat.FuntouchCompatibility
import com.droidshield.core.models.IncidentType
import com.droidshield.core.models.ProtectionPosture
import com.droidshield.core.models.Severity
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.droidshield.security.compat.FuntouchCompatibilityInspector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchSmokeTest {
    @Test
    fun mainActivityLaunchesCleanly() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(ctx, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull(activity)
            }
        }
    }

    @Test
    fun deviceInspectorReadsRealHardwareAndHonestPosture() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val snap = FuntouchCompatibilityInspector.inspect(ctx)
        assertTrue(snap.manufacturer.isNotBlank())
        assertTrue(snap.model.isNotBlank())
        assertTrue(snap.batteryLevelPercent in 0..100)

        val assessment = FuntouchCompatibility.assessProtectionPosture(
            snapshot = snap,
            armedRequested = false,
            monitorServiceRunning = false,
        )
        assertFalse(assessment.posture == ProtectionPosture.MONITORING)
    }

    @Test
    fun incidentEnginePersistsIncidentFields() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = ShieldRepositoryProvider.get(ctx)
        val inc = repo.recordIncident(
            type = IncidentType.MOTION_DETECTED,
            severity = Severity.MEDIUM,
            summary = "Instrumentation verification event",
        )
        assertTrue(inc.incidentId.startsWith("inc-"))
        assertTrue(repo.incidents.value.any { it.incidentId == inc.incidentId })
    }
}
