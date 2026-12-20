package com.vitamahjong.bot.vision

import com.vitamahjong.bot.model.TileSignature
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class TileFaceStats(
    val avgBrightness: Double,
    val avgSaturation: Double,
    val bgBrightness: Double,
    val bgSaturation: Double,
    val ivoryRatio: Double,
    val greenBackRatio: Double = 0.0
)

enum class VisualTileState {
    FREE_FACE_UP,
    DIMMED_BLOCKED,
    FACE_DOWN_HIDDEN
}

object TileVisualMatcher {

    fun extractSignature(tileRgba: Mat): TileSignature? {
        if (tileRgba.rows() < 12 || tileRgba.cols() < 12) return null

        val insetX = (tileRgba.cols() * 0.16).toInt().coerceAtLeast(1)
        val insetY = (tileRgba.rows() * 0.15).toInt().coerceAtLeast(1)
        val endX = (tileRgba.cols() - insetX).coerceAtLeast(insetX + 4)
        val endY = (tileRgba.rows() - insetY).coerceAtLeast(insetY + 4)
        if (endX <= insetX || endY <= insetY) return null

        val inner = tileRgba.submat(insetY, endY, insetX, endX)

        val gray = Mat()
        Imgproc.cvtColor(inner, gray, Imgproc.COLOR_RGBA2GRAY)
        val grayResized = Mat()
        Imgproc.resize(gray, grayResized, Size(TileSignature.GRAY_W.toDouble(), TileSignature.GRAY_H.toDouble()))

        val rawGray = FloatArray(TileSignature.GRAY_W * TileSignature.GRAY_H)
        var idx = 0
        var sum = 0.0
        for (y in 0 until TileSignature.GRAY_H) {
            for (x in 0 until TileSignature.GRAY_W) {
                val v = grayResized.get(y, x)[0].toFloat()
                rawGray[idx++] = v
                sum += v
            }
        }
        val grayPatch = normalizeZeroMeanUnitNorm(rawGray, (sum / rawGray.size).toFloat())

        val rgbResized = Mat()
        Imgproc.resize(inner, rgbResized, Size(TileSignature.COLOR_W.toDouble(), TileSignature.COLOR_H.toDouble()))
        val rawColor = FloatArray(TileSignature.COLOR_W * TileSignature.COLOR_H * 3)
        var cIdx = 0
        var cSum = 0.0
        for (y in 0 until TileSignature.COLOR_H) {
            for (x in 0 until TileSignature.COLOR_W) {
                val px = rgbResized.get(y, x)
                val r = px[0].toFloat()
                val g = px[1].toFloat()
                val b = px[2].toFloat()
                rawColor[cIdx++] = r
                rawColor[cIdx++] = g
                rawColor[cIdx++] = b
                cSum += (r + g + b)
            }
        }
        val colorPatch = normalizeZeroMeanUnitNorm(rawColor, (cSum / rawColor.size).toFloat())

        val rgb = Mat()
        Imgproc.cvtColor(inner, rgb, Imgproc.COLOR_RGBA2RGB)
        val hsv = Mat()
        Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
        val hist = FloatArray(TileSignature.HIST_SIZE)
        var pixelCount = 0f
        for (y in 0 until hsv.rows() step 2) {
            for (x in 0 until hsv.cols() step 2) {
                val px = hsv.get(y, x)
                val h = px[0]
                val s = px[1]
                val v = px[2]
                val weight = if (s < 35 && v > 165) 0.15f else 1.0f
                val hBin = ((h / 180.0) * TileSignature.H_BINS).toInt().coerceIn(0, TileSignature.H_BINS - 1)
                val sBin = ((s / 256.0) * TileSignature.S_BINS).toInt().coerceIn(0, TileSignature.S_BINS - 1)
                val vBin = ((v / 256.0) * TileSignature.V_BINS).toInt().coerceIn(0, TileSignature.V_BINS - 1)
                hist[hBin] += weight
                hist[TileSignature.H_BINS + sBin] += weight
                hist[TileSignature.H_BINS + TileSignature.S_BINS + vBin] += weight
                pixelCount += weight
            }
        }
        if (pixelCount > 0f) {
            val denom = pixelCount * 3f
            for (i in hist.indices) hist[i] /= denom
        }

        inner.release()
        gray.release()
        grayResized.release()
        rgbResized.release()
        rgb.release()
        hsv.release()

        return TileSignature(grayPatch, colorPatch, hist)
    }

    fun computeSimilarity(a: TileSignature, b: TileSignature): Float {
        val ncc = maxShiftedNcc(
            a.grayPatch,
            b.grayPatch,
            TileSignature.GRAY_W,
            TileSignature.GRAY_H
        )
        val colorSim = dotProduct(a.colorPatch, b.colorPatch).coerceIn(0f, 1f)
        val histSim = histogramIntersection(a.hsvHist, b.hsvHist).coerceIn(0f, 1f)

        val combined = 0.60f * ncc + 0.25f * colorSim + 0.15f * histSim
        return combined.coerceIn(0f, 1f)
    }

    fun computeFaceStats(tileRgba: Mat): TileFaceStats? {
        if (tileRgba.rows() < 10 || tileRgba.cols() < 10) return null

        val insetX = (tileRgba.cols() * 0.18).toInt().coerceAtLeast(1)
        val insetY = (tileRgba.rows() * 0.18).toInt().coerceAtLeast(1)
        val endX = (tileRgba.cols() - insetX).coerceAtLeast(insetX + 2)
        val endY = (tileRgba.rows() - insetY).coerceAtLeast(insetY + 2)
        val inner = tileRgba.submat(insetY, endY, insetX, endX)

        val rgb = Mat()
        Imgproc.cvtColor(inner, rgb, Imgproc.COLOR_RGBA2RGB)
        val hsv = Mat()
        Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)

        var total = 0
        var ivoryCount = 0
        var greenBackCount = 0
        var sumSat = 0.0
        var sumVal = 0.0
        val vals = ArrayList<Double>()
        val sats = ArrayList<Double>()

        for (y in 0 until hsv.rows() step 2) {
            for (x in 0 until hsv.cols() step 2) {
                val px = hsv.get(y, x)
                val h = px[0]
                val s = px[1]
                val v = px[2]
                sumSat += s
                sumVal += v
                vals.add(v)
                sats.add(s)
                if (v >= 175 && s <= 65) {
                    ivoryCount++
                }
                if (h in 35.0..92.0 && s >= 90.0 && v >= 70.0) {
                    greenBackCount++
                }
                total++
            }
        }

        inner.release()
        rgb.release()
        hsv.release()

        if (total == 0) return null

        vals.sort()
        sats.sort()
        val bgBrightness = vals[(vals.size * 0.80).toInt().coerceIn(0, vals.lastIndex)]
        val bgSaturation = sats[(sats.size * 0.25).toInt().coerceIn(0, sats.lastIndex)]

        return TileFaceStats(
            avgBrightness = sumVal / total,
            avgSaturation = sumSat / total,
            bgBrightness = bgBrightness,
            bgSaturation = bgSaturation,
            ivoryRatio = ivoryCount.toDouble() / total,
            greenBackRatio = greenBackCount.toDouble() / total
        )
    }

    fun classifyTileState(stats: TileFaceStats, boardBrightRef: Double): VisualTileState {
        if (stats.greenBackRatio > 0.45) {
            return VisualTileState.FACE_DOWN_HIDDEN
        }
        if (stats.bgBrightness < 95.0) {
            return VisualTileState.FACE_DOWN_HIDDEN
        }
        if (boardBrightRef >= 180.0 && stats.bgBrightness < boardBrightRef * 0.88) {
            return VisualTileState.DIMMED_BLOCKED
        }
        if (stats.bgBrightness < 185.0 && stats.ivoryRatio < 0.25 && stats.avgSaturation < 90.0) {
            return VisualTileState.DIMMED_BLOCKED
        }
        return VisualTileState.FREE_FACE_UP
    }

    private fun maxShiftedNcc(a: FloatArray, b: FloatArray, w: Int, h: Int): Float {
        var best = dotProduct(a, b)
        for (dy in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                var dot = 0f
                var normA = 0f
                var normB = 0f
                for (y in max(0, dy) until min(h, h + dy)) {
                    val rowA = y * w
                    val rowB = (y - dy) * w
                    for (x in max(0, dx) until min(w, w + dx)) {
                        val va = a[rowA + x]
                        val vb = b[rowB + (x - dx)]
                        dot += va * vb
                        normA += va * va
                        normB += vb * vb
                    }
                }
                val denom = sqrt(normA * normB)
                if (denom > 1e-6f) {
                    val score = dot / denom
                    if (score > best) best = score
                }
            }
        }
        return best.coerceIn(0f, 1f)
    }

    private fun normalizeZeroMeanUnitNorm(values: FloatArray, mean: Float): FloatArray {
        val out = FloatArray(values.size)
        var sumSq = 0.0
        for (i in values.indices) {
            val centered = values[i] - mean
            out[i] = centered
            sumSq += centered * centered
        }
        val norm = sqrt(sumSq).toFloat()
        if (norm > 1e-5f) {
            for (i in out.indices) out[i] /= norm
        }
        return out
    }

    private fun dotProduct(a: FloatArray, b: FloatArray): Float {
        val n = min(a.size, b.size)
        var s = 0f
        for (i in 0 until n) s += a[i] * b[i]
        return s
    }

    private fun histogramIntersection(a: FloatArray, b: FloatArray): Float {
        val n = min(a.size, b.size)
        var s = 0f
        for (i in 0 until n) s += min(a[i], b[i])
        return s.coerceIn(0f, 1f)
    }
}
