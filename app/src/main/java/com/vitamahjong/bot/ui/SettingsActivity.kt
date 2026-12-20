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

        binding.etMatchThreshold.setText(current.matchScoreThreshold.toString())
        binding.etMoveDelay.setText(current.delayBetweenMovesMs.toString())
        binding.etHiddenDelay.setText(current.hiddenTileRevealDelayMs.toString())
        binding.etTapDuration.setText(current.tapDurationMs.toString())
        binding.etConfidence.setText(current.recognitionConfidenceThreshold.toString())
        binding.etMaxRetries.setText(current.maxRetriesPerMove.toString())
        binding.etAdTimeout.setText(current.adWaitTimeoutSeconds.toString())

        binding.etShuffleX.setText(current.shuffleButtonX.toString())
        binding.etShuffleY.setText(current.shuffleButtonY.toString())
        binding.etHintX.setText(current.hintButtonX.toString())
        binding.etHintY.setText(current.hintButtonY.toString())
        binding.etUndoX.setText(current.undoButtonX.toString())
        binding.etUndoY.setText(current.undoButtonY.toString())

        binding.swDebugOverlay.isChecked = current.debugOverlayEnabled
        binding.swAutoHint.isChecked = current.autoHintEnabled
        binding.swAutoShuffle.isChecked = current.autoShuffleEnabled
        binding.swShuffleAd.isChecked = current.shuffleTriggersAd
        binding.swAutoUndo.isChecked = current.autoUndoEnabled
        binding.swStopComplete.isChecked = current.stopWhenLevelCompleted

        binding.btnSaveSettings.setOnClickListener {
            repo.updateSettings { prev ->
                prev.copy(
                    matchScoreThreshold = (binding.etMatchThreshold.text.toString().toFloatOrNull()
                        ?: prev.matchScoreThreshold).coerceIn(0.50f, 0.95f),
                    delayBetweenMovesMs = binding.etMoveDelay.text.toString().toLongOrNull() ?: prev.delayBetweenMovesMs,
                    hiddenTileRevealDelayMs = binding.etHiddenDelay.text.toString().toLongOrNull() ?: prev.hiddenTileRevealDelayMs,
                    tapDurationMs = binding.etTapDuration.text.toString().toLongOrNull() ?: prev.tapDurationMs,
                    recognitionConfidenceThreshold = (binding.etConfidence.text.toString().toFloatOrNull()
                        ?: prev.recognitionConfidenceThreshold).coerceIn(0.1f, 1.0f),
                    maxRetriesPerMove = (binding.etMaxRetries.text.toString().toIntOrNull()
                        ?: prev.maxRetriesPerMove).coerceIn(1, 10),
                    adWaitTimeoutSeconds = (binding.etAdTimeout.text.toString().toIntOrNull()
                        ?: prev.adWaitTimeoutSeconds).coerceIn(10, 180),
                    shuffleButtonX = (binding.etShuffleX.text.toString().toFloatOrNull() ?: prev.shuffleButtonX).coerceIn(0.01f, 0.99f),
                    shuffleButtonY = (binding.etShuffleY.text.toString().toFloatOrNull() ?: prev.shuffleButtonY).coerceIn(0.01f, 0.99f),
                    hintButtonX = (binding.etHintX.text.toString().toFloatOrNull() ?: prev.hintButtonX).coerceIn(0.01f, 0.99f),
                    hintButtonY = (binding.etHintY.text.toString().toFloatOrNull() ?: prev.hintButtonY).coerceIn(0.01f, 0.99f),
                    undoButtonX = (binding.etUndoX.text.toString().toFloatOrNull() ?: prev.undoButtonX).coerceIn(0.01f, 0.99f),
                    undoButtonY = (binding.etUndoY.text.toString().toFloatOrNull() ?: prev.undoButtonY).coerceIn(0.01f, 0.99f),
                    debugOverlayEnabled = binding.swDebugOverlay.isChecked,
                    autoHintEnabled = binding.swAutoHint.isChecked,
                    autoShuffleEnabled = binding.swAutoShuffle.isChecked,
                    shuffleTriggersAd = binding.swShuffleAd.isChecked,
                    autoUndoEnabled = binding.swAutoUndo.isChecked,
                    stopWhenLevelCompleted = binding.swStopComplete.isChecked
                )
            }
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
