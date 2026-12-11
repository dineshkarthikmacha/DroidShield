package com.droidshield.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WelcomeMessageTest {
    @Test
    fun initialMessageIsAvailable() {
        assertEquals("DroidShield SOC", WelcomeMessage.text)
    }
}
