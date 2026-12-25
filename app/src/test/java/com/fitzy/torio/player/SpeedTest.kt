package com.fitzy.torio.player

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedTest {
    @Test fun presetSpeedsAreKept() {
        for (s in listOf(0.8f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)) assertEquals(s, snapSpeed(s), 0.0001f)
    }
    @Test fun outOfRangeIsClamped() {
        assertEquals(0.5f, snapSpeed(0.1f), 0.0001f)
        assertEquals(3.5f, snapSpeed(9f), 0.0001f)
    }
}
