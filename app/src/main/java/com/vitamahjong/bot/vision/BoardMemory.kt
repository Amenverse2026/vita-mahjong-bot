package com.vitamahjong.bot.vision

import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileIdentity
import com.vitamahjong.bot.model.TileVisibility

class BoardMemory {
    private val rememberedTiles = mutableMapOf<String, TileIdentity>()

    private fun positionKey(tile: DetectedTile): String {
        val qx = tile.centerX / 24
        val qy = tile.centerY / 24
        return "${qx}_${qy}_${tile.layer}"
    }

    fun remember(tile: DetectedTile) {
        val id = tile.identity ?: return
        if (tile.visibility == TileVisibility.FACE_UP && id.matchGroupKey != "HIDDEN") {
            rememberedTiles[positionKey(tile)] = id
        }
    }

    fun recall(tile: DetectedTile): TileIdentity? {
        return rememberedTiles[positionKey(tile)]
    }

    fun resetForNewLevel() {
        rememberedTiles.clear()
    }

    fun size(): Int = rememberedTiles.size
}
