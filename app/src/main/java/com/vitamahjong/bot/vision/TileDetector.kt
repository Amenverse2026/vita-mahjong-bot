package com.vitamahjong.bot.vision

import android.graphics.Bitmap
import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileBounds
import com.vitamahjong.bot.model.TileSignature
import com.vitamahjong.bot.model.TileVisibility
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class TileDetector {

    data class RawTileCandidate(
        val bounds: TileBounds,
        val stats: TileFaceStats?,
        val visualHash: Long,
        val signature: TileSignature?
    )

    fun detectTiles(screenBitmap: Bitmap): List<DetectedTile> {
        val width = screenBitmap.width
        val height = screenBitmap.height
        if (width <= 0 || height <= 0) return emptyList()

        // Exclude top HUD + wooden match tray (~22%) and bottom Shuffle/Hint/Undo bar (~84%)
        val roiTop = (height * 0.22f).toInt()
        val roiBottom = (height * 0.84f).toInt()
        val roiHeight = roiBottom - roiTop
        if (roiHeight <= 0) return emptyList()

        val fullMat = Mat()
        Utils.bitmapToMat(screenBitmap, fullMat)
        val boardMat = fullMat.submat(roiTop, roiBottom, 0, width)

        val gray = Mat()
        Imgproc.cvtColor(boardMat, gray, Imgproc.COLOR_RGBA2GRAY)

        val blurred = Mat()
        Imgproc.GaussianBlur(gray, blurred, Size(3.0, 3.0), 0.0)

        val edges = Mat()
        Imgproc.Canny(blurred, edges, 35.0, 110.0)

        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        val closed = Mat()
        Imgproc.morphologyEx(edges, closed, Imgproc.MORPH_CLOSE, kernel)

        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(
            closed,
            contours,
            hierarchy,
            Imgproc.RETR_LIST,
            Imgproc.CHAIN_APPROX_SIMPLE
        )

        val minTileW = width * 0.045f
        val maxTileW = width * 0.20f
        val minTileH = width * 0.06f
        val maxTileH = width * 0.28f

        val rawCandidates = mutableListOf<RawTileCandidate>()

        for (contour in contours) {
            val peri = Imgproc.arcLength(MatOfPoint2f(*contour.toArray()), true)
            val approx = MatOfPoint2f()
            Imgproc.approxPolyDP(MatOfPoint2f(*contour.toArray()), approx, 0.03 * peri, true)

            val bounding = Imgproc.boundingRect(contour)
            val w = bounding.width.toFloat()
            val h = bounding.height.toFloat()

            if (w < minTileW || w > maxTileW || h < minTileH || h > maxTileH) continue
            val aspect = w / h
            if (aspect < 0.52f || aspect > 0.96f) continue

            val areaRatio = Imgproc.contourArea(contour) / (w * h)
            if (areaRatio < 0.65) continue

            val absRect = TileBounds(
                bounding.x,
                bounding.y + roiTop,
                bounding.x + bounding.width,
                bounding.y + bounding.height + roiTop
            )

            val isDuplicate = rawCandidates.any { existing ->
                iou(existing.bounds, absRect) > 0.72f
            }
            if (isDuplicate) continue

            val y0 = bounding.y.coerceIn(0, gray.rows() - 1)
            val y1 = (bounding.y + bounding.height).coerceIn(y0 + 1, gray.rows())
            val x0 = bounding.x.coerceIn(0, gray.cols() - 1)
            val x1 = (bounding.x + bounding.width).coerceIn(x0 + 1, gray.cols())

            val rgbaPatch = boardMat.submat(y0, y1, x0, x1)
            val grayPatch = gray.submat(y0, y1, x0, x1)

            val stats = TileVisualMatcher.computeFaceStats(rgbaPatch)
            val signature = TileVisualMatcher.extractSignature(rgbaPatch)
            val dHash = computeDHash(grayPatch)

            rgbaPatch.release()
            grayPatch.release()

            rawCandidates.add(
                RawTileCandidate(
                    bounds = absRect,
                    stats = stats,
                    visualHash = dHash,
                    signature = signature
                )
            )
        }

        fullMat.release()
        boardMat.release()
        gray.release()
        blurred.release()
        edges.release()
        kernel.release()
        closed.release()
        hierarchy.release()
        contours.forEach { it.release() }

        return analyzeGeometryAndSelectability(rawCandidates)
    }

    private fun analyzeGeometryAndSelectability(
        candidates: List<RawTileCandidate>
    ): List<DetectedTile> {
        if (candidates.isEmpty()) return emptyList()

        val medianW = candidates.map { it.bounds.width() }.sorted()[candidates.size / 2].toFloat()
        val medianH = candidates.map { it.bounds.height() }.sorted()[candidates.size / 2].toFloat()

        val faceUpBgBrightnesses = candidates
            .mapNotNull { it.stats }
            .filter { it.bgSaturation <= 65.0 && it.avgSaturation <= 95.0 }
            .map { it.bgBrightness }
            .sorted()
        val boardBrightRef = if (faceUpBgBrightnesses.isNotEmpty()) {
            faceUpBgBrightnesses[(faceUpBgBrightnesses.size * 0.90).toInt().coerceIn(0, faceUpBgBrightnesses.lastIndex)]
        } else {
            0.0
        }

        val coveredFlags = BooleanArray(candidates.size)
        val layerEstimates = IntArray(candidates.size)

        for (i in candidates.indices) {
            for (j in i + 1 until candidates.size) {
                val a = candidates[i].bounds
                val b = candidates[j].bounds
                val overlap = intersectionArea(a, b).toFloat()
                if (overlap <= 0f) continue

                val minArea = min(a.width() * a.height(), b.width() * b.height()).toFloat()
                val overlapRatio = overlap / max(1f, minArea)
                if (overlapRatio > 0.16f) {
                    val aScore = (a.width() * a.height()) - (a.top + a.left) * 0.5f
                    val bScore = (b.width() * b.height()) - (b.top + b.left) * 0.5f
                    if (aScore >= bScore) {
                        coveredFlags[j] = true
                        layerEstimates[i] = max(layerEstimates[i], layerEstimates[j] + 1)
                    } else {
                        coveredFlags[i] = true
                        layerEstimates[j] = max(layerEstimates[j], layerEstimates[i] + 1)
                    }
                }
            }
        }

        return candidates.mapIndexed { idx, c ->
            val rect = c.bounds
            var leftBlocked = false
            var rightBlocked = false

            for (otherIdx in candidates.indices) {
                if (otherIdx == idx) continue
                if (abs(layerEstimates[otherIdx] - layerEstimates[idx]) > 0) continue

                val o = candidates[otherIdx].bounds
                val vOverlap = min(rect.bottom, o.bottom) - max(rect.top, o.top)
                if (vOverlap < medianH * 0.42f) continue

                val gapLeft = rect.left - o.right
                if (gapLeft in (-medianW * 0.25f).toInt()..(medianW * 0.35f).toInt()) {
                    leftBlocked = true
                }

                val gapRight = o.left - rect.right
                if (gapRight in (-medianW * 0.25f).toInt()..(medianW * 0.35f).toInt()) {
                    rightBlocked = true
                }
            }

            val visualState = if (c.stats != null) {
                TileVisualMatcher.classifyTileState(c.stats, boardBrightRef)
            } else {
                VisualTileState.FREE_FACE_UP
            }

            val isCovered = coveredFlags[idx]
            val isDimmed = visualState == VisualTileState.DIMMED_BLOCKED
            val visibility = if (visualState == VisualTileState.FACE_DOWN_HIDDEN) {
                TileVisibility.FACE_DOWN
            } else {
                TileVisibility.FACE_UP
            }

            val isSelectable = !isCovered && !isDimmed && (!leftBlocked || !rightBlocked)

            DetectedTile(
                id = idx + 1,
                bounds = rect,
                layer = layerEstimates[idx],
                visibility = visibility,
                isCovered = isCovered || isDimmed,
                leftBlocked = leftBlocked,
                rightBlocked = rightBlocked,
                isSelectable = isSelectable,
                visualHash = c.visualHash,
                signature = if (visibility == TileVisibility.FACE_UP) c.signature else null
            )
        }
    }

    private fun computeDHash(tileGray: Mat): Long {
        if (tileGray.rows() < 8 || tileGray.cols() < 8) return 0L
        val insetX = (tileGray.cols() * 0.16).toInt().coerceAtLeast(1)
        val insetY = (tileGray.rows() * 0.15).toInt().coerceAtLeast(1)
        val inner = tileGray.submat(
            insetY,
            (tileGray.rows() - insetY).coerceAtLeast(insetY + 1),
            insetX,
            (tileGray.cols() - insetX).coerceAtLeast(insetX + 1)
        )
        val resized = Mat()
        Imgproc.resize(inner, resized, Size(9.0, 8.0))
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val left = resized.get(y, x)[0]
                val right = resized.get(y, x + 1)[0]
                if (left > right) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        inner.release()
        resized.release()
        return hash
    }

    private fun intersectionArea(a: TileBounds, b: TileBounds): Int {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        return max(0, right - left) * max(0, bottom - top)
    }

    private fun iou(a: TileBounds, b: TileBounds): Float {
        val inter = intersectionArea(a, b).toFloat()
        if (inter <= 0f) return 0f
        val union = (a.width() * a.height() + b.width() * b.height() - inter)
        return if (union <= 0f) 0f else inter / union
    }
}
