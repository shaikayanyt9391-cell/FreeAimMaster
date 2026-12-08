package com.freeaim.master.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.freeaim.master.geometry.AimConfig
import com.freeaim.master.geometry.AimRenderer
import com.freeaim.master.geometry.BallEntity
import com.freeaim.master.geometry.PoolGeometry
import com.freeaim.master.geometry.PoolPhysics
import com.freeaim.master.geometry.TableBounds
import com.freeaim.master.geometry.Vec2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class TableTheme(val feltColor: Int, val railColor: Int, val label: String) {
    CLASSIC_RED(Color.parseColor("#8B1E13"), Color.parseColor("#2A1812"), "Crimson"),
    TOURNAMENT_GREEN(Color.parseColor("#14532D"), Color.parseColor("#3E2723"), "Green"),
    CHAMPIONSHIP_BLUE(Color.parseColor("#1E3A8A"), Color.parseColor("#1E293B"), "Blue")
}

class PracticeTableView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var aimConfig = AimConfig(autoExtend = true, showThreeLines = true, maxBounces = 2)
        set(value) {
            field = value
            invalidate()
        }

    var tableTheme = TableTheme.CLASSIC_RED
        set(value) {
            field = value
            invalidate()
        }

    private var bounds = TableBounds(0f, 0f, 100f, 50f, 12f)
    private var pocketRadius = 22f
    private val balls = mutableListOf<BallEntity>()
    private var aimDir = Vec2(1f, 0f)
    private var isSimulating = false
    private var lastFrameNanos = 0L

    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val feltPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0D10") }
    private val pocketRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ballStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val cueStickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EAB308")
        strokeWidth = 7f
        strokeCap = Paint.Cap.ROUND
    }

    private val tableRect = RectF()
    private val railRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val padX = w * 0.05f
        val padY = h * 0.08f
        val availW = w - padX * 2f
        val availH = h - padY * 2f

        // Maintain 2:1 pool table aspect ratio
        val tableW: Float
        val tableH: Float
        if (availW / availH > 2f) {
            tableH = availH
            tableW = tableH * 2f
        } else {
            tableW = availW
            tableH = tableW * 0.5f
        }

        val left = (w - tableW) * 0.5f
        val top = (h - tableH) * 0.5f
        val ballRadius = (tableH * 0.036f).coerceIn(10f, 24f)
        pocketRadius = ballRadius * 1.65f

        bounds = TableBounds(left, top, left + tableW, top + tableH, ballRadius)
        tableRect.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
        val railMargin = ballRadius * 1.4f
        railRect.set(
            bounds.left - railMargin,
            bounds.top - railMargin,
            bounds.right + railMargin,
            bounds.bottom + railMargin
        )
        textPaint.textSize = ballRadius * 0.95f

        if (balls.isEmpty()) {
            resetRack()
        }
    }

    fun resetRack() {
        isSimulating = false
        balls.clear()
        val r = bounds.ballRadius
        val midY = (bounds.top + bounds.bottom) * 0.5f

        // Cue ball
        balls.add(
            BallEntity(
                number = 0,
                pos = Vec2(bounds.left + bounds.width * 0.25f, midY),
                colorInt = Color.WHITE
            )
        )

        // Triangle rack at foot spot
        val footX = bounds.left + bounds.width * 0.72f
        val colors = listOf(
            Color.parseColor("#FACC15"), // 1 Yellow
            Color.parseColor("#2563EB"), // 2 Blue
            Color.parseColor("#DC2626"), // 3 Red
            Color.parseColor("#7C3AED"), // 4 Purple
            Color.parseColor("#EA580C"), // 5 Orange
            Color.parseColor("#16A34A"), // 6 Green
            Color.parseColor("#7F1D1D"), // 7 Maroon
            Color.parseColor("#111827"), // 8 Black
            Color.parseColor("#EAB308")  // 9
        )

        val spacingX = r * 1.82f
        val spacingY = r * 2.08f
        var idx = 0
        for (col in 0..3) {
            for (row in 0..col) {
                if (idx >= colors.size) break
                val bx = footX + col * spacingX
                val by = midY + (row - col * 0.5f) * spacingY
                val num = if (col == 2 && row == 1) 8 else (idx + 1)
                val colColor = if (num == 8) Color.parseColor("#111827") else colors[idx]
                balls.add(BallEntity(number = num, pos = Vec2(bx, by), colorInt = colColor))
                idx++
            }
        }
        aimDir = Vec2(1f, 0f)
        invalidate()
    }

    fun setupBankDrill() {
        isSimulating = false
        balls.clear()
        val midY = (bounds.top + bounds.bottom) * 0.5f
        balls.add(BallEntity(0, Vec2(bounds.left + bounds.width * 0.30f, midY + bounds.height * 0.12f), colorInt = Color.WHITE))
        balls.add(BallEntity(8, Vec2(bounds.left + bounds.width * 0.62f, bounds.top + bounds.height * 0.28f), colorInt = Color.parseColor("#111827")))
        balls.add(BallEntity(1, Vec2(bounds.left + bounds.width * 0.50f, midY), colorInt = Color.parseColor("#FACC15")))
        aimDir = Vec2(0.88f, -0.47f).normalized()
        invalidate()
    }

    fun shoot(powerFraction: Float) {
        if (isSimulating) return
        val cue = balls.firstOrNull { it.number == 0 } ?: return
        val maxSpeed = bounds.width * 1.45f
        val speed = (powerFraction.coerceIn(0.1f, 1f)) * maxSpeed
        cue.vel = aimDir.normalized() * speed
        isSimulating = true
        lastFrameNanos = System.nanoTime()
        postInvalidateOnAnimation()
    }

    fun nudgeAngle(deltaDegrees: Float) {
        val rad = Math.toRadians(deltaDegrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        aimDir = Vec2(aimDir.x * c - aimDir.y * s, aimDir.x * s + aimDir.y * c).normalized()
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isSimulating) return true
        val cue = balls.firstOrNull { it.number == 0 } ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val touch = Vec2(event.x, event.y)
                val diff = touch - cue.pos
                if (diff.lengthSq() > 16f) {
                    aimDir = diff.normalized()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bounds.width <= 10f) return

        // Draw rails & felt
        railPaint.color = tableTheme.railColor
        feltPaint.color = tableTheme.feltColor
        canvas.drawRoundRect(railRect, 24f, 24f, railPaint)
        canvas.drawRect(tableRect, feltPaint)

        // Draw 6 pockets
        for (p in PoolGeometry.getPocketPositions(bounds)) {
            canvas.drawCircle(p.x, p.y, pocketRadius, pocketPaint)
            canvas.drawCircle(p.x, p.y, pocketRadius, pocketRimPaint)
        }

        val cue = balls.firstOrNull { it.number == 0 }
        val activeObjects = balls.filter { it.number != 0 && !it.isPocketed }

        // Draw aiming guidelines when stationary
        if (!isSimulating && cue != null) {
            val result = PoolGeometry.computeAim(
                cuePos = cue.pos,
                aimDirRaw = aimDir,
                objectBalls = activeObjects.map { it.pos },
                bounds = bounds,
                config = aimConfig
            )
            AimRenderer.drawAimResult(canvas, result, bounds)

            // Draw cue stick behind cue ball
            val stickStart = cue.pos - aimDir * (bounds.ballRadius * 1.8f)
            val stickEnd = cue.pos - aimDir * (bounds.ballRadius * 12f)
            canvas.drawLine(stickStart.x, stickStart.y, stickEnd.x, stickEnd.y, cueStickPaint)
        }

        // Draw balls
        val r = bounds.ballRadius
        for (b in balls) {
            if (b.isPocketed) continue
            ballPaint.color = b.colorInt
            canvas.drawCircle(b.pos.x, b.pos.y, r, ballPaint)
            canvas.drawCircle(b.pos.x, b.pos.y, r, ballStrokePaint)

            if (b.number > 0) {
                ballPaint.color = Color.WHITE
                canvas.drawCircle(b.pos.x, b.pos.y, r * 0.48f, ballPaint)
                canvas.drawText(b.number.toString(), b.pos.x, b.pos.y + textPaint.textSize * 0.35f, textPaint)
            }
        }

        // Step physics if simulating
        if (isSimulating) {
            val now = System.nanoTime()
            val dt = ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
            lastFrameNanos = now
            val stillMoving = PoolPhysics.step(balls, bounds, pocketRadius * 0.9f, dt)
            if (stillMoving) {
                postInvalidateOnAnimation()
            } else {
                isSimulating = false
                invalidate()
            }
        }
    }
}
