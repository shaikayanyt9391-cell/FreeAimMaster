package com.freeaim.master.geometry

import kotlin.math.sqrt

data class BallEntity(
    val number: Int, // 0 = cue ball, 1..15 = object balls
    var pos: Vec2,
    var vel: Vec2 = Vec2(0f, 0f),
    val colorInt: Int,
    val isStriped: Boolean = false,
    var isPocketed: Boolean = false
)

object PoolPhysics {
    private const val FRICTION_DECEL = 320f // px/s^2
    private const val MIN_SPEED = 8f
    private const val CUSHION_RESTITUTION = 0.86f
    private const val BALL_RESTITUTION = 0.96f
    private const val SUB_STEPS = 4

    /**
     * Advances simulation by [dtSeconds]. Returns true if any ball is still moving.
     */
    fun step(
        balls: List<BallEntity>,
        bounds: TableBounds,
        pocketRadius: Float,
        dtSeconds: Float
    ): Boolean {
        val pockets = PoolGeometry.getPocketPositions(bounds)
        val subDt = dtSeconds / SUB_STEPS
        var anyMoving = false

        repeat(SUB_STEPS) {
            for (ball in balls) {
                if (ball.isPocketed) continue
                val speed = ball.vel.length()
                if (speed > MIN_SPEED) {
                    ball.pos = ball.pos + ball.vel * subDt
                    val newSpeed = (speed - FRICTION_DECEL * subDt).coerceAtLeast(0f)
                    ball.vel = if (newSpeed > MIN_SPEED) ball.vel.normalized() * newSpeed else Vec2(0f, 0f)
                } else {
                    ball.vel = Vec2(0f, 0f)
                }

                // Pocket check
                for (pocket in pockets) {
                    if (ball.pos.distanceTo(pocket) < pocketRadius) {
                        if (ball.number == 0) {
                            // Respawn cue ball at head spot on scratch
                            ball.pos = Vec2(bounds.left + bounds.width * 0.25f, (bounds.top + bounds.bottom) * 0.5f)
                            ball.vel = Vec2(0f, 0f)
                        } else {
                            ball.isPocketed = true
                            ball.vel = Vec2(0f, 0f)
                        }
                        break
                    }
                }
                if (ball.isPocketed) continue

                // Cushion collisions
                if (ball.pos.x < bounds.innerLeft) {
                    ball.pos = Vec2(bounds.innerLeft, ball.pos.y)
                    ball.vel = Vec2(-ball.vel.x * CUSHION_RESTITUTION, ball.vel.y)
                } else if (ball.pos.x > bounds.innerRight) {
                    ball.pos = Vec2(bounds.innerRight, ball.pos.y)
                    ball.vel = Vec2(-ball.vel.x * CUSHION_RESTITUTION, ball.vel.y)
                }
                if (ball.pos.y < bounds.innerTop) {
                    ball.pos = Vec2(ball.pos.x, bounds.innerTop)
                    ball.vel = Vec2(ball.vel.x, -ball.vel.y * CUSHION_RESTITUTION)
                } else if (ball.pos.y > bounds.innerBottom) {
                    ball.pos = Vec2(ball.pos.x, bounds.innerBottom)
                    ball.vel = Vec2(ball.vel.x, -ball.vel.y * CUSHION_RESTITUTION)
                }
            }

            // Ball-to-ball elastic collisions
            val minDist = bounds.ballRadius * 2f
            val minDistSq = minDist * minDist
            for (i in balls.indices) {
                val a = balls[i]
                if (a.isPocketed) continue
                for (j in i + 1 until balls.size) {
                    val b = balls[j]
                    if (b.isPocketed) continue
                    val delta = b.pos - a.pos
                    val distSq = delta.lengthSq()
                    if (distSq < minDistSq && distSq > 1e-5f) {
                        val dist = sqrt(distSq)
                        val normal = delta * (1f / dist)
                        val overlap = (minDist - dist) * 0.5f
                        a.pos = a.pos - normal * overlap
                        b.pos = b.pos + normal * overlap

                        val relVel = a.vel - b.vel
                        val velAlongNormal = relVel.dot(normal)
                        if (velAlongNormal > 0f) {
                            val impulse = normal * (velAlongNormal * BALL_RESTITUTION)
                            a.vel = a.vel - impulse
                            b.vel = b.vel + impulse
                        }
                    }
                }
            }
        }

        for (ball in balls) {
            if (!ball.isPocketed && ball.vel.lengthSq() > MIN_SPEED * MIN_SPEED) {
                anyMoving = true
                break
            }
        }
        return anyMoving
    }
}
