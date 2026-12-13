package com.muzhou.droidagent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageFormatTest {
    @Test
    fun compactPercentRoundsBeforeDroppingDecimal() {
        assertEquals("50.1%", formatPercentCompact(50.06))
        assertEquals("50%", formatPercentCompact(50.0))
        assertEquals("0.5%", formatPercentCompact(0.46))
    }
}
