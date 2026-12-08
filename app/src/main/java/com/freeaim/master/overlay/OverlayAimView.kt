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

    var isLocked = true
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
    private var hasSavedBounds = false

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

    // Live auto-detected state with temporal stability filtering
    private var detectedBounds: TableBounds? = null
    private var detectedCue: Vec2? = null
    private var pendingCue: Vec2? = null
    private var pendingCueStreak = 0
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
        color = Color.argb(180, 46, 204, 113)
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
        hasSavedBounds = prefs.contains("left_v2_$suffix")
        if (hasSavedBounds) {
            tableLeft = prefs.getFloat("left_v2_$suffix", w * 0.12f).coerceIn(20f, w - 120f)
            tableTop = prefs.getFloat("top_v2_$suffix", h * 0.20f).coerceIn(20f, h - 120f)
            tableRight = prefs.getFloat("right_v2_$suffix", w * 0.88f).coerceIn(tableLeft + 100f, w - 20f)
            tableBottom = prefs.getFloat("bottom_v2_$suffix", h * 0.80f).coerceIn(tableTop + 100f, h - 20f)
        } else {
            if (w > h) {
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
        hasSavedBounds = true
        useManualBoundsInAuto = true
        context.getSharedPreferences("freeaim_overlay", Context.MODE_PRIVATE).edit()
            .putFloat("left_v2_$suffix", tableLeft)
            .putFloat("top_v2_$suffix", tableTop)
            .putFloat("right_v2_$suffix", tableRight)
            .putFloat("bottom_v2_$suffix", tableBottom)
            .apply()
    }

    fun hasSavedOrManualBounds(): Boolean = useManualBoundsInAuto || hasSavedBounds

    fun clearSavedBoundsAndReset() {
        val suffix = orientationSuffix(width.coerceAtLeast(1), height.coerceAtLeast(1))
        context.getSharedPreferences("freeaim_overlay", Context.MODE_PRIVATE).edit()
            .remove("left_v2_$suffix")
            .remove("top_v2_$suffix")
            .remove("right_v2_$suffix")
            .remove("bottom_v2_$suffix")
            .apply()
        hasSavedBounds = false
        useManualBoundsInAuto = false
        loadCalibrationOrDefault(width.coerceAtLeast(320), height.coerceAtLeast(240))
    }

    fun getCurrentBounds(): TableBounds = TableBounds(tableLeft, tableTop, tableRight, tableBottom, ballRadius)

    fun resetHandles() {
        val cx = (tableLeft + tableRight) * 0.5f
        val cy = (tableTop + tableBottom) * 0.5f
        ballRadius = ((tableBottom - tableTop) * 0.0285f).coerceIn(10f, 22f)
        cuePos = Vec2(tableLeft + (tableRight - tableLeft) * 0.28f, cy)
        objectBallPos = Vec2(cx + (tableRight - tableLeft) * 0.16f, cy - (tableBottom - tableTop) * 0.12f)
        aimHandle = objectBallPos
        detectedBounds = null
        detectedCue = null
        pendingCue = null
        pendingCueStreak = 0
        detectedObjects = emptyList()
        detectedDir = null
        invalidate()
    }

    fun updateFromScreenDetection(
        bounds: TableBounds,
        cue: Vec2?,
        objects: List<Vec2>,
        dir: Vec2?,
        confidence: Float
    ) {
        var changed = false

        if (!hasSavedOrManualBounds()) {
            val prevB = detectedBounds
            detectedBounds = if (prevB != null && abs(prevB.left - bounds.left) < 40f && abs(prevB.top - bounds.top) < 40f) {
                TableBounds(
                    left = prevB.left * 0.7f + bounds.left * 0.3f,
                    top = prevB.top * 0.7f + bounds.top * 0.3f,
                    right = prevB.right * 0.7f + bounds.right * 0.3f,
                    bottom = prevB.bottom * 0.7f + bounds.bottom * 0.3f,
                    ballRadius = prevB.ballRadius * 0.7f + bounds.ballRadius * 0.3f
                )
            } else {
                bounds
            }
        } else {
            detectedBounds = getCurrentBounds()
        }

        if (cue != null && confidence >= 0.5f) {
            val cur = detectedCue
            if (cur == null || cur.distanceTo(cue) < bounds.ballRadius * 2.5f) {
                val smoothed = cur?.let {
                    if (it.distanceTo(cue) > 1.2f) {
                        changed = true
                        Vec2(it.x * 0.55f + cue.x * 0.45f, it.y * 0.55f + cue.y * 0.45f)
                    } else it
                } ?: run {
                    changed = true
                    cue
                }
                detectedCue = smoothed
                pendingCue = null
                pendingCueStreak = 0
            } else {
                // Require 2 consecutive consistent detections before jumping far
                val pend = pendingCue
                if (pend != null && pend.distanceTo(cue) < bounds.ballRadius * 2.0f) {
                    pendingCueStreak++
                    if (pendingCueStreak >= 2) {
                        detectedCue = cue
                        pendingCue = null
                        pendingCueStreak = 0
                        changed = true
                    }
                } else {
                    pendingCue = cue
                    pendingCueStreak = 1
                }
            }
        }

        if (objects.isNotEmpty()) {
            detectedObjects = objects
        }

        if (dir != null && confidence >= 0.5f) {
            val prevDir = detectedDir
            val nextDir = if (prevDir != null && prevDir.dot(dir) > 0.994f) {
                Vec2(prevDir.x * 0.55f + dir.x * 0.45f, prevDir.y * 0.55f + dir.y * 0.45f).normalized()
            } else {
                dir
            }
            if (prevDir == null || prevDir.dot(nextDir) < 0.99996f) {
                changed = true
            }
            detectedDir = nextDir
            lastValidDetectionMs = System.currentTimeMillis()
        } else if (System.currentTimeMillis() - lastValidDetectionMs > 750L && detectedDir != null) {
            detectedDir = null
            changed = true
        }

        if (changed) invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isLocked) return false
        val pt = Vec2(event.x, event.y)
        val hitRadius = 60f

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
                        ballRadius = ((tableBottom - tableTop) * 0.0285f).coerceIn(10f, 22f)
                    }
                    DragTarget.BOTTOM_RIGHT -> {
                        tableRight = pt.x.coerceIn(tableLeft + 140f, width - 20f)
                        tableBottom = pt.y.coerceIn(tableTop + 100f, height - 20f)
                        ballRadius = ((tableBottom - tableTop) * 0.0285f).coerceIn(10f, 22f)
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
            val activeBounds = if (hasSavedOrManualBounds()) getCurrentBounds() else (detectedBounds ?: getCurrentBounds())
            if (isCalibrating) {
                frameRect.set(tableLeft, tableTop, tableRight, tableBottom)
                canvas.drawRect(frameRect, framePaint)
                handleFillPaint.color = Color.argb(230, 46, 204, 113)
                canvas.drawCircle(tableLeft, tableTop, 20f, handleFillPaint)
                canvas.drawCircle(tableLeft, tableTop, 20f, handleRingPaint)
                canvas.drawCircle(tableRight, tableBottom, 20f, handleFillPaint)
                canvas.drawCircle(tableRight, tableBottom, 20f, handleRingPaint)
            } else {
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
            if (cue != null && dir != null && ageMs < 900L) {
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
