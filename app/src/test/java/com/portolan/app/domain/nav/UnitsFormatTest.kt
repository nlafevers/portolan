package com.portolan.app.domain.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class UnitsFormatTest {
    @Test
    fun declinationShowsTenthsAndDirection() {
        assertEquals("Decl 14.3° W", UnitsFormat.declination(-14.27))
        assertEquals("Decl 2.0° E", UnitsFormat.declination(1.96))
        assertEquals("Decl 0.0°", UnitsFormat.declination(-0.04))
    }
}
