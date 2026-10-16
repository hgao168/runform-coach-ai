package com.runformcoach.runformcoachai

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RunDayLayoutTest {
    @Test
    fun `every day control keeps a 48dp touch target`() {
        assertEquals(48, RUN_DAY_TOUCH_TARGET_DP)
    }

    @Test
    fun `seven day row fits common width and scrolls only below physical minimum`() {
        val commonPhoneWidthDp = 360
        val planHorizontalPaddingDp = 24
        val narrowPhoneWidthDp = 320

        assertEquals(336, runDayRowWidthDp())
        assertTrue(runDayRowWidthDp() <= commonPhoneWidthDp - planHorizontalPaddingDp)
        assertTrue(runDayRowWidthDp() > narrowPhoneWidthDp - planHorizontalPaddingDp)
    }
}
