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
import kotlin.math.abs

class OverlayAimView(context: Context) : View(context) {

    var aimConfig = AimConfig(autoExtend = true, showThreeLines = true, maxBounces = 3)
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

    var isAutoDetecting = false
        set(value) {
            field = value
            invalidate()
        }

    var useManualBoundsInAuto = false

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

    // Live auto-detected state (when MediaProjection is active)
    private var detectedBounds: TableBounds? = null
    private var detectedCue: Vec2? = null
    private var detectedObjects: List<Vec2> = emptyList()
    private var detectedDir: Vec2? = null
    private var lastValidDetectionMs = 0L

    private enum class DragTarget {
        NONE, CUE, AIM, OBJECT_BALL, TOP_LEFT, BOTTOM_RIGHT
    }

    private var activeDrag = DragTarget.NONE
    private var lastW = 0
    private var lastH = 0

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 46, 204, 113)
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }

    private val autoStatusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 34, 211, 238)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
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
        if (w > 0 && h > 0 && (w != lastW || h != lastH)) {
            lastW = w
            lastH = h
            loadCalibrationOrDefault(w, h)
        }
    }

    private fun orientationSuffix(w: Int, h: Int): String = if (w > h) "land" else "port"

    private fun loadCalibrationOrDefault(w: Int, h: Int) {
        val suffix = orientationSuffix(w, h)
        val prefs = context.getSharedPreferences("freeaim_overlay", Context.MODE_PRIVATE)
        if (prefs.contains("left_$suffix")) {
            tableLeft = prefs.getFloat("left_$suffix", w * 0.12f).coerceIn(20f, w - 120f)
            tableTop = prefs.getFloat("top_$suffix", h * 0.20f).coerceIn(20f, h - 120f)
            tableRight = prefs.getFloat("right_$suffix", w * 0.88f).coerceIn(tableLeft + 100f, w - 20f)
            tableBottom = prefs.getFloat("bottom_$suffix", h * 0.80f).coerceIn(tableTop + 100f, h - 20f)
        } else {
            if (w > h) {
                // Typical landscape 8 Ball Pool layout
                tableLeft = w * 0.11f
                tableRight = w * 0.89f
                tableTop = h * 0.14f
                tableBottom = h * 0.88f
            } else {
                tableLeft = w * 0.08f
                tableRight = w * 0.92f
                tableTop = h * 0.25f
                tableBottom = h * 0.72f
            }
        }
        resetHandles()
    }

    private fun saveCalibration() {
        val suffix = orientationSuffix(width, height)
        context.getSharedPreferences("freeaim_overlay", Context.MODE_PRIVATE).edit()
            .putFloat("left_$suffix", tableLeft)
            .putFloat("top_$suffix", tableTop)
            .putFloat("right_$suffix", tableRight)
            .putFloat("bottom_$suffix", tableBottom)
            .apply()
    }

    fun getCurrentBounds(): TableBounds = TableBounds(tableLeft, tableTop, tableRight, tableBottom, ballRadius)

    fun resetHandles() {
        val cx = (tableLeft + tableRight) * 0.5f
        val cy = (tableTop + tableBottom) * 0.5f
        ballRadius = ((tableBottom - tableTop) * 0.036f).coerceIn(10f, 24f)
        cuePos = Vec2(tableLeft + (tableRight - tableLeft) * 0.28f, cy)
        objectBallPos = Vec2(cx + (tableRight - tableLeft) * 0.16f, cy - (tableBottom - tableTop) * 0.12f)
        aimHandle = objectBallPos
        detectedBounds = null
        detectedCue = null
        detectedObjects = emptyList()
        detectedDir = null
        invalidate()
    }

    fun updateFromScreenDetection(
        bounds: TableBounds,
        cue: Vec2?,
        objects: List<Vec2>,
        dir: Vec2?
    ) {
        if (!useManualBoundsInAuto) {
            detectedBounds = bounds
        } else {
            detectedBounds = getCurrentBounds()
        }

        if (cue != null) {
            detectedCue = detectedCue?.let { prev ->
                if (prev.distanceTo(cue) < bounds.ballRadius * 0.4f) {
                    Vec2(prev.x * 0.55f + cue.x * 0.45f, prev.y * 0.55f + cue.y * 0.45f)
                } else cue
            } ?: cue
        }

        if (objects.isNotEmpty()) {
            detectedObjects = objects
        }

        if (dir != null) {
            val prevDir = detectedDir
            detectedDir = if (prevDir != null && abs(prevDir.dot(dir)) > 0.998f) {
                Vec2(prevDir.x * 0.5f + dir.x * 0.5f, prevDir.y * 0.5f + dir.y * 0.5f).normalized()
            } else {
                dir
            }
            lastValidDetectionMs = System.currentTimeMillis()
        }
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
                    !isAutoDetecting && pt.distanceTo(aimHandle) < hitRadius -> DragTarget.AIM
                    !isAutoDetecting && pt.distanceTo(cuePos) < hitRadius -> DragTarget.CUE
                    !isAutoDetecting && useObjectBall && pt.distanceTo(objectBallPos) < hitRadius -> DragTarget.OBJECT_BALL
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
                    DragTarget.AIM -> aimHandle = pt
                    DragTarget.OBJECT_BALL -> {
                        objectBallPos = Vec2(
                            pt.x.coerceIn(tableLeft + ballRadius, tableRight - ballRadius),
                            pt.y.coerceIn(tableTop + ballRadius, tableBottom - ballRadius)
                        )
                    }
                    DragTarget.TOP_LEFT -> {
                        tableLeft = pt.x.coerceIn(20f, tableRight - 140f)
                        tableTop = pt.y.coerceIn(20f, tableBottom - 100f)
                        ballRadius = ((tableBottom - tableTop) * 0.036f).coerceIn(10f, 24f)
                    }
                    DragTarget.BOTTOM_RIGHT -> {
                        tableRight = pt.x.coerceIn(tableLeft + 140f, width - 20f)
                        tableBottom = pt.y.coerceIn(tableTop + 100f, height - 20f)
                        ballRadius = ((tableBottom - tableTop) * 0.036f).coerceIn(10f, 24f)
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

        if (isAutoDetecting) {
            val activeBounds = if (useManualBoundsInAuto) getCurrentBounds() else (detectedBounds ?: getCurrentBounds())
            if (isCalibrating) {
                frameRect.set(tableLeft, tableTop, tableRight, tableBottom)
                canvas.drawRect(frameRect, framePaint)
                handleFillPaint.color = Color.argb(230, 46, 204, 113)
                canvas.drawCircle(tableLeft, tableTop, 20f, handleFillPaint)
                canvas.drawCircle(tableLeft, tableTop, 20f, handleRingPaint)
                canvas.drawCircle(tableRight, tableBottom, 20f, handleFillPaint)
                canvas.drawCircle(tableRight, tableBottom, 20f, handleRingPaint)
            } else {
                // Draw faint cyan corner brackets around auto-detected table
                val len = 24f
                val l = activeBounds.left
                val t = activeBounds.top
                val r = activeBounds.right
                val b = activeBounds.bottom
                canvas.drawLine(l, t, l + len, t, autoStatusPaint)
                canvas.drawLine(l, t, l, t + len, autoStatusPaint)
                canvas.drawLine(r, t, r - len, t, autoStatusPaint)
                canvas.drawLine(r, t, r, t + len, autoStatusPaint)
                canvas.drawLine(l, b, l + len, b, autoStatusPaint)
                canvas.drawLine(l, b, l, b - len, autoStatusPaint)
                canvas.drawLine(r, b, r - len, b, autoStatusPaint)
                canvas.drawLine(r, b, r, b - len, autoStatusPaint)
            }

            val cue = detectedCue
            val dir = detectedDir
            val ageMs = System.currentTimeMillis() - lastValidDetectionMs
            if (cue != null && dir != null && ageMs < 1500L) {
                val result = PoolGeometry.computeAim(
                    cuePos = cue,
                    aimDirRaw = dir,
                    objectBalls = detectedObjects,
                    bounds = activeBounds,
                    config = aimConfig
                )
                AimRenderer.drawAimResult(canvas, result, activeBounds, alpha = 225, avoidPureWhite = true)
                canvas.drawCircle(cue.x, cue.y, activeBounds.ballRadius * 1.08f, autoStatusPaint)
            }
            return
        }

        // Manual overlay mode
        val bounds = getCurrentBounds()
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

        AimRenderer.drawAimResult(canvas, result, bounds, alpha = if (isLocked) 210 else 245, avoidPureWhite = false)

        if (!isLocked) {
            handleFillPaint.color = Color.argb(210, 255, 255, 255)
            canvas.drawCircle(cuePos.x, cuePos.y, 18f, handleFillPaint)
            canvas.drawCircle(cuePos.x, cuePos.y, 18f, handleRingPaint)
            canvas.drawText("CUE", cuePos.x, cuePos.y - 24f, labelPaint)

            if (useObjectBall) {
                handleFillPaint.color = Color.argb(210, 56, 189, 248)
                canvas.drawCircle(objectBallPos.x, objectBallPos.y, 18f, handleFillPaint)
                canvas.drawCircle(objectBallPos.x, objectBallPos.y, 18f, handleRingPaint)
                canvas.drawText("OBJ", objectBallPos.x, objectBallPos.y - 24f, labelPaint)
            }

            handleFillPaint.color = Color.argb(220, 245, 185, 66)
            canvas.drawCircle(aimHandle.x, aimHandle.y, 14f, handleFillPaint)
            canvas.drawCircle(aimHandle.x, aimHandle.y, 14f, handleRingPaint)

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
