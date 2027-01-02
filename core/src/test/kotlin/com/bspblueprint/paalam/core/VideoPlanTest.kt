package com.bspblueprint.paalam.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VideoPlanTest {
    /** About 1 GB of 1080p from a phone camera: 8 minutes at 17 megabits. */
    private val camera = VideoInfo(1920, 1080, 480_000, 1_030_000_000, 30f, 128_000)

    @Test fun aCameraVideoGetsMuchSmaller() {
        val plan = VideoPlan.plan(camera, hevcEncoder = true)!!
        assertTrue(plan.worthIt)
        assertTrue(plan.hevc)
        assertTrue("${plan.estimatedBytes}", plan.estimatedBytes in 250_000_000..450_000_000)
        val older = VideoPlan.plan(camera, hevcEncoder = false)!!
        assertTrue(older.worthIt)
        assertTrue(older.videoBitrate > plan.videoBitrate)
    }

    @Test fun betterQualityKeepsMoreAndStillSaves() {
        // One minute from a phone's camera: 1080p at 17 megabits a second.
        val camera = VideoInfo(1920, 1080, 60_000, 130_000_000, 30f, 256_000)
        val sizes = ShrinkLevel.values().map { VideoPlan.plan(camera, true, it)!! }
        assertTrue(sizes.all { it.worthIt })
        assertEquals(sizes.map { it.estimatedBytes }.sortedDescending(), sizes.map { it.estimatedBytes })
    }

    @Test fun aSmallVideoIsLeftAlone() {
        assertFalse(VideoPlan.plan(camera.copy(bytes = 200_000_000), hevcEncoder = true)!!.worthIt)
        // H.265 would have to go back to H.264
        assertFalse(VideoPlan.plan(camera.copy(isHevc = true), hevcEncoder = false)!!.worthIt)
    }

    @Test fun moreFramesGetMoreBitsButNotTwiceAsMany() {
        val at30 = VideoPlan.plan(camera, true)!!.videoBitrate
        val at60 = VideoPlan.plan(camera.copy(frameRate = 60f), true)!!.videoBitrate
        assertTrue(at60 > at30 && at60 < at30 * 2)
        assertEquals(at30, VideoPlan.plan(camera.copy(frameRate = 0f), true)!!.videoBitrate)
    }

    @Test fun unreadableVideosGiveNoPlan() {
        assertNull(VideoPlan.plan(camera.copy(width = 0), true))
        assertNull(VideoPlan.plan(camera.copy(durationMs = 0), true))
    }

    @Test fun theNewFileNeverReplacesAnother() {
        val dir = Files.createTempDirectory("shrink").toFile()
        try {
            val original = File(dir, "VID_1.mov").apply { writeText("x") }
            assertEquals("VID_1 (smaller).mp4", VideoPlan.smallerName(original).name)
            File(dir, "VID_1 (smaller).mp4").writeText("y")
            assertEquals("VID_1 (smaller) (1).mp4", VideoPlan.smallerName(original).name)
        } finally {
            dir.deleteRecursively()
        }
    }
}
