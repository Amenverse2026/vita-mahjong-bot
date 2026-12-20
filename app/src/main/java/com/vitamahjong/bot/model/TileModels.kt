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

class TileSignature(
    val grayPatch: FloatArray,
    val colorPatch: FloatArray,
    val hsvHist: FloatArray
) {
    companion object {
        const val GRAY_W = 24
        const val GRAY_H = 32
        const val COLOR_W = 12
        const val COLOR_H = 16
        const val H_BINS = 24
        const val S_BINS = 12
        const val V_BINS = 12
        const val HIST_SIZE = H_BINS + S_BINS + V_BINS
    }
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
    WAITING_FOR_AD,
    WAITING_FOR_USER,
    LEVEL_COMPLETED,
    ERROR
}

data class TileIdentity(
    val suit: TileSuit,
    val label: String,
    val matchGroupKey: String,
    val isOcrVerified: Boolean = false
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
    val visualHash: Long = 0L,
    val signature: TileSignature? = null
) {
    val centerX: Int get() = bounds.centerX()
    val centerY: Int get() = bounds.centerY()
}

data class TileMove(
    val first: DetectedTile,
    val second: DetectedTile,
    val score: Double,
    val reason: String,
    val matchConfidence: Float = 1.0f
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
    val hiddenTileRevealDelayMs: Long = 450L,
    val recognitionConfidenceThreshold: Float = 0.72f,
    val matchScoreThreshold: Float = 0.82f,
    val autoHintEnabled: Boolean = true,
    val autoShuffleEnabled: Boolean = true,
    val autoUndoEnabled: Boolean = false,
    val shuffleTriggersAd: Boolean = true,
    val adWaitTimeoutSeconds: Int = 60,
    val hintButtonX: Float = 0.50f,
    val hintButtonY: Float = 0.91f,
    val shuffleButtonX: Float = 0.28f,
    val shuffleButtonY: Float = 0.91f,
    val undoButtonX: Float = 0.72f,
    val undoButtonY: Float = 0.91f,
    val debugOverlayEnabled: Boolean = true,
    val maxRetriesPerMove: Int = 3,
    val stopWhenLevelCompleted: Boolean = true,
    val flowersMatchAnyFlower: Boolean = true,
    val seasonsMatchAnySeason: Boolean = true
)
