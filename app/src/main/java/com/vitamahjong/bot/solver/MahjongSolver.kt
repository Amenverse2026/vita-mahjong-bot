package com.vitamahjong.bot.solver

import com.vitamahjong.bot.model.BoardSnapshot
import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileBounds
import com.vitamahjong.bot.model.TileMove
import com.vitamahjong.bot.model.TileVisibility
import com.vitamahjong.bot.vision.TileVisualMatcher
import kotlin.math.abs
import kotlin.math.min

class MahjongSolver {

    fun evaluateBoard(
        tiles: List<DetectedTile>,
        confidenceThreshold: Float,
        matchScoreThreshold: Float = 0.82f
    ): BoardSnapshot {
        val selectable = tiles.filter { it.isSelectable }
        val hiddenSelectable = selectable.filter { it.visibility == TileVisibility.FACE_DOWN }
        val faceUpSelectable = selectable.filter {
            it.visibility == TileVisibility.FACE_UP && it.confidence >= confidenceThreshold
        }

        val legalMoves = mutableListOf<TileMove>()
        for (i in faceUpSelectable.indices) {
            for (j in i + 1 until faceUpSelectable.size) {
                val a = faceUpSelectable[i]
                val b = faceUpSelectable[j]
                val matchConf = computeMatchConfidence(a, b, matchScoreThreshold)
                if (matchConf >= matchScoreThreshold) {
                    val (score, reason) = scoreMove(a, b, tiles, matchConf)
                    legalMoves.add(TileMove(a, b, score, reason, matchConf))
                }
            }
        }

        val sortedMoves = legalMoves.sortedByDescending { it.score }
        return BoardSnapshot(
            tiles = tiles,
            selectableTiles = selectable,
            legalMoves = sortedMoves,
            hiddenSelectableTiles = hiddenSelectable
        )
    }

    fun computeMatchConfidence(
        a: DetectedTile,
        b: DetectedTile,
        matchScoreThreshold: Float = 0.82f
    ): Float {
        val idA = a.identity
        val idB = b.identity
        if (idA?.matchGroupKey == "HIDDEN" || idB?.matchGroupKey == "HIDDEN") return 0f

        val bothOcrVerified = (idA?.isOcrVerified == true) && (idB?.isOcrVerified == true)
        if (bothOcrVerified && idA!!.matchGroupKey != idB!!.matchGroupKey) {
            return 0f
        }

        val sigA = a.signature
        val sigB = b.signature
        if (sigA != null && sigB != null) {
            val visualSim = TileVisualMatcher.computeSimilarity(sigA, sigB)
            return if (bothOcrVerified && idA!!.matchGroupKey == idB!!.matchGroupKey) {
                (visualSim + 0.12f).coerceAtMost(1.0f)
            } else {
                visualSim
            }
        }

        if (idA != null && idB != null &&
            !idA.matchGroupKey.startsWith("HASH_") &&
            !idB.matchGroupKey.startsWith("HASH_")
        ) {
            return if (idA.matchGroupKey == idB.matchGroupKey) {
                maxOf(0.95f, matchScoreThreshold)
            } else {
                0f
            }
        }

        if (a.visualHash != 0L && b.visualHash != 0L) {
            val distance = java.lang.Long.bitCount(a.visualHash xor b.visualHash)
            return if (distance <= 4) maxOf(0.80f, matchScoreThreshold) else 0f
        }
        return 0f
    }

    private fun scoreMove(
        a: DetectedTile,
        b: DetectedTile,
        allTiles: List<DetectedTile>,
        matchConfidence: Float
    ): Pair<Double, String> {
        var score = 10.0 + (matchConfidence * 20.0)
        val reasons = mutableListOf<String>()

        val uncoveredCount = countCoveredBelow(a, allTiles) + countCoveredBelow(b, allTiles)
        if (uncoveredCount > 0) {
            score += uncoveredCount * 35.0
            reasons.add("uncovers $uncoveredCount lower")
        }

        val openedSides = countSideNeighbors(a, allTiles) + countSideNeighbors(b, allTiles)
        if (openedSides > 0) {
            score += openedSides * 18.0
            reasons.add("opens $openedSides sides")
        }

        score += (a.layer + b.layer) * 12.0

        val hiddenNeighbors = countAdjacentHidden(a, allTiles) + countAdjacentHidden(b, allTiles)
        if (hiddenNeighbors > 0) {
            score += hiddenNeighbors * 15.0
            reasons.add("near $hiddenNeighbors hidden")
        }

        val key = a.identity?.matchGroupKey
        if (key != null && !key.startsWith("HASH_")) {
            val sameKeyCount = allTiles.count { it.identity?.matchGroupKey == key }
            if (sameKeyCount >= 4) {
                score += 10.0
                reasons.add("4-of-a-kind safe")
            }
        }

        val pct = (matchConfidence * 100).toInt()
        val summary = if (reasons.isEmpty()) "${pct}% match" else "${pct}% • ${reasons.joinToString(", ")}"
        return score to summary
    }

    private fun countCoveredBelow(tile: DetectedTile, allTiles: List<DetectedTile>): Int {
        return allTiles.count { other ->
            other.id != tile.id &&
                other.isCovered &&
                rectsOverlap(tile.bounds, other.bounds)
        }
    }

    private fun countSideNeighbors(tile: DetectedTile, allTiles: List<DetectedTile>): Int {
        val w = tile.bounds.width()
        val h = tile.bounds.height()
        return allTiles.count { other ->
            other.id != tile.id &&
                other.layer == tile.layer &&
                (other.leftBlocked || other.rightBlocked) &&
                abs(other.centerY - tile.centerY) < h * 0.5 &&
                abs(other.centerX - tile.centerX) < w * 1.4
        }
    }

    private fun countAdjacentHidden(tile: DetectedTile, allTiles: List<DetectedTile>): Int {
        val w = tile.bounds.width()
        val h = tile.bounds.height()
        return allTiles.count { other ->
            other.visibility == TileVisibility.FACE_DOWN &&
                abs(other.centerX - tile.centerX) < w * 1.4 &&
                abs(other.centerY - tile.centerY) < h * 1.4
        }
    }

    private fun rectsOverlap(a: TileBounds, b: TileBounds): Boolean {
        val xOverlap = min(a.right, b.right) - kotlin.math.max(a.left, b.left)
        val yOverlap = min(a.bottom, b.bottom) - kotlin.math.max(a.top, b.top)
        return xOverlap > 0 && yOverlap > 0
    }
}
