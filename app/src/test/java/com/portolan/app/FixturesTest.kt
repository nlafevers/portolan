package com.portolan.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FixturesTest {
    @Test
    fun expectedListsElevenFixtures() {
        assertEquals(11, Fixtures.expected.size)
    }

    @Test
    fun everyExpectedPdfLoadsAndStartsWithPdfHeader() {
        val header = "%PDF-".encodeToByteArray()
        for (name in Fixtures.expected.keys) {
            val bytes = Fixtures.bytes(name)
            assertTrue("$name is too short", bytes.size >= header.size)
            assertTrue(
                "$name does not start with %PDF-",
                bytes.copyOfRange(0, header.size).contentEquals(header),
            )
        }
    }
}
