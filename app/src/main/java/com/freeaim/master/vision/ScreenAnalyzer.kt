package com.freeaim.master.vision

import com.freeaim.master.geometry.TableBounds
import com.freeaim.master.geometry.Vec2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class ScreenDetectionResult(
    val bounds: TableBounds,
    val cueBall: Vec2?,
    val objectBalls: List<Vec2>,
    val aimDir: Vec2?,
    val confidence: Float
)

/**
 * Pure-Kotlin screen-pixel analyzer tuned for real 8 Ball Pool tables:
 * - Detects felt color & rectangular inner cushion bounds (ballRadius ~ 0.0285 * shortSide)
 * - Detects white cue-ball candidates & resolves striped-ball ambiguity using aiming-ray + cue-stick support
 * - Detects anti-aliased semi-transparent white aiming lines blended with any felt color
 * - Detects up to 15 object balls inside the table
 */
object ScreenAnalyzer {

    fun analyzeFrame(
        pixels: IntArray,
        w: Int,
        h: Int,
        manualBounds: TableBounds? = null
    ): ScreenDetectionResult? {
        if (w < 64 || h < 64 || pixels.size < w * h) return null

        val feltInfo = detectFeltColor(pixels, w, h) ?: return null
        val (feltR, feltG, feltB) = feltInfo

        val bounds = manualBounds ?: detectTableBounds(pixels, w, h, feltR, feltG, feltB) ?: return null
        val r = bounds.ballRadius
        if (r < 3f) return null

        val cueCandidates = detectCueBallCandidates(pixels, w, h, bounds)
        var bestCue: Vec2? = cueCandidates.firstOrNull()
        var bestDir: Vec2? = null
        var bestAimScore = 0f

        // Disambiguate cue ball vs striped balls using active white aiming line + back cue-stick support
        for (cand in cueCandidates.take(3)) {
            val res = detectAimDirectionWithScore(pixels, w, h, bounds, cand, emptyList(), feltR, feltG, feltB)
            if (res != null && res.second > bestAimScore) {
                bestAimScore = res.second
                bestCue = cand
                bestDir = res.first
            }
        }

        val objectBalls = detectObjectBalls(pixels, w, h, bounds, feltR, feltG, feltB, bestCue)

        // Re-refine aiming direction while excluding detected object ball disks
        if (bestCue != null) {
            val refined = detectAimDirectionWithScore(pixels, w, h, bounds, bestCue, objectBalls, feltR, feltG, feltB)
            if (refined != null) {
                bestDir = refined.first
            }
        }

        val confidence = when {
            bestCue != null && bestDir != null -> 1.0f
            bestCue != null -> 0.6f
            else -> 0.2f
        }

        return ScreenDetectionResult(
            bounds = bounds,
            cueBall = bestCue,
            objectBalls = objectBalls,
            aimDir = bestDir,
            confidence = confidence
        )
    }

    private fun detectFeltColor(pixels: IntArray, w: Int, h: Int): Triple<Int, Int, Int>? {
        val bins = IntArray(4096)
        val sumR = IntArray(4096)
        val sumG = IntArray(4096)
        val sumB = IntArray(4096)

        val xStart = (w * 0.15f).toInt()
        val xEnd = (w * 0.85f).toInt()
        val yStart = (h * 0.15f).toInt()
        val yEnd = (h * 0.85f).toInt()

        for (y in yStart until yEnd step 2) {
            val rowOffset = y * w
            for (x in xStart until xEnd step 2) {
                val c = pixels[rowOffset + x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                if (maxC < 35 || (minC > 195 && maxC - minC < 35)) continue
                if (maxC - minC < 18) continue

                val key = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
                bins[key]++
                sumR[key] += r
                sumG[key] += g
                sumB[key] += b
            }
        }

        var bestKey = -1
        var bestCount = 0
        for (i in bins.indices) {
            if (bins[i] > bestCount) {
                bestCount = bins[i]
                bestKey = i
            }
        }

        if (bestKey < 0 || bestCount < 40) return null
        return Triple(
            sumR[bestKey] / bestCount,
            sumG[bestKey] / bestCount,
            sumB[bestKey] / bestCount
        )
    }

    private fun isFelt(c: Int, fR: Int, fG: Int, fB: Int): Boolean {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        return abs(r - fR) + abs(g - fG) + abs(b - fB) < 82
    }

    private fun detectTableBounds(
        pixels: IntArray,
        w: Int,
        h: Int,
        fR: Int,
        fG: Int,
        fB: Int
    ): TableBounds? {
        val rowFelt = IntArray(h)
        val colFelt = IntArray(w)

        for (y in 0 until h step 2) {
            val rowOffset = y * w
            for (x in 0 until w step 2) {
                if (isFelt(pixels[rowOffset + x], fR, fG, fB)) {
                    rowFelt[y]++
                    colFelt[x]++
                }
            }
        }

        val maxRowCount = rowFelt.maxOrNull() ?: return null
        val maxColCount = colFelt.maxOrNull() ?: return null
        if (maxRowCount < w * 0.12f || maxColCount < h * 0.10f) return null

        val rowThresh = (maxRowCount * 0.48f).toInt()
        val colThresh = (maxColCount * 0.48f).toInt()

        var top = -1
        var bottom = -1
        for (y in 0 until h step 2) {
            if (rowFelt[y] >= rowThresh) {
                if (top < 0) top = y
                bottom = y
            }
        }

        var left = -1
        var right = -1
        for (x in 0 until w step 2) {
            if (colFelt[x] >= colThresh) {
                if (left < 0) left = x
                right = x
            }
        }

        if (top < 0 || left < 0) return null
        val tw = (right - left).toFloat()
        val th = (bottom - top).toFloat()
        if (tw < w * 0.35f || th < h * 0.25f) return null

        // Real 8 Ball Pool ball radius is ~2.85% of the table's short side
        val shortSide = min(tw, th)
        val ballRadius = (shortSide * 0.0285f).coerceIn(4f, 22f)
        return TableBounds(
            left = left.toFloat(),
            top = top.toFloat(),
            right = right.toFloat(),
            bottom = bottom.toFloat(),
            ballRadius = ballRadius
        )
    }

    private fun isPureWhite(c: Int): Boolean {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        val minC = min(r, min(g, b))
        val maxC = max(r, max(g, b))
        return minC >= 195 && (maxC - minC) <= 42
    }

    /**
     * Detects both solid white pixels and GPU-blended semi-transparent white aiming-line
     * pixels over colored felt, while rejecting our cyan/blue/gold/green overlay colors
     * (whose RGB sums stay <= 483 < 510).
     */
    private fun isAimLineWhite(c: Int, fR: Int, fG: Int, fB: Int): Boolean {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        val sum = r + g + b
        if (sum < 510) return false
        val feltSum = fR + fG + fB
        if (sum < feltSum + 75) return false

        val distWhite = (255 - r) + (255 - g) + (255 - b)
        val feltDistWhite = (255 - fR) + (255 - fG) + (255 - fB)
        return distWhite < feltDistWhite * 0.68f || isPureWhite(c)
    }

    private fun detectCueBallCandidates(
        pixels: IntArray,
        w: Int,
        h: Int,
        bounds: TableBounds
    ): List<Vec2> {
        val r = bounds.ballRadius
        val xMin = (bounds.innerLeft + 2).toInt().coerceIn(2, w - 3)
        val xMax = (bounds.innerRight - 2).toInt().coerceIn(2, w - 3)
        val yMin = (bounds.innerTop + 2).toInt().coerceIn(2, h - 3)
        val yMax = (bounds.innerBottom - 2).toInt().coerceIn(2, h - 3)

        val innerR = max(2, (r * 0.72f).roundToInt())
        val outerR = max(innerR + 2, (r * 1.38f).roundToInt())
        val stride = max(2, (r * 0.30f).roundToInt())
        val minSepSq = (r * 1.85f) * (r * 1.85f)

        data class WhiteCand(val pos: Vec2, val score: Float)
        val cands = mutableListOf<WhiteCand>()

        for (cy in yMin..yMax step stride) {
            for (cx in xMin..xMax step stride) {
                if (!isPureWhite(pixels[cy * w + cx])) continue

                var innerWhite = 0
                var innerTotal = 0
                for (dy in -innerR..innerR) {
                    val py = cy + dy
                    if (py !in 0 until h) continue
                    for (dx in -innerR..innerR) {
                        val px = cx + dx
                        if (px !in 0 until w) continue
                        if (dx * dx + dy * dy <= innerR * innerR) {
                            innerTotal++
                            if (isPureWhite(pixels[py * w + px])) innerWhite++
                        }
                    }
                }
                if (innerTotal == 0) continue
                val fillRatio = innerWhite.toFloat() / innerTotal
                if (fillRatio < 0.52f) continue

                var outerWhite = 0
                var outerTotal = 0
                for (a in 0 until 12) {
                    val ang = a * (Math.PI * 2.0 / 12.0)
                    val px = (cx + cos(ang) * outerR).roundToInt()
                    val py = (cy + sin(ang) * outerR).roundToInt()
                    if (px in 0 until w && py in 0 until h) {
                        outerTotal++
                        if (isPureWhite(pixels[py * w + px])) outerWhite++
                    }
                }

                val outerRatio = if (outerTotal > 0) outerWhite.toFloat() / outerTotal else 0f
                if (outerRatio < 0.45f) {
                    val score = fillRatio - outerRatio * 0.65f
                    cands.add(WhiteCand(Vec2(cx.toFloat(), cy.toFloat()), score))
                }
            }
        }

        cands.sortByDescending { it.score }
        val refined = mutableListOf<Vec2>()
        val refR = max(2, (r * 0.92f).roundToInt())

        for (cand in cands) {
            val overlaps = refined.any { existing ->
                val dx = existing.x - cand.pos.x
                val dy = existing.y - cand.pos.y
                dx * dx + dy * dy < minSepSq
            }
            if (overlaps) continue

            var sumX = 0f
            var sumY = 0f
            var count = 0
            val bx = cand.pos.x.roundToInt()
            val by = cand.pos.y.roundToInt()
            for (dy in -refR..refR) {
                val py = by + dy
                if (py !in 0 until h) continue
                for (dx in -refR..refR) {
                    val px = bx + dx
                    if (px !in 0 until w) continue
                    if (dx * dx + dy * dy <= refR * refR && isPureWhite(pixels[py * w + px])) {
                        sumX += px
                        sumY += py
                        count++
                    }
                }
            }
            refined.add(if (count > 0) Vec2(sumX / count, sumY / count) else cand.pos)
            if (refined.size >= 4) break
        }
        return refined
    }

    private fun detectObjectBalls(
        pixels: IntArray,
        w: Int,
        h: Int,
        bounds: TableBounds,
        fR: Int,
        fG: Int,
        fB: Int,
        cueBall: Vec2?
    ): List<Vec2> {
        val r = bounds.ballRadius
        val margin = r * 0.95f
        val xMin = (bounds.left + margin).toInt().coerceIn(2, w - 3)
        val xMax = (bounds.right - margin).toInt().coerceIn(2, w - 3)
        val yMin = (bounds.top + margin).toInt().coerceIn(2, h - 3)
        val yMax = (bounds.bottom - margin).toInt().coerceIn(2, h - 3)

        val innerR = max(2, (r * 0.68f).roundToInt())
        val outerR = max(innerR + 2, (r * 1.38f).roundToInt())
        val stride = max(2, (r * 0.35f).roundToInt())
        val minSepSq = (r * 1.85f) * (r * 1.85f)

        data class Candidate(val x: Float, val y: Float, val score: Float)
        val candidates = mutableListOf<Candidate>()

        for (cy in yMin..yMax step stride) {
            for (cx in xMin..xMax step stride) {
                if (cueBall != null) {
                    val dxCue = cx - cueBall.x
                    val dyCue = cy - cueBall.y
                    if (dxCue * dxCue + dyCue * dyCue < minSepSq) continue
                }

                val centerC = pixels[cy * w + cx]
                if (isFelt(centerC, fR, fG, fB)) continue

                var innerNonFelt = 0
                var innerTotal = 0
                for (dy in -innerR..innerR) {
                    val py = cy + dy
                    if (py !in 0 until h) continue
                    for (dx in -innerR..innerR) {
                        val px = cx + dx
                        if (px !in 0 until w) continue
                        if (dx * dx + dy * dy <= innerR * innerR) {
                            innerTotal++
                            if (!isFelt(pixels[py * w + px], fR, fG, fB)) innerNonFelt++
                        }
                    }
                }
                if (innerTotal == 0) continue
                val fillRatio = innerNonFelt.toFloat() / innerTotal
                if (fillRatio < 0.58f) continue

                var outerNonFelt = 0
                var outerTotal = 0
                for (a in 0 until 12) {
                    val ang = a * (Math.PI * 2.0 / 12.0)
                    val px = (cx + cos(ang) * outerR).roundToInt()
                    val py = (cy + sin(ang) * outerR).roundToInt()
                    if (px in 0 until w && py in 0 until h) {
                        outerTotal++
                        if (!isFelt(pixels[py * w + px], fR, fG, fB)) outerNonFelt++
                    }
                }
                val outerRatio = if (outerTotal > 0) outerNonFelt.toFloat() / outerTotal else 0f
                if (outerRatio > 0.45f) continue

                candidates.add(Candidate(cx.toFloat(), cy.toFloat(), fillRatio - outerRatio * 0.6f))
            }
        }

        candidates.sortByDescending { it.score }
        val results = mutableListOf<Vec2>()
        for (cand in candidates) {
            val pos = Vec2(cand.x, cand.y)
            val overlaps = results.any { existing ->
                val dx = existing.x - pos.x
                val dy = existing.y - pos.y
                dx * dx + dy * dy < minSepSq
            }
            if (!overlaps) {
                results.add(pos)
                if (results.size >= 15) break
            }
        }
        return results
    }

    /**
     * Scores candidate aiming angles around [cueBall] by counting both forward aiming-line pixels
     * (including anti-aliased lines blended with felt) and backward cue-stick pixels.
     */
    private fun detectAimDirectionWithScore(
        pixels: IntArray,
        w: Int,
        h: Int,
        bounds: TableBounds,
        cueBall: Vec2,
        objectBalls: List<Vec2>,
        fR: Int,
        fG: Int,
        fB: Int
    ): Pair<Vec2, Float>? {
        val r = bounds.ballRadius
        val rStart = r * 1.45f
        val rEnd = max(r * 9.0f, min(bounds.width, bounds.height) * 0.48f)
        val stepDist = max(1.4f, r * 0.25f)
        val ballExcludeSq = (r * 1.25f) * (r * 1.25f)

        fun scoreAngleDeg(deg: Float): Float {
            val rad = Math.toRadians(deg.toDouble())
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            var forwardHits = 0f
            var d = rStart
            while (d <= rEnd) {
                val px = (cueBall.x + dx * d).roundToInt()
                val py = (cueBall.y + dy * d).roundToInt()
                if (px < bounds.left || px > bounds.right || py < bounds.top || py > bounds.bottom) break
                if (px !in 0 until w || py !in 0 until h) break

                var insideBall = false
                for (ob in objectBalls) {
                    val ox = px - ob.x
                    val oy = py - ob.y
                    if (ox * ox + oy * oy < ballExcludeSq) {
                        insideBall = true
                        break
                    }
                }
                if (insideBall) break

                val c0 = pixels[py * w + px]
                val c1 = if (py + 1 < h) pixels[(py + 1) * w + px] else 0
                val c2 = if (px + 1 < w) pixels[py * w + (px + 1)] else 0
                if (isAimLineWhite(c0, fR, fG, fB) ||
                    isAimLineWhite(c1, fR, fG, fB) ||
                    isAimLineWhite(c2, fR, fG, fB)
                ) {
                    forwardHits += 1f
                }
                d += stepDist
            }

            if (forwardHits < 4f) return forwardHits

            // Bonus for cue stick extending backward opposite to the aim direction
            var stickHits = 0f
            var sd = r * 2.2f
            val stickEnd = r * 7.5f
            while (sd <= stickEnd) {
                val bx = (cueBall.x - dx * sd).roundToInt()
                val by = (cueBall.y - dy * sd).roundToInt()
                if (bx !in 0 until w || by !in 0 until h) break
                val c = pixels[by * w + bx]
                if (!isFelt(c, fR, fG, fB) && !isPureWhite(c)) {
                    stickHits += 0.25f
                }
                sd += stepDist
            }
            return forwardHits + stickHits
        }

        var bestDeg = 0f
        var bestScore = 0f

        for (degInt in 0 until 360 step 2) {
            val s = scoreAngleDeg(degInt.toFloat())
            if (s > bestScore) {
                bestScore = s
                bestDeg = degInt.toFloat()
            }
        }

        if (bestScore < 5f) return null

        var refinedDeg = bestDeg
        var refinedScore = bestScore
        var delta = -2.0f
        while (delta <= 2.0f) {
            val candidateDeg = bestDeg + delta
            val s = scoreAngleDeg(candidateDeg)
            if (s > refinedScore) {
                refinedScore = s
                refinedDeg = candidateDeg
            }
            delta += 0.25f
        }

        val rad = Math.toRadians(refinedDeg.toDouble())
        return Pair(Vec2(cos(rad).toFloat(), sin(rad).toFloat()).normalized(), refinedScore)
    }
}
