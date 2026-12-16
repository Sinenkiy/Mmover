package com.divinegames.mmover

import org.junit.Assert.*
import org.junit.Test

class CycleDurationSettingTest {
    @Test fun existingPreferenceKeysAndDefaultsRemainCompatible() {
        val movement = CycleDurationSetting.forKey("active_duration")!!
        val pause = CycleDurationSetting.forKey("pause_duration")!!
        assertEquals(10, movement.seconds(movement.defaultValue))
        assertEquals(36, pause.defaultValue)
        assertEquals(180, pause.seconds(pause.defaultValue))
        assertNull(CycleDurationSetting.forKey("auto_stop_minutes"))
    }

    @Test fun pauseUsesFiveSecondStepsIncludingZeroAndFifteenMinutes() {
        val pause = CycleDurationSetting.PAUSE
        assertEquals(0, pause.seconds(0))
        assertEquals(5, pause.seconds(1))
        assertEquals(900, pause.seconds(180))
        assertEquals(0, pause.normalize(Int.MIN_VALUE))
        assertEquals(180, pause.normalize(Int.MAX_VALUE))
    }

    @Test fun movementCannotBeZeroOrExceedTheExistingTwentySecondLimit() {
        val movement = CycleDurationSetting.MOVEMENT
        assertEquals(1, movement.seconds(0))
        assertEquals(20, movement.seconds(21))
        assertEquals(1, movement.normalize(Int.MIN_VALUE))
        assertEquals(20, movement.normalize(Int.MAX_VALUE))
    }
}
