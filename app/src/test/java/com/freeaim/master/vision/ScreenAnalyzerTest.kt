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

    @Test
    fun detectsRealEightBallPoolBlendedAimLineAndCueOverDistractor() {
        val w = 480
        val h = 270
        val bg = 0xFF181A20.toInt()
        val tealFelt = 0xFF55D5B4.toInt() // Real Miniclip 8 Ball Pool teal felt
        val blendedAim = 0xFFC5F2D3.toInt() // Real GPU-blended aiming line RGB (197, 242, 211)
        val white = 0xFFFFFFFF.toInt()
        val cueStick = 0xFF9E6B43.toInt()
        val blueBall = 0xFF1D4ED8.toInt()

        val pixels = IntArray(w * h) { bg }
        val tLeft = 40
        val tRight = 440
        val tTop = 35
        val tBottom = 235
        for (y in tTop..tBottom) {
            for (x in tLeft..tRight) {
                pixels[y * w + x] = tealFelt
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

        val cueCenter = Vec2(160f, 130f)
        val objCenter = Vec2(310f, 155f)
        val distractorWhite = Vec2(360f, 90f)
        val dir = (objCenter - cueCenter).normalized()

        // Blended semi-transparent aiming line from r = 8..75
        for (i in 16..150) {
            val d = i * 0.5f
            val px = (cueCenter.x + dir.x * d).roundToInt()
            val py = (cueCenter.y + dir.y * d).roundToInt()
            if (px in tLeft..tRight && py in tTop..tBottom) {
                pixels[py * w + px] = blendedAim
            }
        }

        // Wooden cue stick behind the cue ball (-dir)
        for (i in 24..90) {
            val d = i * 0.5f
            val px = (cueCenter.x - dir.x * d).roundToInt()
            val py = (cueCenter.y - dir.y * d).roundToInt()
            for (oy in -1..1) {
                for (ox in -1..1) {
                    val x = px + ox
                    val y = py + oy
                    if (x in tLeft..tRight && y in tTop..tBottom) {
                        pixels[y * w + x] = cueStick
                    }
                }
            }
        }

        // Cue ball (radius ~6 on 200px tall table), distractor white circle, and object ball
        drawDisk(cueCenter.x.toInt(), cueCenter.y.toInt(), 6, white)
        drawDisk(distractorWhite.x.toInt(), distractorWhite.y.toInt(), 6, white)
        drawDisk(objCenter.x.toInt(), objCenter.y.toInt(), 6, blueBall)

        val det = ScreenAnalyzer.analyzeFrame(pixels, w, h)
        assertNotNull(det)
        assertNotNull("Cue ball should be resolved", det!!.cueBall)
        assertTrue(
            "Cue ball with aim line & cue stick should beat distractor white circle, got ${det.cueBall}",
            det.cueBall!!.distanceTo(cueCenter) <= 3.5f
        )
        assertNotNull("Blended aim line should be detected", det.aimDir)
        assertEquals(1.0f, det.aimDir!!.dot(dir), 0.015f)
        assertTrue(
            "Blue object ball should be detected",
            det.objectBalls.any { it.distanceTo(objCenter) <= 3.5f }
        )
    }

    @Test
    fun detectsCueStickOnlyAtDownscaled320x180WithGreenHudNoise() {
        val w = 320
        val h = 180
        val bg = 0xFF181A20.toInt()
        val greenFelt = 0xFF15803D.toInt()
        val white = 0xFFFFFFFF.toInt()
        val stickWood = 0xFFC28E5C.toInt()
        val yellowBall = 0xFFFACC15.toInt()

        val pixels = IntArray(w * h) { bg }

        // Top HUD green XP/status bars (must NOT stretch table bounds upward)
        for (y in 4..12) {
            for (x in 60..140) pixels[y * w + x] = greenFelt
        }

        // Real table felt [36..284] x [28..154] (248x126 -> r ~ 3.59)
        val tLeft = 36
        val tRight = 284
        val tTop = 28
        val tBottom = 154
        for (y in tTop..tBottom) {
            for (x in tLeft..tRight) pixels[y * w + x] = greenFelt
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

        val cueCenter = Vec2(130f, 95f)
        val objCenter = Vec2(215f, 75f)
        val dir = (objCenter - cueCenter).normalized()

        // Short 2-ball-length white stub (simulating beginner/short cue) + long cue stick shaft
        for (i in 10..26) {
            val d = i * 0.5f
            val px = (cueCenter.x + dir.x * d).roundToInt()
            val py = (cueCenter.y + dir.y * d).roundToInt()
            pixels[py * w + px] = white
        }
        for (i in 16..110) {
            val d = i * 0.5f
            val px = (cueCenter.x - dir.x * d).roundToInt()
            val py = (cueCenter.y - dir.y * d).roundToInt()
            pixels[py * w + px] = stickWood
        }

        drawDisk(cueCenter.x.toInt(), cueCenter.y.toInt(), 4, white)
        drawDisk(objCenter.x.toInt(), objCenter.y.toInt(), 4, yellowBall)

        val det = ScreenAnalyzer.analyzeFrame(pixels, w, h)
        assertNotNull(det)
        assertTrue("Top bound should stay near 28 despite HUD bar, got ${det!!.bounds.top}", det.bounds.top >= 24f)
        assertNotNull("Cue ball should be detected at 320x180", det.cueBall)
        assertTrue("Cue ball should match (130, 95), got ${det.cueBall}", det.cueBall!!.distanceTo(cueCenter) <= 3.5f)
        assertNotNull("Cue stick shaft + short stub should detect aim direction", det.aimDir)
        assertEquals(1.0f, det.aimDir!!.dot(dir), 0.02f)
    }

    @Test
    fun rejectsGoldRingCueStickFlipAndExcludesStickFromObjectBalls() {
        val w = 640
        val h = 288
        val bg = 0xFF141820.toInt()
        val blueFelt = 0xFF3896BA.toInt() // Real 8BP blue felt (56, 150, 186)
        val ivoryCue = 0xFFFFF5C7.toInt() // Warm ivory white cue ball
        val spinDot = 0xFF56564C.toInt()  // Center spin dot
        val whiteLine = 0xFFF2F2F2.toInt()
        val goldStick = 0xFFD99B26.toInt()
        val goldWhiteInlay = 0xFFFFEA8A.toInt() // Warm gold-white inlay on cue stick
        val brownBall = 0xFF7C2D12.toInt()

        val pixels = IntArray(w * h) { bg }
        val tLeft = 120
        val tRight = 519
        val tTop = 63
        val tBottom = 270
        for (y in tTop..tBottom) {
            for (x in tLeft..tRight) pixels[y * w + x] = blueFelt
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

        val cueCenter = Vec2(281f, 204f)
        val objCenter = Vec2(227f, 184f)
        val dir = (objCenter - cueCenter).normalized() // Aiming up-left (~197 deg)

        // Forward aiming line toward brown ball
        for (i in 12..90) {
            val d = i * 0.5f
            val px = (cueCenter.x + dir.x * d).roundToInt()
            val py = (cueCenter.y + dir.y * d).roundToInt()
            pixels[py * w + px] = whiteLine
        }

        // Ornate gold-and-ivory cue stick extending behind cue ball (-dir)
        for (i in 20..220) {
            val d = i * 0.5f
            val px = (cueCenter.x - dir.x * d).roundToInt()
            val py = (cueCenter.y - dir.y * d).roundToInt()
            val col = if (i % 10 < 4) goldWhiteInlay else goldStick
            for (oy in -2..2) {
                for (ox in -2..2) {
                    val x = px + ox
                    val y = py + oy
                    if (x in 0 until w && y in 0 until h) pixels[y * w + x] = col
                }
            }
        }

        drawDisk(cueCenter.x.toInt(), cueCenter.y.toInt(), 6, ivoryCue)
        drawDisk(cueCenter.x.toInt(), cueCenter.y.toInt(), 2, spinDot)
        drawDisk(objCenter.x.toInt(), objCenter.y.toInt(), 6, brownBall)

        val det = ScreenAnalyzer.analyzeFrame(pixels, w, h)
        assertNotNull(det)
        assertNotNull("Warm cue ball with spin dot should be detected", det!!.cueBall)
        assertTrue("Cue ball should match (281, 204), got ${det.cueBall}", det.cueBall!!.distanceTo(cueCenter) <= 3.5f)
        assertNotNull("Aim direction should point up-left toward brown ball, not flip down stick", det.aimDir)
        assertTrue("Expected forward alignment > 0.99, got ${det.aimDir!!.dot(dir)}", det.aimDir!!.dot(dir) > 0.99f)
        assertTrue(
            "Cue stick inlays must NOT be detected as object balls, got ${det.objectBalls}",
            det.objectBalls.none { ob -> (ob - cueCenter).dot(dir * -1f) > 8f }
        )
    }
}
