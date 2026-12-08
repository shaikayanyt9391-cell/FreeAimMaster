package com.freeaim.master.vision

import com.freeaim.master.geometry.Vec2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class ScreenAnalyzerTest {

    @Test
    fun detectsTableCueBallObjectBallAndAimDirectionFromScreenPixels() {
        val w = 480
        val h = 270
        val bg = 0xFF181A20.toInt()
        val felt = 0xFF15803D.toInt()
        val white = 0xFFFFFFFF.toInt()
        val red = 0xFFDC2626.toInt()

        val pixels = IntArray(w * h) { bg }

        // Draw table felt: [48..432] x [36..234]
        val tLeft = 48
        val tRight = 432
        val tTop = 36
        val tBottom = 234
        for (y in tTop..tBottom) {
            for (x in tLeft..tRight) {
                pixels[y * w + x] = felt
            }
        }

        fun drawDisk(cx: Int, cy: Int, r: Int, color: Int) {
            for (dy in -r..r) {
                for (dx in -r..r) {
                    if (dx * dx + dy * dy <= r * r) {
                        val px = cx + dx
                        val py = cy + dy
                        if (px in 0 until w && py in 0 until h) {
                            pixels[py * w + px] = color
                        }
                    }
                }
            }
        }

        val cueCenter = Vec2(140f, 140f)
        val objCenter = Vec2(280f, 100f)
        val dir = (objCenter - cueCenter).normalized()

        // Draw white aiming guideline (2px thick) from r = 9..75
        for (i in 18..150) {
            val d = i * 0.5f
            val px = (cueCenter.x + dir.x * d).roundToInt()
            val py = (cueCenter.y + dir.y * d).roundToInt()
            for (oy in 0..1) {
                for (ox in 0..1) {
                    val x = px + ox
                    val y = py + oy
                    if (x in tLeft..tRight && y in tTop..tBottom) {
                        pixels[y * w + x] = white
                    }
                }
            }
        }

        // Draw cue ball and red object ball
        drawDisk(cueCenter.x.toInt(), cueCenter.y.toInt(), 7, white)
        drawDisk(objCenter.x.toInt(), objCenter.y.toInt(), 7, red)

        val result = ScreenAnalyzer.analyzeFrame(pixels, w, h)
        assertNotNull("Analyzer should detect pool frame", result)
        val det = result!!

        assertTrue("Table left should be near 48", abs(det.bounds.left - tLeft) <= 6f)
        assertTrue("Table right should be near 432", abs(det.bounds.right - tRight) <= 6f)
        assertTrue("Table top should be near 36", abs(det.bounds.top - tTop) <= 6f)
        assertTrue("Table bottom should be near 234", abs(det.bounds.bottom - tBottom) <= 6f)

        assertNotNull("Cue ball should be detected", det.cueBall)
        assertTrue(
            "Cue ball should match (140, 140), was ${det.cueBall}",
            det.cueBall!!.distanceTo(cueCenter) <= 3.5f
        )

        assertTrue(
            "Object ball at (280, 100) should be detected, found ${det.objectBalls}",
            det.objectBalls.any { it.distanceTo(objCenter) <= 3.5f }
        )

        assertNotNull("Aim direction should be detected", det.aimDir)
        val alignment = det.aimDir!!.dot(dir)
        assertEquals(1.0f, alignment, 0.01f)
    }
}
