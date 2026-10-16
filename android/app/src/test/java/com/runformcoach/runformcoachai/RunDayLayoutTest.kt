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
        val narrowPhoneWidthDp = 320
        val totalHorizontalPaddingDp = PLAN_DAY_PAGE_HORIZONTAL_PADDING_DP * 2

        assertEquals(336, runDayRowWidthDp())
        assertTrue(runDayRowWidthDp() <= commonPhoneWidthDp - totalHorizontalPaddingDp)
        assertTrue(runDayRowWidthDp() > narrowPhoneWidthDp - totalHorizontalPaddingDp)
    }

    @Test
    fun `marathon day row uses enough content width at 360dp`() {
        val marathonContentWidthDp = 360 - (PLAN_DAY_PAGE_HORIZONTAL_PADDING_DP * 2)

        assertEquals(336, marathonContentWidthDp)
        assertEquals(runDayRowWidthDp(), marathonContentWidthDp)
    }
}
