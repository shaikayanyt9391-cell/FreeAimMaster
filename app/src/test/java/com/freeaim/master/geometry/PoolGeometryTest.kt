package com.freeaim.master.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PoolGeometryTest {

    private val bounds = TableBounds(
        left = 0f,
        top = 0f,
        right = 800f,
        bottom = 400f,
        ballRadius = 15f
    )

    @Test
    fun directHitComputesGhostBallAndThreeLines() {
        val cue = Vec2(200f, 200f)
        val obj = Vec2(400f, 190f) // Slight cut angle
        val aimDir = Vec2(1f, 0f)

        val result = PoolGeometry.computeAim(
            cuePos = cue,
            aimDirRaw = aimDir,
            objectBalls = listOf(obj),
            bounds = bounds,
            config = AimConfig(autoExtend = true, showThreeLines = true, maxBounces = 2)
        )

        assertNotNull("Ghost ball should be detected", result.ghostBallCenter)
        assertEquals(0, result.hitBallIndex)
        assertTrue("Primary segment should exist", result.primarySegments.isNotEmpty())
        assertTrue("Object ball target path should exist", result.objectBallSegments.isNotEmpty())
        assertTrue("Cue deflection tangent line should exist on cut shot", result.cueDeflectionSegments.isNotEmpty())

        // Verify 90-degree orthogonality between object ball line and cue deflection tangent
        val objSeg = result.objectBallSegments.first()
        val defSeg = result.cueDeflectionSegments.first()
        val objDir = (objSeg.end - objSeg.start).normalized()
        val defDir = (defSeg.end - defSeg.start).normalized()
        assertEquals(0f, abs(objDir.dot(defDir)), 1e-3f)
    }

    @Test
    fun cushionBounceReflectsAngleForKickShots() {
        val cue = Vec2(200f, 200f)
        val aimDir = Vec2(0.3f, -1f).normalized() // Hits top cushion away from pockets and bounces 3 segments

        val result = PoolGeometry.computeAim(
            cuePos = cue,
            aimDirRaw = aimDir,
            objectBalls = emptyList(),
            bounds = bounds,
            config = AimConfig(autoExtend = true, showThreeLines = true, maxBounces = 2)
        )

        assertEquals(3, result.primarySegments.size)
        assertEquals(0, result.primarySegments[0].bounceIndex)
        assertEquals(1, result.primarySegments[1].bounceIndex)
        assertEquals(2, result.primarySegments[2].bounceIndex)
    }

    @Test
    fun objectBallPocketCaptureHighlightsTargetPocketAndStopsRay() {
        val cue = Vec2(400f, 200f)
        val obj = Vec2(600f, 100f) // Aiming straight through obj toward top-right pocket (800, 0)
        val aimDir = (obj - cue).normalized()

        val result = PoolGeometry.computeAim(
            cuePos = cue,
            aimDirRaw = aimDir,
            objectBalls = listOf(obj),
            bounds = bounds,
            config = AimConfig(autoExtend = true, showThreeLines = true, maxBounces = 3)
        )

        assertEquals(2, result.pocketedObjectPocketIndex) // Top-right pocket is index 2
        assertEquals(1, result.objectBallSegments.size)
    }
}
