package com.opentrack.health.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HydrationGoalTest {

    @Test
    fun theGoalScalesWithBodyMass() {
        assertThat(UserProfile(weightKg = 70.0).hydrationGoalMl()).isEqualTo(2_100)
        assertThat(UserProfile(weightKg = 100.0).hydrationGoalMl()).isEqualTo(3_000)
        assertThat(UserProfile(weightKg = 50.0).hydrationGoalMl()).isEqualTo(1_500)
    }

    @Test
    fun theGoalIsRoundedToFiftyMillilitreSteps() {
        // 68 kg * 30 = 2040, rounded to the nearest 50 ml.
        assertThat(UserProfile(weightKg = 68.0).hydrationGoalMl() % 50).isEqualTo(0)
        assertThat(UserProfile(weightKg = 68.0).hydrationGoalMl()).isEqualTo(2_050)
    }

    @Test
    fun extremeButValidWeightsStillProduceAUsableGoal() {
        assertThat(UserProfile(weightKg = 25.0).hydrationGoalMl()).isAtLeast(500)
        assertThat(UserProfile(weightKg = 350.0).hydrationGoalMl()).isAtLeast(500)
    }
}
