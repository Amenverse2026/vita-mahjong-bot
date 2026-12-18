package com.vitamahjong.bot.data

import android.content.Context
import com.google.gson.Gson
import com.vitamahjong.bot.model.BotSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("vita_bot_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<BotSettings> = _settings.asStateFlow()

    private fun loadSettings(): BotSettings {
        val raw = prefs.getString("bot_settings_json", null) ?: return BotSettings()
        return runCatching { gson.fromJson(raw, BotSettings::class.java) }
            .getOrDefault(BotSettings())
    }

    fun updateSettings(transform: (BotSettings) -> BotSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        prefs.edit().putString("bot_settings_json", gson.toJson(updated)).apply()
    }

    fun current(): BotSettings = _settings.value
}
