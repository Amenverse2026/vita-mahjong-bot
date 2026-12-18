package com.vitamahjong.bot.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.vitamahjong.bot.VitaBotApp
import com.vitamahjong.bot.databinding.ActivitySettingsBinding

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val repo = VitaBotApp.instance.settingsRepository
        val current = repo.current()

        binding.etMoveDelay.setText(current.delayBetweenMovesMs.toString())
        binding.etHiddenDelay.setText(current.hiddenTileRevealDelayMs.toString())
        binding.etTapDuration.setText(current.tapDurationMs.toString())
        binding.etConfidence.setText(current.recognitionConfidenceThreshold.toString())
        binding.etMaxRetries.setText(current.maxRetriesPerMove.toString())

        binding.swDebugOverlay.isChecked = current.debugOverlayEnabled
        binding.swAutoHint.isChecked = current.autoHintEnabled
        binding.swAutoShuffle.isChecked = current.autoShuffleEnabled
        binding.swAutoUndo.isChecked = current.autoUndoEnabled
        binding.swStopComplete.isChecked = current.stopWhenLevelCompleted

        binding.btnSaveSettings.setOnClickListener {
            repo.updateSettings { prev ->
                prev.copy(
                    delayBetweenMovesMs = binding.etMoveDelay.text.toString().toLongOrNull() ?: prev.delayBetweenMovesMs,
                    hiddenTileRevealDelayMs = binding.etHiddenDelay.text.toString().toLongOrNull() ?: prev.hiddenTileRevealDelayMs,
                    tapDurationMs = binding.etTapDuration.text.toString().toLongOrNull() ?: prev.tapDurationMs,
                    recognitionConfidenceThreshold = (binding.etConfidence.text.toString().toFloatOrNull()
                        ?: prev.recognitionConfidenceThreshold).coerceIn(0.1f, 1.0f),
                    maxRetriesPerMove = (binding.etMaxRetries.text.toString().toIntOrNull()
                        ?: prev.maxRetriesPerMove).coerceIn(1, 10),
                    debugOverlayEnabled = binding.swDebugOverlay.isChecked,
                    autoHintEnabled = binding.swAutoHint.isChecked,
                    autoShuffleEnabled = binding.swAutoShuffle.isChecked,
                    autoUndoEnabled = binding.swAutoUndo.isChecked,
                    stopWhenLevelCompleted = binding.swStopComplete.isChecked
                )
            }
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
