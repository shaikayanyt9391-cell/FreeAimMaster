package com.freeaim.master.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.freeaim.master.geometry.AimConfig
import com.freeaim.master.geometry.AimRenderer
import com.freeaim.master.geometry.PoolGeometry
import com.freeaim.master.geometry.TableBounds
import com.freeaim.master.geometry.Vec2

/**
 * Live preview card on the home screen demonstrating 1-line, 3-line, and bank/kick guidelines.
 */
class AimPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var aimConfig = AimConfig(autoExtend = true, showThreeLines = true, maxBounces = 2)
        set(value) {
            field = value
            invalidate()
        }

    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A1812") }
    private val feltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8B1E13") }
    private val pocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0D10") }
    private val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val railRect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 20f || h <= 20f) return

        val pad = 18f
        val bounds = TableBounds(pad, pad, w - pad, h - pad, (h * 0.055f).coerceIn(8f, 14f))
        railRect.set(0f, 0f, w, h)
        rect.set(bounds.left, bounds.top, bounds.right, bounds.bottom)

        canvas.drawRoundRect(railRect, 18f, 18f, railPaint)
        canvas.drawRect(rect, feltPaint)

        for (p in PoolGeometry.getPocketPositions(bounds)) {
            canvas.drawCircle(p.x, p.y, bounds.ballRadius * 1.5f, pocketPaint)
        }

        val cuePos = Vec2(bounds.left + bounds.width * 0.25f, bounds.top + bounds.height * 0.58f)
        val objBall = Vec2(bounds.left + bounds.width * 0.62f, bounds.top + bounds.height * 0.36f)
        val aimDir = (objBall - cuePos + Vec2(0f, bounds.ballRadius * 0.65f)).normalized()

        val result = PoolGeometry.computeAim(
            cuePos = cuePos,
            aimDirRaw = aimDir,
            objectBalls = listOf(objBall),
            bounds = bounds,
            config = aimConfig
        )
        AimRenderer.drawAimResult(canvas, result, bounds)

        // Draw cue ball & object ball
        ballPaint.color = Color.WHITE
        canvas.drawCircle(cuePos.x, cuePos.y, bounds.ballRadius, ballPaint)

        ballPaint.color = Color.parseColor("#FACC15")
        canvas.drawCircle(objBall.x, objBall.y, bounds.ballRadius, ballPaint)
    }
}
