package com.vitamahjong.bot.solver

import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileBounds
import com.vitamahjong.bot.model.TileIdentity
import com.vitamahjong.bot.model.TileSignature
import com.vitamahjong.bot.model.TileSuit
import com.vitamahjong.bot.model.TileVisibility
import com.vitamahjong.bot.vision.BoardMemory
import com.vitamahjong.bot.vision.TileFaceStats
import com.vitamahjong.bot.vision.TileVisualMatcher
import com.vitamahjong.bot.vision.VisualTileState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class MahjongSolverTest {

    private val solver = MahjongSolver()

    @Test
    fun solverPrioritizesUncoveringLowerTileOverFlatMove() {
        val coveredTile = DetectedTile(
            id = 1,
            bounds = TileBounds(100, 100, 180, 200),
            layer = 0,
            isCovered = true,
            isSelectable = false
        )
        val topA1 = DetectedTile(
            id = 2,
            bounds = TileBounds(95, 95, 175, 195),
            layer = 1,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.DRAGON, "中", "DRAGON_RED", isOcrVerified = true),
            confidence = 0.95f,
            isSelectable = true
        )
        val topA2 = DetectedTile(
            id = 3,
            bounds = TileBounds(300, 100, 380, 200),
            layer = 1,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.DRAGON, "中", "DRAGON_RED", isOcrVerified = true),
            confidence = 0.95f,
            isSelectable = true
        )

        val flatB1 = DetectedTile(
            id = 4,
            bounds = TileBounds(100, 400, 180, 500),
            layer = 0,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.WIND, "東", "WIND_EAST", isOcrVerified = true),
            confidence = 0.95f,
            isSelectable = true
        )
        val flatB2 = DetectedTile(
            id = 5,
            bounds = TileBounds(300, 400, 380, 500),
            layer = 0,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.WIND, "東", "WIND_EAST", isOcrVerified = true),
            confidence = 0.95f,
            isSelectable = true
        )

        val snapshot = solver.evaluateBoard(
            listOf(coveredTile, topA1, topA2, flatB1, flatB2),
            confidenceThreshold = 0.7f
        )

        assertEquals(2, snapshot.legalMoves.size)
        val best = snapshot.legalMoves.first()
        assertEquals("DRAGON_RED", best.first.identity?.matchGroupKey)
        assertTrue(best.score > snapshot.legalMoves[1].score)
    }

    @Test
    fun ocrConflictRejectsEvenIdenticalVisualSignature() {
        val sig = unitSignature(sign = 1f)
        val east = DetectedTile(
            id = 1,
            bounds = TileBounds(0, 0, 80, 100),
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.WIND, "東", "WIND_EAST", isOcrVerified = true),
            confidence = 0.9f,
            isSelectable = true,
            signature = sig
        )
        val west = east.copy(
            id = 2,
            identity = TileIdentity(TileSuit.WIND, "西", "WIND_WEST", isOcrVerified = true)
        )
        assertEquals(0f, solver.computeMatchConfidence(east, west), 0.001f)
    }

    @Test
    fun visualMatcherScoresIdenticalHighAndOppositeLow() {
        val sigA = unitSignature(sign = 1f)
        val sigB = unitSignature(sign = 1f)
        val sigOpposite = unitSignature(sign = -1f)

        val sameScore = TileVisualMatcher.computeSimilarity(sigA, sigB)
        val diffScore = TileVisualMatcher.computeSimilarity(sigA, sigOpposite)

        assertTrue("Identical score should be > 0.95, was $sameScore", sameScore > 0.95f)
        assertTrue("Opposite score should be < 0.20, was $diffScore", diffScore < 0.20f)
    }

    @Test
    fun boardMemoryStoresSignatureAndTracksFailedReveals() {
        val memory = BoardMemory()
        val sig = unitSignature(sign = 1f)
        val tile = DetectedTile(
            id = 10,
            bounds = TileBounds(200, 300, 280, 400),
            layer = 0,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.CHARACTER, "5萬", "CHAR_5", isOcrVerified = true),
            confidence = 0.9f,
            isSelectable = true,
            signature = sig
        )

        memory.remember(tile)
        val entry = memory.recallEntry(tile.copy(visibility = TileVisibility.FACE_DOWN, identity = null, signature = null))
        assertNotNull(entry)
        assertEquals("CHAR_5", entry?.identity?.matchGroupKey)
        assertNotNull(entry?.signature)

        val hidden = DetectedTile(id = 11, bounds = TileBounds(500, 500, 580, 600), layer = 0)
        memory.markRevealAttemptFailed(hidden)
        memory.markRevealAttemptFailed(hidden)
        assertEquals(2, memory.getFailedRevealAttempts(hidden))

        memory.resetForNewLevel()
        assertEquals(0, memory.size())
        assertEquals(0, memory.getFailedRevealAttempts(hidden))
    }

    @Test
    fun dimmedBlockedTileIsNotMistakenForFaceDownHidden() {
        val boardBrightRef = 238.0
        val freeTile = TileFaceStats(
            avgBrightness = 222.0,
            avgSaturation = 22.0,
            bgBrightness = 238.0,
            bgSaturation = 14.0,
            ivoryRatio = 0.72,
            greenBackRatio = 0.0
        )
        val dimmedBlockedTile = TileFaceStats(
            avgBrightness = 158.0,
            avgSaturation = 20.0,
            bgBrightness = 172.0,
            bgSaturation = 15.0,
            ivoryRatio = 0.05,
            greenBackRatio = 0.0
        )
        val greenFaceDownBack = TileFaceStats(
            avgBrightness = 165.0,
            avgSaturation = 180.0,
            bgBrightness = 175.0,
            bgSaturation = 175.0,
            ivoryRatio = 0.0,
            greenBackRatio = 0.85
        )
        val goldSpecialTile = TileFaceStats(
            avgBrightness = 220.0,
            avgSaturation = 135.0,
            bgBrightness = 232.0,
            bgSaturation = 120.0,
            ivoryRatio = 0.05,
            greenBackRatio = 0.0
        )

        assertEquals(VisualTileState.FREE_FACE_UP, TileVisualMatcher.classifyTileState(freeTile, boardBrightRef))
        assertEquals(VisualTileState.DIMMED_BLOCKED, TileVisualMatcher.classifyTileState(dimmedBlockedTile, boardBrightRef))
        assertEquals(VisualTileState.FACE_DOWN_HIDDEN, TileVisualMatcher.classifyTileState(greenFaceDownBack, boardBrightRef))
        assertEquals(VisualTileState.FREE_FACE_UP, TileVisualMatcher.classifyTileState(goldSpecialTile, boardBrightRef))
    }

    private fun unitSignature(sign: Float): TileSignature {
        val gSize = TileSignature.GRAY_W * TileSignature.GRAY_H
        val gNorm = sqrt(gSize.toDouble()).toFloat()
        val gray = FloatArray(gSize) { i ->
            val y = i / TileSignature.GRAY_W
            sign * (if (y < TileSignature.GRAY_H / 2) 1f else -1f) / gNorm
        }

        val cSize = TileSignature.COLOR_W * TileSignature.COLOR_H * 3
        val cNorm = sqrt(cSize.toDouble()).toFloat()
        val color = FloatArray(cSize) { i -> sign * (if (i < cSize / 2) 1f else -1f) / cNorm }

        val hist = FloatArray(TileSignature.HIST_SIZE)
        if (sign > 0f) {
            hist[2] = 0.5f
            hist[TileSignature.H_BINS + 3] = 0.5f
        } else {
            hist[TileSignature.H_BINS - 1] = 0.5f
            hist[TileSignature.HIST_SIZE - 1] = 0.5f
        }
        return TileSignature(gray, color, hist)
    }
}
