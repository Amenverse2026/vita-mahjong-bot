package com.vitamahjong.bot.data

import com.vitamahjong.bot.model.BoardSnapshot
import com.vitamahjong.bot.model.BotRuntimeState
import com.vitamahjong.bot.model.BotStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object BotStateBus {
    private val _runtimeState = MutableStateFlow(BotRuntimeState())
    val runtimeState: StateFlow<BotRuntimeState> = _runtimeState.asStateFlow()

    private val _latestSnapshot = MutableStateFlow<BoardSnapshot?>(null)
    val latestSnapshot: StateFlow<BoardSnapshot?> = _latestSnapshot.asStateFlow()

    private val _activePackageName = MutableStateFlow<String?>(null)
    val activePackageName: StateFlow<String?> = _activePackageName.asStateFlow()

    fun updateRuntime(transform: (BotRuntimeState) -> BotRuntimeState) {
        _runtimeState.value = transform(_runtimeState.value)
    }

    fun setStatus(status: BotStatus, message: String, error: String? = null) {
        _runtimeState.value = _runtimeState.value.copy(
            status = status,
            statusMessage = message,
            lastError = error
        )
    }

    fun updateSnapshot(snapshot: BoardSnapshot?) {
        _latestSnapshot.value = snapshot
        if (snapshot != null) {
            _runtimeState.value = _runtimeState.value.copy(
                tilesDetected = snapshot.tiles.size,
                selectableCount = snapshot.selectableTiles.size,
                hiddenCount = snapshot.hiddenSelectableTiles.size
            )
        }
    }

    fun updateActivePackage(packageName: String?) {
        _activePackageName.value = packageName
    }
}
