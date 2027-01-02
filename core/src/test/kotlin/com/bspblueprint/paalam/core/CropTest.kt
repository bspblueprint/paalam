package com.bspblueprint.paalam.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CropTest {
    private fun CropBox.sides() = listOf(left, top, right, bottom)

    @Test fun sidesMoveAloneAndStayInside() {
        val box = CropBox(400f, 300f)
        box.drag(Grip(left = true, top = true), 50f, 40f)
        box.drag(Grip(right = true), 99f, 99f)
        assertEquals(listOf(50f, 40f, 400f, 300f), box.sides())
        box.drag(Grip(left = true), 5000f, 0f)
        assertEquals(368f, box.left)
    }

    @Test fun theWholeFrameSlidesWithoutChangingSize() {
        val box = CropBox(400f, 300f)
        box.drag(Grip(right = true, bottom = true), -200f, -100f)
        box.drag(Grip(), 1000f, 30f)
        assertEquals(listOf(200f, 30f, 400f, 230f), box.sides())
    }

    @Test fun aFixedShapeIsKeptWhateverTheFingerDoes() {
        val random = Random(7)
        for (shape in listOf(1f, 4 / 3f, 16 / 9f, 9 / 16f)) {
            val box = CropBox(4000f, 3000f)
            box.shape(shape)
            repeat(500) {
                val leftSide = random.nextBoolean()
                val topSide = random.nextBoolean()
                val grip = if (it % 5 == 0) Grip() else Grip(leftSide, topSide, !leftSide, !topSide)
                box.drag(grip, random.nextFloat() * 3000 - 1500, random.nextFloat() * 3000 - 1500)
                assertEquals(shape, (box.right - box.left) / (box.bottom - box.top), 0.02f)
                assertTrue(box.left >= 0 && box.top >= 0 && box.right <= 4000 && box.bottom <= 3000 && box.right > box.left)
            }
        }
    }

    @Test fun fourTurnsLeadBack() {
        val box = CropBox(400f, 300f)
        box.drag(Grip(left = true, top = true), 50f, 40f)
        val once = box.turned()
        assertEquals(listOf(0f, 50f, 260f, 400f), once.sides())
        assertEquals(300f, once.width)
        assertEquals(box.sides(), once.turned().turned().turned().sides())
    }

    @Test fun picturesAreNeverMadeLarger() {
        assertEquals(1f, PictureSize.SMALL.scale(800f, 600f))
        assertEquals(1600, pixels(4000 * PictureSize.MEDIUM.scale(4000f, 3000f)))
        assertEquals(1f, PictureSize.FULL.scale(4000f, 3000f))
        val huge = PictureSize.FULL.scale(12000f, 9000f)
        assertTrue(12000 * huge * 9000 * huge <= 50_500_000)
    }
}
