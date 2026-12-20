package com.vitamahjong.bot.model

import android.graphics.Rect

data class TileBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    fun width(): Int = right - left
    fun height(): Int = bottom - top
    fun centerX(): Int = (left + right) / 2
    fun centerY(): Int = (top + bottom) / 2
    fun toAndroidRect(): Rect = Rect(left, top, right, bottom)
}

enum class TileSuit {
    CHARACTER,
    BAMBOO,
    CIRCLE,
    WIND,
    DRAGON,
    FLOWER,
    SEASON,
    MYSTERY,
    UNKNOWN
}

enum class TileVisibility {
    FACE_UP,
    FACE_DOWN,
    REMOVED
}

enum class BotStatus {
    IDLE,
    SCANNING,
    PLAYING,
    PAUSED,
    STOPPED,
    WAITING_FOR_USER,
    LEVEL_COMPLETED,
    ERROR
}

data class TileIdentity(
    val suit: TileSuit,
    val label: String,
    val matchGroupKey: String
)

data class DetectedTile(
    val id: Int,
    val bounds: TileBounds,
    val layer: Int = 0,
    val visibility: TileVisibility = TileVisibility.FACE_UP,
    val identity: TileIdentity? = null,
    val confidence: Float = 0f,
    val isCovered: Boolean = false,
    val leftBlocked: Boolean = false,
    val rightBlocked: Boolean = false,
    val isSelectable: Boolean = false,
    val visualHash: Long = 0L
) {
    val centerX: Int get() = bounds.centerX()
    val centerY: Int get() = bounds.centerY()
}

data class TileMove(
    val first: DetectedTile,
    val second: DetectedTile,
    val score: Double,
    val reason: String
)

data class BoardSnapshot(
    val tiles: List<DetectedTile>,
    val selectableTiles: List<DetectedTile>,
    val legalMoves: List<TileMove>,
    val hiddenSelectableTiles: List<DetectedTile>,
    val timestampMs: Long = System.currentTimeMillis()
)

data class BotRuntimeState(
    val status: BotStatus = BotStatus.IDLE,
    val statusMessage: String = "Ready",
    val pairsCleared: Int = 0,
    val tilesDetected: Int = 0,
    val selectableCount: Int = 0,
    val hiddenCount: Int = 0,
    val lastError: String? = null
)

data class BotSettings(
    val tapDurationMs: Long = 55L,
    val delayBetweenMovesMs: Long = 450L,
    val hiddenTileRevealDelayMs: Long = 350L,
    val recognitionConfidenceThreshold: Float = 0.72f,
    val autoHintEnabled: Boolean = true,
    val autoShuffleEnabled: Boolean = true,
    val autoUndoEnabled: Boolean = false,
    val debugOverlayEnabled: Boolean = true,
    val maxRetriesPerMove: Int = 3,
    val stopWhenLevelCompleted: Boolean = true,
    val flowersMatchAnyFlower: Boolean = true,
    val seasonsMatchAnySeason: Boolean = true
)
