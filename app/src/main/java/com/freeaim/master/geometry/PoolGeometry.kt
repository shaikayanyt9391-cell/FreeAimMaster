package com.freeaim.master.geometry

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

data class Vec2(val x: Float, val y: Float) {
    operator fun plus(other: Vec2) = Vec2(x + other.x, y + other.y)
    operator fun minus(other: Vec2) = Vec2(x - other.x, y - other.y)
    operator fun times(scalar: Float) = Vec2(x * scalar, y * scalar)

    fun dot(other: Vec2): Float = x * other.x + y * other.y
    fun lengthSq(): Float = x * x + y * y
    fun length(): Float = sqrt(lengthSq())

    fun normalized(): Vec2 {
        val len = length()
        return if (len > 1e-6f) Vec2(x / len, y / len) else Vec2(1f, 0f)
    }

    fun distanceTo(other: Vec2): Float = (this - other).length()
}

data class TableBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val ballRadius: Float
) {
    val innerLeft: Float get() = left + ballRadius
    val innerRight: Float get() = right - ballRadius
    val innerTop: Float get() = top + ballRadius
    val innerBottom: Float get() = bottom - ballRadius
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

data class RaySegment(
    val start: Vec2,
    val end: Vec2,
    val bounceIndex: Int = 0
)

data class AimConfig(
    val autoExtend: Boolean = true,
    val showThreeLines: Boolean = true,
    val maxBounces: Int = 3, // 0 = direct only, 1-4 = multi-bounce bank & kick shots
    val maxDirectLength: Float = 260f
)

data class AimResult(
    val primarySegments: List<RaySegment>,
    val ghostBallCenter: Vec2?,
    val hitBallIndex: Int?,
    val objectBallSegments: List<RaySegment>,
    val cueDeflectionSegments: List<RaySegment>,
    val pocketedObjectPocketIndex: Int? = null,
    val scratchCuePocketIndex: Int? = null
)

object PoolGeometry {

    private const val EPS = 1e-3f

    /**
     * Computes full aiming geometry:
     * - Primary cue-ball ray (with kick-shot cushion bounces & pocket scratch detection)
     * - Ghost-ball contact point on the first intersected object ball
     * - 3-line geometry: Object-ball multi-bounce bank path (with target pocket highlight)
     *   + Cue-ball multi-bounce post-impact deflection path
     */
    fun computeAim(
        cuePos: Vec2,
        aimDirRaw: Vec2,
        objectBalls: List<Vec2>,
        bounds: TableBounds,
        config: AimConfig
    ): AimResult {
        val aimDir = aimDirRaw.normalized()
        val effectiveBounces = if (config.autoExtend) config.maxBounces.coerceIn(0, 4) else 0
        val pockets = getPocketPositions(bounds)
        val pocketCaptureRadius = bounds.ballRadius * 1.75f

        val primarySegments = mutableListOf<RaySegment>()
        var currentOrigin = cuePos
        var currentDir = aimDir
        var ghostBall: Vec2? = null
        var hitIndex: Int? = null
        var scratchPocketIndex: Int? = null

        val maxSteps = effectiveBounces + 1
        for (bounce in 0 until maxSteps) {
            val ballHit = findNearestBallHit(currentOrigin, currentDir, objectBalls, bounds.ballRadius * 2f)
            val wallHit = intersectCushion(currentOrigin, currentDir, bounds)
            val pocketHit = findNearestPocketHit(currentOrigin, currentDir, pockets, pocketCaptureRadius)

            val ballDist = ballHit?.first ?: Float.POSITIVE_INFINITY
            val wallDist = wallHit?.first ?: Float.POSITIVE_INFINITY
            val pocketDist = pocketHit?.first ?: Float.POSITIVE_INFINITY

            if (!config.autoExtend) {
                val clampedDist = min(config.maxDirectLength, min(ballDist, min(wallDist, pocketDist)))
                val endPt = currentOrigin + currentDir * clampedDist
                primarySegments.add(RaySegment(currentOrigin, endPt, bounce))
                if (ballHit != null && ballDist <= config.maxDirectLength && ballDist <= wallDist && ballDist <= pocketDist) {
                    ghostBall = currentOrigin + currentDir * ballDist
                    hitIndex = ballHit.second
                }
                break
            }

            if (pocketHit != null && pocketDist <= ballDist && pocketDist <= wallDist + bounds.ballRadius * 0.6f) {
                primarySegments.add(RaySegment(currentOrigin, pockets[pocketHit.second], bounce))
                scratchPocketIndex = pocketHit.second
                break
            } else if (ballHit != null && ballDist <= wallDist) {
                val hitPoint = currentOrigin + currentDir * ballDist
                primarySegments.add(RaySegment(currentOrigin, hitPoint, bounce))
                ghostBall = hitPoint
                hitIndex = ballHit.second
                break
            } else if (wallHit != null) {
                val (dist, hitPoint, normal) = wallHit
                if (dist > EPS) {
                    primarySegments.add(RaySegment(currentOrigin, hitPoint, bounce))
                }
                currentDir = reflect(currentDir, normal).normalized()
                currentOrigin = hitPoint + currentDir * EPS
            } else {
                break
            }
        }

        val objectSegments = mutableListOf<RaySegment>()
        val deflectionSegments = mutableListOf<RaySegment>()
        var objectPocketIndex: Int? = null

        val contactPoint = ghostBall
        val targetIdx = hitIndex
        if (config.showThreeLines && contactPoint != null && targetIdx != null) {
            val targetBallPos = objectBalls[targetIdx]
            val impactDir = (targetBallPos - contactPoint).normalized()

            // 1. Object ball path (multi-bounce bank shots + pocket capture!)
            val bankBounces = if (config.autoExtend) effectiveBounces else 0
            var objOrigin = targetBallPos
            var objDir = impactDir
            val otherBalls = objectBalls.filterIndexed { idx, _ -> idx != targetIdx }

            for (b in 0..bankBounces) {
                val secondaryBallHit = findNearestBallHit(objOrigin, objDir, otherBalls, bounds.ballRadius * 2f)
                val wallHit = intersectCushion(objOrigin, objDir, bounds)
                val pocketHit = findNearestPocketHit(objOrigin, objDir, pockets, pocketCaptureRadius)

                val bDist = secondaryBallHit?.first ?: Float.POSITIVE_INFINITY
                val wDist = wallHit?.first ?: Float.POSITIVE_INFINITY
                val pDist = pocketHit?.first ?: Float.POSITIVE_INFINITY

                if (!config.autoExtend) {
                    val d = min(config.maxDirectLength * 0.85f, min(bDist, min(wDist, pDist)))
                    objectSegments.add(RaySegment(objOrigin, objOrigin + objDir * d, b))
                    break
                }

                if (pocketHit != null && pDist <= bDist && pDist <= wDist + bounds.ballRadius * 0.6f) {
                    objectSegments.add(RaySegment(objOrigin, pockets[pocketHit.second], b))
                    objectPocketIndex = pocketHit.second
                    break
                } else if (secondaryBallHit != null && bDist <= wDist) {
                    objectSegments.add(RaySegment(objOrigin, objOrigin + objDir * bDist, b))
                    break
                } else if (wallHit != null) {
                    val (_, hitPt, normal) = wallHit
                    objectSegments.add(RaySegment(objOrigin, hitPt, b))
                    objDir = reflect(objDir, normal).normalized()
                    objOrigin = hitPt + objDir * EPS
                } else {
                    break
                }
            }

            // 2. Cue ball 90-degree tangent / deflection path (with cushion bounces!)
            val incomingDir = (primarySegments.lastOrNull()?.let { it.end - it.start } ?: aimDir).normalized()
            val perp1 = Vec2(-impactDir.y, impactDir.x)
            val perp2 = Vec2(impactDir.y, -impactDir.x)
            val tangentDir = if (incomingDir.dot(perp1) >= incomingDir.dot(perp2)) perp1 else perp2

            val cutAlignment = abs(incomingDir.dot(impactDir))
            if (cutAlignment < 0.995f) {
                var defOrigin: Vec2 = contactPoint
                var defDir = tangentDir
                val cueBounces = if (config.autoExtend) min(effectiveBounces, 2) else 0

                for (b in 0..cueBounces) {
                    val defWall = intersectCushion(defOrigin, defDir, bounds)
                    val defPocket = findNearestPocketHit(defOrigin, defDir, pockets, pocketCaptureRadius)
                    val wDist = defWall?.first ?: Float.POSITIVE_INFINITY
                    val pDist = defPocket?.first ?: Float.POSITIVE_INFINITY

                    if (!config.autoExtend) {
                        val d = min(140f, min(wDist, pDist))
                        deflectionSegments.add(RaySegment(defOrigin, defOrigin + defDir * d, b))
                        break
                    }

                    if (defPocket != null && pDist <= wDist + bounds.ballRadius * 0.6f) {
                        deflectionSegments.add(RaySegment(defOrigin, pockets[defPocket.second], b))
                        if (scratchPocketIndex == null) scratchPocketIndex = defPocket.second
                        break
                    } else if (defWall != null) {
                        val (_, hitPt, normal) = defWall
                        deflectionSegments.add(RaySegment(defOrigin, hitPt, b))
                        defDir = reflect(defDir, normal).normalized()
                        defOrigin = hitPt + defDir * EPS
                    } else {
                        break
                    }
                }
            }
        }

        return AimResult(
            primarySegments = primarySegments,
            ghostBallCenter = ghostBall,
            hitBallIndex = hitIndex,
            objectBallSegments = objectSegments,
            cueDeflectionSegments = deflectionSegments,
            pocketedObjectPocketIndex = objectPocketIndex,
            scratchCuePocketIndex = scratchPocketIndex
        )
    }

    /**
     * Finds the nearest pocket along ray (origin + t * dir) within [captureRadius].
     */
    fun findNearestPocketHit(
        origin: Vec2,
        dir: Vec2,
        pockets: List<Vec2>,
        captureRadius: Float
    ): Pair<Float, Int>? = findNearestBallHit(origin, dir, pockets, captureRadius)

    /**
     * Finds the nearest positive intersection distance `t` between ray (origin + t * dir)
     * and any circle of radius `combinedRadius` centered at `balls[i]`.
     */
    fun findNearestBallHit(
        origin: Vec2,
        dir: Vec2,
        balls: List<Vec2>,
        combinedRadius: Float
    ): Pair<Float, Int>? {
        var bestT = Float.POSITIVE_INFINITY
        var bestIdx = -1
        val rSq = combinedRadius * combinedRadius

        for (i in balls.indices) {
            val oc = origin - balls[i]
            val b = oc.dot(dir)
            val c = oc.dot(oc) - rSq
            val discriminant = b * b - c
            if (discriminant < 0f) continue

            val sqrtD = sqrt(discriminant)
            val t1 = -b - sqrtD
            val t2 = -b + sqrtD

            val t = when {
                t1 > EPS -> t1
                // Allow near-grazing start, reject already-overlapping ghost/cue positions
                t1 > -combinedRadius * 0.25f && t2 > EPS -> t2
                else -> Float.POSITIVE_INFINITY
            }

            if (t < bestT) {
                bestT = t
                bestIdx = i
            }
        }

        return if (bestIdx >= 0) Pair(bestT, bestIdx) else null
    }

    /**
     * Intersects ray (origin + t * dir) with the inner cushion rectangle of [bounds].
     * Returns Triple(distance, hitPoint, inwardNormal).
     */
    fun intersectCushion(
        origin: Vec2,
        dir: Vec2,
        bounds: TableBounds
    ): Triple<Float, Vec2, Vec2>? {
        var bestT = Float.POSITIVE_INFINITY
        var bestNormal = Vec2(0f, 0f)

        if (dir.x < -1e-6f) {
            val t = (bounds.innerLeft - origin.x) / dir.x
            if (t > EPS && t < bestT) {
                bestT = t
                bestNormal = Vec2(1f, 0f)
            }
        }
        if (dir.x > 1e-6f) {
            val t = (bounds.innerRight - origin.x) / dir.x
            if (t > EPS && t < bestT) {
                bestT = t
                bestNormal = Vec2(-1f, 0f)
            }
        }
        if (dir.y < -1e-6f) {
            val t = (bounds.innerTop - origin.y) / dir.y
            if (t > EPS && t < bestT) {
                bestT = t
                bestNormal = Vec2(0f, 1f)
            }
        }
        if (dir.y > 1e-6f) {
            val t = (bounds.innerBottom - origin.y) / dir.y
            if (t > EPS && t < bestT) {
                bestT = t
                bestNormal = Vec2(0f, -1f)
            }
        }

        if (!bestT.isFinite()) return null
        val hitPt = Vec2(
            (origin.x + dir.x * bestT).coerceIn(bounds.innerLeft, bounds.innerRight),
            (origin.y + dir.y * bestT).coerceIn(bounds.innerTop, bounds.innerBottom)
        )
        return Triple(bestT, hitPt, bestNormal)
    }

    fun reflect(dir: Vec2, normal: Vec2): Vec2 {
        val dDotN = dir.dot(normal)
        return dir - normal * (2f * dDotN)
    }

    fun getPocketPositions(bounds: TableBounds): List<Vec2> {
        val midX = (bounds.left + bounds.right) * 0.5f
        return listOf(
            Vec2(bounds.left, bounds.top),
            Vec2(midX, bounds.top),
            Vec2(bounds.right, bounds.top),
            Vec2(bounds.left, bounds.bottom),
            Vec2(midX, bounds.bottom),
            Vec2(bounds.right, bounds.bottom)
        )
    }
}
