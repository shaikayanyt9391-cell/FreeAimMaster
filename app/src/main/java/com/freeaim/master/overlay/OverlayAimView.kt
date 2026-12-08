package com.freeaim.master.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.freeaim.master.geometry.AimConfig
import com.freeaim.master.geometry.AimRenderer
import com.freeaim.master.geometry.PoolGeometry
import com.freeaim.master.geometry.TableBounds
import com.freeaim.master.geometry.Vec2

class OverlayAimView(context: Context) : View(context) {

    var aimConfig = AimConfig(autoExtend = true, showThreeLines = true, maxBounces = 2)
        set(value) {
            field = value
            invalidate()
        }

    var isLocked = false
        set(value) {
            field = value
            invalidate()
        }

    var isCalibrating = false
        set(value) {
            field = value
            invalidate()
        }

    var useObjectBall = true
        set(value) {
            field = value
            invalidate()
        }

    private var tableLeft = 140f
    private var tableTop = 260f
    private var tableRight = 940f
    private var tableBottom = 720f
    private var ballRadius = 18f

    private var cuePos = Vec2(340f, 490f)
    private var aimHandle = Vec2(620f, 410f)
    private var objectBallPos = Vec2(650f, 400f)

    private enum class DragTarget {
        NONE, CUE, AIM, OBJECT_BALL, TOP_LEFT, BOTTOM_RIGHT
    }

    private var activeDrag = DragTarget.NONE
    private var initialized = false

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 46, 204, 113)
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }

    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val handleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 24f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    private val frameRect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!initialized && w > 0 && h > 0) {
            initialized = true
            loadCalibrationOrDefault(w, h)
        }
    }

    private fun loadCalibrationOrDefault(w: Int, h: Int) {
        val prefs = context.getSharedPreferences("freeaim_overlay", Context.MODE_PRIVATE)
        if (prefs.contains("left")) {
            tableLeft = prefs.getFloat("left", w * 0.12f).coerceIn(20f, w - 120f)
            tableTop = prefs.getFloat("top", h * 0.25f).coerceIn(20f, h - 120f)
            tableRight = prefs.getFloat("right", w * 0.88f).coerceIn(tableLeft + 100f, w - 20f)
            tableBottom = prefs.getFloat("bottom", h * 0.72f).coerceIn(tableTop + 100f, h - 20f)
        } else {
            tableLeft = w * 0.10f
            tableRight = w * 0.90f
            tableTop = h * 0.24f
            tableBottom = h * 0.72f
        }
        resetHandles()
    }

    private fun saveCalibration() {
        context.getSharedPreferences("freeaim_overlay", Context.MODE_PRIVATE).edit()
            .putFloat("left", tableLeft)
            .putFloat("top", tableTop)
            .putFloat("right", tableRight)
            .putFloat("bottom", tableBottom)
            .apply()
    }

    fun resetHandles() {
        val cx = (tableLeft + tableRight) * 0.5f
        val cy = (tableTop + tableBottom) * 0.5f
        ballRadius = ((tableBottom - tableTop) * 0.036f).coerceIn(12f, 24f)
        cuePos = Vec2(tableLeft + (tableRight - tableLeft) * 0.28f, cy)
        objectBallPos = Vec2(cx + (tableRight - tableLeft) * 0.16f, cy - (tableBottom - tableTop) * 0.12f)
        aimHandle = objectBallPos
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isLocked) return false
        val pt = Vec2(event.x, event.y)
        val hitRadius = 56f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeDrag = when {
                    isCalibrating && pt.distanceTo(Vec2(tableLeft, tableTop)) < hitRadius -> DragTarget.TOP_LEFT
                    isCalibrating && pt.distanceTo(Vec2(tableRight, tableBottom)) < hitRadius -> DragTarget.BOTTOM_RIGHT
                    pt.distanceTo(aimHandle) < hitRadius -> DragTarget.AIM
                    pt.distanceTo(cuePos) < hitRadius -> DragTarget.CUE
                    useObjectBall && pt.distanceTo(objectBallPos) < hitRadius -> DragTarget.OBJECT_BALL
                    else -> DragTarget.NONE
                }
                return activeDrag != DragTarget.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                when (activeDrag) {
                    DragTarget.CUE -> {
                        cuePos = Vec2(
                            pt.x.coerceIn(tableLeft + ballRadius, tableRight - ballRadius),
                            pt.y.coerceIn(tableTop + ballRadius, tableBottom - ballRadius)
                        )
                    }
                    DragTarget.AIM -> {
                        aimHandle = pt
                    }
                    DragTarget.OBJECT_BALL -> {
                        objectBallPos = Vec2(
                            pt.x.coerceIn(tableLeft + ballRadius, tableRight - ballRadius),
                            pt.y.coerceIn(tableTop + ballRadius, tableBottom - ballRadius)
                        )
                    }
                    DragTarget.TOP_LEFT -> {
                        tableLeft = pt.x.coerceIn(20f, tableRight - 140f)
                        tableTop = pt.y.coerceIn(20f, tableBottom - 100f)
                        ballRadius = ((tableBottom - tableTop) * 0.036f).coerceIn(12f, 24f)
                    }
                    DragTarget.BOTTOM_RIGHT -> {
                        tableRight = pt.x.coerceIn(tableLeft + 140f, width - 20f)
                        tableBottom = pt.y.coerceIn(tableTop + 100f, height - 20f)
                        ballRadius = ((tableBottom - tableTop) * 0.036f).coerceIn(12f, 24f)
                    }
                    DragTarget.NONE -> return false
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (activeDrag == DragTarget.TOP_LEFT || activeDrag == DragTarget.BOTTOM_RIGHT) {
                    saveCalibration()
                }
                activeDrag = DragTarget.NONE
                return true
            }
        }
        return false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bounds = TableBounds(tableLeft, tableTop, tableRight, tableBottom, ballRadius)

        // Draw table boundary frame when unlocked or calibrating
        if (!isLocked || isCalibrating) {
            frameRect.set(tableLeft, tableTop, tableRight, tableBottom)
            canvas.drawRect(frameRect, framePaint)
        }

        val aimDir = (aimHandle - cuePos).normalized()
        val objectBalls = if (useObjectBall) listOf(objectBallPos) else emptyList()
        val result = PoolGeometry.computeAim(
            cuePos = cuePos,
            aimDirRaw = aimDir,
            objectBalls = objectBalls,
            bounds = bounds,
            config = aimConfig
        )

        AimRenderer.drawAimResult(canvas, result, bounds, alpha = if (isLocked) 210 else 245)

        // Draw interactive handles only when unlocked
        if (!isLocked) {
            // Cue ball handle
            handleFillPaint.color = Color.argb(210, 255, 255, 255)
            canvas.drawCircle(cuePos.x, cuePos.y, 18f, handleFillPaint)
            canvas.drawCircle(cuePos.x, cuePos.y, 18f, handleRingPaint)
            canvas.drawText("CUE", cuePos.x, cuePos.y - 24f, labelPaint)

            // Object ball handle
            if (useObjectBall) {
                handleFillPaint.color = Color.argb(210, 56, 189, 248)
                canvas.drawCircle(objectBallPos.x, objectBallPos.y, 18f, handleFillPaint)
                canvas.drawCircle(objectBallPos.x, objectBallPos.y, 18f, handleRingPaint)
                canvas.drawText("OBJ", objectBallPos.x, objectBallPos.y - 24f, labelPaint)
            }

            // Aim direction handle
            handleFillPaint.color = Color.argb(220, 245, 185, 66)
            canvas.drawCircle(aimHandle.x, aimHandle.y, 14f, handleFillPaint)
            canvas.drawCircle(aimHandle.x, aimHandle.y, 14f, handleRingPaint)

            // Calibration corner handles
            if (isCalibrating) {
                handleFillPaint.color = Color.argb(230, 46, 204, 113)
                canvas.drawCircle(tableLeft, tableTop, 20f, handleFillPaint)
                canvas.drawCircle(tableLeft, tableTop, 20f, handleRingPaint)
                canvas.drawCircle(tableRight, tableBottom, 20f, handleFillPaint)
                canvas.drawCircle(tableRight, tableBottom, 20f, handleRingPaint)
            }
        }
    }
}
