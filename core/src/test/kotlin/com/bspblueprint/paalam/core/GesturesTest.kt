package com.bspblueprint.paalam.core

import org.junit.Assert.assertEquals
import org.junit.Test

class GesturesTest {
    @Test
    fun theSidesSkipAndTheMiddleDoesNot() {
        assertEquals(TapZone.BACK, tapZone(10f, 900))
        assertEquals(TapZone.MIDDLE, tapZone(450f, 900))
        assertEquals(TapZone.FORWARD, tapZone(890f, 900))
    }

    @Test
    fun quickTapsOnOneSideAddUp() {
        val count = SkipCount()
        assertEquals(10, count.tap(TapZone.FORWARD, 1000))
        assertEquals(20, count.tap(TapZone.FORWARD, 1500))
        assertEquals(30, count.tap(TapZone.FORWARD, 2400))
        // the other side starts again, and so does a tap that comes late
        assertEquals(10, count.tap(TapZone.BACK, 2600))
        assertEquals(10, count.tap(TapZone.BACK, 9000))
        count.clear()
        assertEquals(10, count.tap(TapZone.BACK, 9100))
    }

    @Test
    fun swipingUpRaisesALevelAndDownLowersIt() {
        assertEquals(0.5f, draggedLevel(0.25f, 300f, 1600), 0.001f)
        assertEquals(0f, draggedLevel(0.25f, -900f, 1600), 0.001f)
        assertEquals(1f, draggedLevel(0.9f, 900f, 1600), 0.001f)
        assertEquals(0.4f, draggedLevel(0.4f, 100f, 0), 0.001f)
    }

    @Test
    fun aPictureStaysOnTheScreen() {
        assertEquals(100f, keptInside(-50f, 800f, 1000f), 0.001f)
        assertEquals(0f, keptInside(30f, 2000f, 1000f), 0.001f)
        assertEquals(-1000f, keptInside(-1500f, 2000f, 1000f), 0.001f)
        assertEquals(-400f, keptInside(-400f, 2000f, 1000f), 0.001f)
        // the point under the fingers stays put while zooming
        assertEquals(-500f, zoomedAround(0f, 500f, 2f), 0.001f)
    }

    @Test
    fun largePicturesAreReadSmaller() {
        assertEquals(1, sampleFor(4000, 4096))
        assertEquals(2, sampleFor(8000, 4096))
        assertEquals(4, sampleFor(12000, 4096))
    }
}
