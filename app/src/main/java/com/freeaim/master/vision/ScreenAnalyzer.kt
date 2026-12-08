package com.freeaim.master.vision

import com.freeaim.master.geometry.PoolGeometry
import com.freeaim.master.geometry.TableBounds
import com.freeaim.master.geometry.Vec2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class ScreenDetectionResult(
    val bounds: TableBounds,
    val cueBall: Vec2?,
    val objectBalls: List<Vec2>,
    val aimDir: Vec2?,
    val confidence: Float
)

/**
 * Fast real-game screen analyzer tuned for 480..640px downscaled pool frames:
 * - Contiguous-span felt rectangle detection
 * - Normalized RGB chroma watermark & shadow filtering (ignores center logos & bevels)
 * - Hollow ghost-circle rejection so real target balls touching the ghost ring are always hit
 * - Sub-pixel white-line centroid refinement for exact angle lock along in-game guidelines
 */
object ScreenAnalyzer {

    fun analyzeFrame(
        pixels: IntArray,
        w: Int,
        h: Int,
        manualBounds: TableBounds? = null
    ): ScreenDetectionResult? {
        if (w < 64 || h < 64 || pixels.size < w * h) return null

        val feltInfo = detectFeltColor(pixels, w, h, manualBounds) ?: return null
        val (feltR, feltG, feltB) = feltInfo

        val bounds = manualBounds ?: detectTableBounds(pixels, w, h, feltR, feltG, feltB) ?: return null
        val r = bounds.ballRadius
        if (r < 2.5f) return null

        val cueCandidates = detectCueBallCandidates(pixels, w, h, bounds)
        var bestCue: Vec2? = null
        var bestDir: Vec2? = null
        var bestAimScore = 0f

        for (cand in cueCandidates.take(8)) {
            val res = detectAimDirectionWithScore(pixels, w, h, bounds, cand, emptyList(), feltR, feltG, feltB)
            if (res != null && res.second > bestAimScore) {
                bestAimScore = res.second
                bestCue = cand
                bestDir = res.first
            }
        }

        // Only refine & extract balls when an active aiming line/stick was confidently found
        if (bestCue != null && bestDir != null) {
            bestDir = refineAimLineCentroid(pixels, w, h, bounds, bestCue, bestDir, feltR, feltG, feltB)
        }

        val objectBalls = detectObjectBalls(pixels, w, h, bounds, feltR, feltG, feltB, bestCue, bestDir)

        if (bestCue != null && bestDir != null) {
            val refined = detectAimDirectionWithScore(pixels, w, h, bounds, bestCue, objectBalls, feltR, feltG, feltB)
            if (refined != null) {
                bestDir = refineAimLineCentroid(pixels, w, h, bounds, bestCue, refined.first, feltR, feltG, feltB)
            }
        }

        val confidence = when {
            bestCue != null && bestDir != null -> (bestAimScore / 45f).coerceIn(0.6f, 1.0f)
            else -> 0.1f
        }

        return ScreenDetectionResult(
            bounds = bounds,
            cueBall = bestCue,
            objectBalls = objectBalls,
            aimDir = bestDir,
            confidence = confidence
        )
    }

    private fun detectFeltColor(
        pixels: IntArray,
        w: Int,
        h: Int,
        hintBounds: TableBounds?
    ): Triple<Int, Int, Int>? {
        val bins = IntArray(4096)
        val sumR = IntArray(4096)
        val sumG = IntArray(4096)
        val sumB = IntArray(4096)

        val xStart = if (hintBounds != null) (hintBounds.left + hintBounds.width * 0.12f).toInt().coerceIn(0, w - 1) else (w * 0.20f).toInt()
        val xEnd = if (hintBounds != null) (hintBounds.right - hintBounds.width * 0.12f).toInt().coerceIn(xStart + 1, w) else (w * 0.80f).toInt()
        val yStart = if (hintBounds != null) (hintBounds.top + hintBounds.height * 0.12f).toInt().coerceIn(0, h - 1) else (h * 0.20f).toInt()
        val yEnd = if (hintBounds != null) (hintBounds.bottom - hintBounds.height * 0.12f).toInt().coerceIn(yStart + 1, h) else (h * 0.85f).toInt()

        val step = if (w > 400) 3 else 2
        for (y in yStart until yEnd step step) {
            val rowOffset = y * w
            for (x in xStart until xEnd step step) {
                val c = pixels[rowOffset + x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                if (maxC < 30 || (minC > 190 && maxC - minC < 35)) continue
                if (maxC - minC < 15) continue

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

        if (bestKey < 0 || bestCount < 20) return null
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
        return abs(r - fR) + abs(g - fG) + abs(b - fB) < 84
    }

    /**
     * Filters out felt, subtle table watermarks, and rail shadows by comparing normalized
     * RGB chroma ratios (watermarks & shadows share the felt hue; real balls & solid 8-ball do not).
     */
    private fun isFeltOrWatermark(c: Int, fR: Int, fG: Int, fB: Int): Boolean {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        if (abs(r - fR) + abs(g - fG) + abs(b - fB) < 105) return true
        val sum = r + g + b
        if (sum < 115) return false // Preserve solid black 8-ball
        val fSum = max(1, fR + fG + fB).toFloat()
        val sF = sum.toFloat()
        val chromaDiff = abs(r / sF - fR / fSum) + abs(g / sF - fG / fSum) + abs(b / sF - fB / fSum)
        return chromaDiff < 0.19f
    }

    private fun isCueWhite(c: Int): Boolean {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        val minC = min(r, min(g, b))
        val maxC = max(r, max(g, b))
        return r >= 165 && minC >= 145 && (r + g + b) >= 510 && (maxC - minC) <= 72
    }

    private fun isAimLineWhite(c: Int, fR: Int, fG: Int, fB: Int): Boolean {
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        val sum = r + g + b
        if (sum < 500) return false
        val feltSum = fR + fG + fB
        if (sum < feltSum + 60) return false
        if ((r - b) > 40 && (r - g) > 12) return false

        val distWhite = (255 - r) + (255 - g) + (255 - b)
        val feltDistWhite = (255 - fR) + (255 - fG) + (255 - fB)
        return distWhite < feltDistWhite * 0.72f || isCueWhite(c)
    }

    private fun isVividOrBlackBallPixel(c: Int, fR: Int, fG: Int, fB: Int): Boolean {
        if (isFeltOrWatermark(c, fR, fG, fB) || isCueWhite(c) || isAimLineWhite(c, fR, fG, fB)) {
            return false
        }
        val r = (c ushr 16) and 0xFF
        val g = (c ushr 8) and 0xFF
        val b = c and 0xFF
        val sum = r + g + b
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        return sum < 105 || (maxC - minC) >= 24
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
        val step = if (w > 400) 3 else 2

        for (y in 0 until h step step) {
            val rowOffset = y * w
            for (x in 0 until w step step) {
                if (isFelt(pixels[rowOffset + x], fR, fG, fB)) {
                    rowFelt[y]++
                    colFelt[x]++
                }
            }
        }

        val maxRowCount = rowFelt.maxOrNull() ?: return null
        val maxColCount = colFelt.maxOrNull() ?: return null
        if (maxRowCount < (w / step) * 0.25f || maxColCount < (h / step) * 0.20f) return null

        val rowThresh = (maxRowCount * 0.55f).toInt()
        val colThresh = (maxColCount * 0.55f).toInt()

        val (top, bottom) = longestContiguousSpan(rowFelt, rowThresh, step) ?: return null
        val (left, right) = longestContiguousSpan(colFelt, colThresh, step) ?: return null

        val tw = (right - left).toFloat()
        val th = (bottom - top).toFloat()
        if (tw < w * 0.35f || th < h * 0.25f) return null

        val shortSide = min(tw, th)
        val ballRadius = (shortSide * 0.0285f).coerceIn(3f, 22f)
        return TableBounds(
            left = left.toFloat(),
            top = top.toFloat(),
            right = right.toFloat(),
            bottom = bottom.toFloat(),
            ballRadius = ballRadius
        )
    }

    private fun longestContiguousSpan(counts: IntArray, threshold: Int, step: Int): Pair<Int, Int>? {
        var bestStart = -1
        var bestEnd = -1
        var curStart = -1
        var gap = 0
        for (i in counts.indices step step) {
            if (counts[i] >= threshold) {
                if (curStart < 0) curStart = i
                gap = 0
                if (bestStart < 0 || (i - curStart) > (bestEnd - bestStart)) {
                    bestStart = curStart
                    bestEnd = i
                }
            } else if (curStart >= 0) {
                gap += step
                if (gap > step * 2) {
                    curStart = -1
                    gap = 0
                }
            }
        }
        return if (bestStart >= 0) Pair(bestStart, bestEnd) else null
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

        val innerR = max(2, (r * 0.75f).roundToInt())
        val ringR = max(1.5f, r * 0.55f)
        val outerR = max(innerR + 2, (r * 1.45f).roundToInt())
        val stride = max(2, (r * 0.32f).roundToInt())
        val minSepSq = (r * 1.85f) * (r * 1.85f)

        data class WhiteCand(val pos: Vec2, val score: Float)
        val cands = mutableListOf<WhiteCand>()

        for (cy in yMin..yMax step stride) {
            for (cx in xMin..xMax step stride) {
                var ringHits = 0
                for (a in 0 until 8) {
                    val ang = a * (Math.PI * 2.0 / 8.0)
                    val rx = (cx + cos(ang) * ringR).roundToInt()
                    val ry = (cy + sin(ang) * ringR).roundToInt()
                    if (rx in 0 until w && ry in 0 until h && isCueWhite(pixels[ry * w + rx])) {
                        ringHits++
                    }
                }
                if (ringHits < 6) continue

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
                            if (isCueWhite(pixels[py * w + px])) innerWhite++
                        }
                    }
                }
                if (innerTotal == 0) continue
                val fillRatio = innerWhite.toFloat() / innerTotal
                if (fillRatio < 0.50f) continue

                var outerWhite = 0
                var outerTotal = 0
                for (a in 0 until 12) {
                    val ang = a * (Math.PI * 2.0 / 12.0)
                    val px = (cx + cos(ang) * outerR).roundToInt()
                    val py = (cy + sin(ang) * outerR).roundToInt()
                    if (px in 0 until w && py in 0 until h) {
                        outerTotal++
                        if (isCueWhite(pixels[py * w + px])) outerWhite++
                    }
                }

                val outerRatio = if (outerTotal > 0) outerWhite.toFloat() / outerTotal else 0f
                if (outerRatio < 0.42f) {
                    val score = fillRatio - outerRatio * 0.60f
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

            var curX = cand.pos.x
            var curY = cand.pos.y
            for (pass in 0..1) {
                val refR = max(2, (r * if (pass == 0) 1.15f else 0.96f).roundToInt())
                var sumX = 0f
                var sumY = 0f
                var count = 0
                val bx = curX.roundToInt()
                val by = curY.roundToInt()
                for (dy in -refR..refR) {
                    val py = by + dy
                    if (py !in 0 until h) continue
                    for (dx in -refR..refR) {
                        val px = bx + dx
                        if (px !in 0 until w) continue
                        if (dx * dx + dy * dy <= refR * refR && isCueWhite(pixels[py * w + px])) {
                            sumX += px
                            sumY += py
                            count++
                        }
                    }
                }
                if (count > 0) {
                    curX = sumX / count
                    curY = sumY / count
                }
            }
            refined.add(Vec2(curX, curY))
            if (refined.size >= 8) break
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
        cueBall: Vec2?,
        aimDir: Vec2?
    ): List<Vec2> {
        val r = bounds.ballRadius
        val margin = r * 1.6f
        val xMin = (bounds.left + margin).toInt().coerceIn(2, w - 3)
        val xMax = (bounds.right - margin).toInt().coerceIn(2, w - 3)
        val yMin = (bounds.top + margin).toInt().coerceIn(2, h - 3)
        val yMax = (bounds.bottom - margin).toInt().coerceIn(2, h - 3)

        val innerR = max(2, (r * 0.72f).roundToInt())
        val ringR = max(1.5f, r * 0.62f)
        val outerR = max(innerR + 2, (r * 1.45f).roundToInt())
        val stride = max(2, (r * 0.34f).roundToInt())
        val minSepSq = (r * 1.85f) * (r * 1.85f)
        val pocketExclSq = (r * 2.5f) * (r * 2.5f)
        val pockets = PoolGeometry.getPocketPositions(bounds)

        data class Candidate(val x: Float, val y: Float, val score: Float)
        val candidates = mutableListOf<Candidate>()

        for (cy in yMin..yMax step stride) {
            for (cx in xMin..xMax step stride) {
                if (cueBall != null) {
                    val dxCue = cx - cueBall.x
                    val dyCue = cy - cueBall.y
                    if (dxCue * dxCue + dyCue * dyCue < minSepSq) continue

                    if (aimDir != null) {
                        val backProj = dxCue * (-aimDir.x) + dyCue * (-aimDir.y)
                        val perpDist = abs(dxCue * (-aimDir.y) + dyCue * aimDir.x)
                        if (backProj > r * 0.5f && backProj < r * 28f && perpDist < r * 2.4f) continue
                    }
                }

                var nearPocket = false
                for (p in pockets) {
                    val px = cx - p.x
                    val py = cy - p.y
                    if (px * px + py * py < pocketExclSq) {
                        nearPocket = true
                        break
                    }
                }
                if (nearPocket) continue

                val centerC = pixels[cy * w + cx]
                if (isFeltOrWatermark(centerC, fR, fG, fB)) continue

                // Reject 1D guidelines, target stubs, and stick edges via 8-point ring symmetry
                var ringHits = 0
                for (a in 0 until 8) {
                    val ang = a * (Math.PI * 2.0 / 8.0)
                    val rx = (cx + cos(ang) * ringR).roundToInt()
                    val ry = (cy + sin(ang) * ringR).roundToInt()
                    if (rx in 0 until w && ry in 0 until h && !isFeltOrWatermark(pixels[ry * w + rx], fR, fG, fB)) {
                        ringHits++
                    }
                }
                if (ringHits < 6) continue

                var innerNonFelt = 0
                var vividOrBlack = 0
                var solidWhite = 0
                var innerTotal = 0
                for (dy in -innerR..innerR) {
                    val py = cy + dy
                    if (py !in 0 until h) continue
                    for (dx in -innerR..innerR) {
                        val px = cx + dx
                        if (px !in 0 until w) continue
                        if (dx * dx + dy * dy <= innerR * innerR) {
                            innerTotal++
                            val col = pixels[py * w + px]
                            if (!isFeltOrWatermark(col, fR, fG, fB)) innerNonFelt++
                            if (isVividOrBlackBallPixel(col, fR, fG, fB)) vividOrBlack++
                            if (isCueWhite(col)) solidWhite++
                        }
                    }
                }
                if (innerTotal == 0) continue
                val fillRatio = innerNonFelt.toFloat() / innerTotal
                if (fillRatio < 0.56f) continue

                // Reject hollow ghost rings (they have very little vivid color and aren't solid white balls)
                val vividFrac = vividOrBlack.toFloat() / innerTotal
                val whiteFrac = solidWhite.toFloat() / innerTotal
                if (vividFrac < 0.28f && whiteFrac < 0.45f) continue

                var outerNonFelt = 0
                var outerTotal = 0
                for (a in 0 until 12) {
                    val ang = a * (Math.PI * 2.0 / 12.0)
                    val px = (cx + cos(ang) * outerR).roundToInt()
                    val py = (cy + sin(ang) * outerR).roundToInt()
                    if (px in 0 until w && py in 0 until h) {
                        outerTotal++
                        val cOut = pixels[py * w + px]
                        // Allow white ghost-ring & target-stub pixels touching target object balls
                        if (!isFeltOrWatermark(cOut, fR, fG, fB) && !isAimLineWhite(cOut, fR, fG, fB)) {
                            outerNonFelt++
                        }
                    }
                }
                val outerRatio = if (outerTotal > 0) outerNonFelt.toFloat() / outerTotal else 0f
                if (outerRatio > 0.55f) continue

                candidates.add(Candidate(cx.toFloat(), cy.toFloat(), fillRatio + vividFrac * 0.5f - outerRatio * 0.4f))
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
     * Refines [roughDir] by computing the distance-weighted lateral centroid of the thin
     * white aiming line pixels along the corridor before hitting a vivid object ball.
     */
    private fun refineAimLineCentroid(
        pixels: IntArray,
        w: Int,
        h: Int,
        bounds: TableBounds,
        cueBall: Vec2,
        roughDir: Vec2,
        fR: Int,
        fG: Int,
        fB: Int
    ): Vec2 {
        val r = bounds.ballRadius
        val pxPerp = -roughDir.y
        val pyPerp = roughDir.x
        val pts = mutableListOf<Vec2>()
        var d = r * 2.0f
        val maxD = min(bounds.width, bounds.height) * 0.72f
        var consecutiveBall = 0
        var missStreak = 0

        while (d <= maxD) {
            val ix = cueBall.x + roughDir.x * d
            val iy = cueBall.y + roughDir.y * d
            val cxInt = ix.roundToInt()
            val cyInt = iy.roundToInt()
            if (cxInt < bounds.left || cxInt > bounds.right || cyInt < bounds.top || cyInt > bounds.bottom) break
            if (cxInt !in 0 until w || cyInt !in 0 until h) break

            var latW = 0f
            var latX = 0f
            var latY = 0f
            for (off in -3..3) {
                val sx = (ix + pxPerp * off).roundToInt()
                val sy = (iy + pyPerp * off).roundToInt()
                if (sx in 0 until w && sy in 0 until h && isAimLineWhite(pixels[sy * w + sx], fR, fG, fB)) {
                    latX += sx
                    latY += sy
                    latW += 1f
                }
            }
            if (latW > 4f) {
                // Reached wide white ghost reticle or solid ball
                break
            }
            if (latW > 0f) {
                pts.add(Vec2(latX / latW, latY / latW))
                missStreak = 0
                consecutiveBall = 0
            } else {
                if (isVividOrBlackBallPixel(pixels[cyInt * w + cxInt], fR, fG, fB)) {
                    consecutiveBall++
                    if (consecutiveBall >= 2) break
                } else {
                    consecutiveBall = 0
                }
                if (pts.size >= 4) {
                    missStreak++
                    if (missStreak >= 3) break
                }
            }
            d += 1.8f
        }

        if (pts.size < 6) return roughDir
        val half = pts.size / 2
        var nearX = 0f
        var nearY = 0f
        for (i in 0 until half) {
            nearX += pts[i].x
            nearY += pts[i].y
        }
        var farX = 0f
        var farY = 0f
        for (i in half until pts.size) {
            farX += pts[i].x
            farY += pts[i].y
        }
        val farCount = pts.size - half
        val vx = farX / farCount - nearX / half
        val vy = farY / farCount - nearY / half
        val len = sqrt(vx * vx + vy * vy)
        return if (len > r * 2.0f) {
            val fitted = Vec2(vx / len, vy / len)
            if (fitted.dot(roughDir) > 0.996f) fitted else roughDir
        } else {
            roughDir
        }
    }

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
        val rStart = r * 1.25f
        val rEnd = max(r * 12.0f, min(bounds.width, bounds.height) * 0.52f)
        val stepDist = max(1.1f, r * 0.25f)
        val ballExcludeSq = (r * 1.25f) * (r * 1.25f)
        val flankDist = max(2.0f, r * 1.35f)

        fun evalAngleDeg(deg: Float): Triple<Float, Float, Float> {
            val rad = Math.toRadians(deg.toDouble())
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            val pxPerp = -dy
            val pyPerp = dx

            var forwardHits = 0f
            var forwardWarm = 0f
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

                var hitWhite = false
                for (off in -1..1) {
                    val sx = (px + pxPerp * off).roundToInt()
                    val sy = (py + pyPerp * off).roundToInt()
                    if (sx in 0 until w && sy in 0 until h) {
                        val c = pixels[sy * w + sx]
                        if (isAimLineWhite(c, fR, fG, fB)) hitWhite = true
                        if (off == 0) {
                            val cr = (c ushr 16) and 0xFF
                            val cb = c and 0xFF
                            if (!isFelt(c, fR, fG, fB) && (cr - cb) > 35 && cr > 100) {
                                forwardWarm += 1f
                            }
                        }
                    }
                }
                if (hitWhite) forwardHits += 1f
                d += stepDist
            }

            var stickHits = 0f
            var sd = r * 1.8f
            val stickEnd = r * 18.0f
            while (sd <= stickEnd) {
                val bx = (cueBall.x - dx * sd).roundToInt()
                val by = (cueBall.y - dy * sd).roundToInt()
                if (bx !in 0 until w || by !in 0 until h) break

                val centerC = pixels[by * w + bx]
                val cr = (centerC ushr 16) and 0xFF
                val cg = (centerC ushr 8) and 0xFF
                val cb = centerC and 0xFF
                if (!isFelt(centerC, fR, fG, fB) && !isCueWhite(centerC) && (cr + cg + cb) > 60) {
                    val fx1 = (bx + pxPerp * flankDist).roundToInt()
                    val fy1 = (by + pyPerp * flankDist).roundToInt()
                    val fx2 = (bx - pxPerp * flankDist).roundToInt()
                    val fy2 = (by - pyPerp * flankDist).roundToInt()
                    val f1 = fx1 in 0 until w && fy1 in 0 until h && isFelt(pixels[fy1 * w + fx1], fR, fG, fB)
                    val f2 = fx2 in 0 until w && fy2 in 0 until h && isFelt(pixels[fy2 * w + fx2], fR, fG, fB)
                    if (f1 && f2) {
                        stickHits += if ((cr - cb) > 20) 1.6f else 0.9f
                    }
                }
                sd += stepDist
            }

            val synergy = min(forwardHits, stickHits) * 1.5f
            val total = forwardHits * 1.3f + stickHits * 1.6f + synergy - forwardWarm * 2.5f
            return Triple(total, forwardHits, stickHits)
        }

        var bestDeg = 0f
        var bestTotal = Float.NEGATIVE_INFINITY
        var bestFwd = 0f
        var bestStick = 0f

        for (degInt in 0 until 360 step 2) {
            val (tot, fwd, stk) = evalAngleDeg(degInt.toFloat())
            if (tot > bestTotal) {
                bestTotal = tot
                bestDeg = degInt.toFloat()
                bestFwd = fwd
                bestStick = stk
            }
        }

        val hasStrongSignal = (bestFwd >= 3f && bestStick >= 3f) || bestFwd >= 8f || bestStick >= 10f
        if (!hasStrongSignal || bestTotal <= 0f) return null

        var refinedDeg = bestDeg
        var refinedTotal = bestTotal
        var delta = -2.0f
        while (delta <= 2.0f) {
            val candidateDeg = bestDeg + delta
            val (tot, _, _) = evalAngleDeg(candidateDeg)
            if (tot > refinedTotal) {
                refinedTotal = tot
                refinedDeg = candidateDeg
            }
            delta += 0.25f
        }

        val rad = Math.toRadians(refinedDeg.toDouble())
        return Pair(Vec2(cos(rad).toFloat(), sin(rad).toFloat()).normalized(), refinedTotal)
    }
}
