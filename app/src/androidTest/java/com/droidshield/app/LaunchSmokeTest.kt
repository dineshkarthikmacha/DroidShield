package com.droidshield.app

import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import org.junit.Test

class LaunchSmokeTest {
    @Test
    fun launchShowsWelcomeMessage() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.welcomeMessage))
                .check(matches(withText("DroidShield is ready.")))
        }
    }
}
