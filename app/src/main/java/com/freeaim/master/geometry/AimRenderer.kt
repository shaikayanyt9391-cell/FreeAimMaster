package com.freeaim.master.geometry

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint

/**
 * Shared Canvas renderer for aiming guidelines (1-line, 3-line, ghost ball,
 * multi-bounce bank/kick paths, and glowing target/scratch pocket rings).
 */
object AimRenderer {

    private val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 4.2f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val kickBouncePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F5B942") // Gold for pre-impact kick-shot bounces
        strokeWidth = 3.5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private val objectBallLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D4ED8") // Bold electric blue for object-ball bank path (reel style)
        strokeWidth = 5.0f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val objectBallCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8") // Crisp inner cyan highlight for visibility on dark & light felts
        strokeWidth = 2.0f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val deflectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE // Crisp white cue-ball post-impact bounce path (reel style)
        strokeWidth = 3.4f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val ghostCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2.8f
        style = Paint.Style.STROKE
    }

    private val ghostFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(50, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val pocketSuccessGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22C55E")
        strokeWidth = 6.5f
        style = Paint.Style.STROKE
    }

    private val pocketSuccessCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A3E635")
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }

    private val pocketScratchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EF4444")
        strokeWidth = 5.5f
        style = Paint.Style.STROKE
    }

    fun drawAimResult(
        canvas: Canvas,
        result: AimResult,
        bounds: TableBounds,
        alpha: Int = 240,
        avoidPureWhite: Boolean = false
    ) {
        val ballRadius = bounds.ballRadius
        primaryPaint.color = if (avoidPureWhite) Color.parseColor("#22D3EE") else Color.WHITE
        deflectionPaint.color = if (avoidPureWhite) Color.parseColor("#FACC15") else Color.WHITE
        ghostCirclePaint.color = if (avoidPureWhite) Color.parseColor("#FACC15") else Color.WHITE
        ghostFillPaint.color = if (avoidPureWhite) Color.argb(40, 250, 204, 21) else Color.argb(50, 255, 255, 255)

        primaryPaint.alpha = alpha
        kickBouncePaint.alpha = (alpha * 0.92f).toInt()
        objectBallLinePaint.alpha = alpha
        objectBallCorePaint.alpha = (alpha * 0.85f).toInt()
        deflectionPaint.alpha = (alpha * 0.95f).toInt()
        ghostCirclePaint.alpha = alpha
        ghostFillPaint.alpha = (alpha * 0.22f).toInt()

        // 1. Primary cue-ball ray & pre-impact kick-shot bounces
        for (seg in result.primarySegments) {
            val paint = if (seg.bounceIndex == 0) primaryPaint else kickBouncePaint
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, paint)
            if (seg.bounceIndex > 0) {
                canvas.drawCircle(seg.start.x, seg.start.y, 4.5f, kickBouncePaint)
            }
        }

        // 2. Object-ball target path & multi-bounce bank shots (electric blue + cyan core)
        for (seg in result.objectBallSegments) {
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, objectBallLinePaint)
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, objectBallCorePaint)
            if (seg.bounceIndex > 0) {
                canvas.drawCircle(seg.start.x, seg.start.y, 5.0f, objectBallCorePaint)
            }
        }

        // 3. Cue-ball post-impact deflection & cushion bounce path (white)
        for (seg in result.cueDeflectionSegments) {
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, deflectionPaint)
            if (seg.bounceIndex > 0) {
                canvas.drawCircle(seg.start.x, seg.start.y, 4.0f, deflectionPaint)
            }
        }

        // 4. Ghost ball contact ring
        result.ghostBallCenter?.let { ghost ->
            canvas.drawCircle(ghost.x, ghost.y, ballRadius, ghostFillPaint)
            canvas.drawCircle(ghost.x, ghost.y, ballRadius, ghostCirclePaint)
            canvas.drawCircle(ghost.x, ghost.y, 3.5f, primaryPaint)
        }

        // 5. Glowing pocket rings (green/lime for object-ball pocket, red for cue scratch warning)
        val pockets = PoolGeometry.getPocketPositions(bounds)
        val ringRadius = ballRadius * 1.75f
        result.pocketedObjectPocketIndex?.let { idx ->
            pockets.getOrNull(idx)?.let { p ->
                pocketSuccessGlowPaint.alpha = (alpha * 0.7f).toInt()
                pocketSuccessCorePaint.alpha = alpha
                canvas.drawCircle(p.x, p.y, ringRadius, pocketSuccessGlowPaint)
                canvas.drawCircle(p.x, p.y, ringRadius * 0.9f, pocketSuccessCorePaint)
            }
        }
        result.scratchCuePocketIndex?.let { idx ->
            pockets.getOrNull(idx)?.let { p ->
                pocketScratchPaint.alpha = alpha
                canvas.drawCircle(p.x, p.y, ringRadius * 1.05f, pocketScratchPaint)
            }
        }
    }
}
