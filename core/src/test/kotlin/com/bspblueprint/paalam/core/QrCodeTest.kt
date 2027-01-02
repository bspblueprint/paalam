package com.bspblueprint.paalam.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** That a camera can read the codes is checked on the virtual phones, with a real reader. Here: the shape, and the limits. */
class QrCodeTest {
    @Test fun aCodeHasItsThreeCornersAndTheRightSize() {
        val code = QrCode.of("http://192.168.1.23:8895")!!
        assertEquals(25, code.size)
        for ((x, y) in listOf(0 to 0, code.size - 7 to 0, 0 to code.size - 7)) {
            assertTrue((0..6).all { code.cells[y][x + it] && code.cells[y + 6][x + it] })
            assertTrue((1..5).none { code.cells[y + 1][x + it] })
            assertTrue(code.cells[y + 3][x + 3])
        }
    }

    @Test fun whatIsTooLongGivesNoCode() {
        assertEquals(41, QrCode.of("x".repeat(106))!!.size)
        assertNull(QrCode.of("x".repeat(107)))
    }
}
