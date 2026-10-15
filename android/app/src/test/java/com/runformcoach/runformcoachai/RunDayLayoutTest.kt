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
    fun `seven day row scrolls rather than shrinking controls on narrow widths`() {
        val supportedPhoneWidthsDp = listOf(320, 360)
        val horizontalScreenAndCardPaddingDp = 64

        assertEquals(360, runDayRowWidthDp())
        supportedPhoneWidthsDp.forEach { widthDp ->
            assertTrue(runDayRowWidthDp() > widthDp - horizontalScreenAndCardPaddingDp)
        }
    }
}
