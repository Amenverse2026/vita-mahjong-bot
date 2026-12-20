package com.vitamahjong.bot.solver

import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileBounds
import com.vitamahjong.bot.model.TileIdentity
import com.vitamahjong.bot.model.TileSuit
import com.vitamahjong.bot.model.TileVisibility
import com.vitamahjong.bot.vision.BoardMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
            identity = TileIdentity(TileSuit.DRAGON, "中", "DRAGON_RED"),
            confidence = 0.95f,
            isSelectable = true
        )
        val topA2 = DetectedTile(
            id = 3,
            bounds = TileBounds(300, 100, 380, 200),
            layer = 1,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.DRAGON, "中", "DRAGON_RED"),
            confidence = 0.95f,
            isSelectable = true
        )

        val flatB1 = DetectedTile(
            id = 4,
            bounds = TileBounds(100, 400, 180, 500),
            layer = 0,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.WIND, "東", "WIND_EAST"),
            confidence = 0.95f,
            isSelectable = true
        )
        val flatB2 = DetectedTile(
            id = 5,
            bounds = TileBounds(300, 400, 380, 500),
            layer = 0,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.WIND, "東", "WIND_EAST"),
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
    fun boardMemoryRemembersAndResetsPerLevel() {
        val memory = BoardMemory()
        val tile = DetectedTile(
            id = 10,
            bounds = TileBounds(200, 300, 280, 400),
            layer = 0,
            visibility = TileVisibility.FACE_UP,
            identity = TileIdentity(TileSuit.CHARACTER, "5萬", "CHAR_5"),
            confidence = 0.9f,
            isSelectable = true
        )

        memory.remember(tile)
        val recalled = memory.recall(tile.copy(visibility = TileVisibility.FACE_DOWN, identity = null))
        assertNotNull(recalled)
        assertEquals("CHAR_5", recalled?.matchGroupKey)

        memory.resetForNewLevel()
        assertEquals(0, memory.size())
    }
}
