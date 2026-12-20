package com.vitamahjong.bot.vision

import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileIdentity
import com.vitamahjong.bot.model.TileSignature
import com.vitamahjong.bot.model.TileVisibility

class BoardMemory {
    data class RememberedTile(
        val identity: TileIdentity,
        val signature: TileSignature?
    )

    private val rememberedTiles = mutableMapOf<String, RememberedTile>()
    private val failedRevealAttempts = mutableMapOf<String, Int>()

    private fun positionKey(tile: DetectedTile): String {
        val qx = tile.centerX / 24
        val qy = tile.centerY / 24
        return "${qx}_${qy}_${tile.layer}"
    }

    fun remember(tile: DetectedTile) {
        val id = tile.identity ?: return
        if (tile.visibility == TileVisibility.FACE_UP && id.matchGroupKey != "HIDDEN") {
            val key = positionKey(tile)
            rememberedTiles[key] = RememberedTile(id, tile.signature)
            failedRevealAttempts.remove(key)
        }
    }

    fun recall(tile: DetectedTile): TileIdentity? = rememberedTiles[positionKey(tile)]?.identity

    fun recallEntry(tile: DetectedTile): RememberedTile? = rememberedTiles[positionKey(tile)]

    fun markRevealAttemptFailed(tile: DetectedTile) {
        val key = positionKey(tile)
        failedRevealAttempts[key] = (failedRevealAttempts[key] ?: 0) + 1
    }

    fun getFailedRevealAttempts(tile: DetectedTile): Int =
        failedRevealAttempts[positionKey(tile)] ?: 0

    fun resetForNewLevel() {
        rememberedTiles.clear()
        failedRevealAttempts.clear()
    }

    fun size(): Int = rememberedTiles.size
}
