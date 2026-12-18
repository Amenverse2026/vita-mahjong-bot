package com.vitamahjong.bot.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.vitamahjong.bot.R
import com.vitamahjong.bot.VitaBotApp
import com.vitamahjong.bot.capture.ScreenCaptureManager
import com.vitamahjong.bot.data.BotStateBus
import com.vitamahjong.bot.model.BoardSnapshot
import com.vitamahjong.bot.model.BotStatus
import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileMove
import com.vitamahjong.bot.model.TileVisibility
import com.vitamahjong.bot.overlay.OverlayController
import com.vitamahjong.bot.solver.MahjongSolver
import com.vitamahjong.bot.ui.MainActivity
import com.vitamahjong.bot.vision.BoardMemory
import com.vitamahjong.bot.vision.TileClassifier
import com.vitamahjong.bot.vision.TileDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

class BotForegroundService : LifecycleService() {

    private lateinit var captureManager: ScreenCaptureManager
    private lateinit var overlayController: OverlayController
    private val tileDetector = TileDetector()
    private val tileClassifier = TileClassifier()
    private val boardMemory = BoardMemory()
    private val solver = MahjongSolver()

    private var playJob: Job? = null
    private var isPaused = false
    private var hadTilesPreviously = false
    private var emptyBoardScans = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        captureManager = ScreenCaptureManager(this)

        val settingsRepo = VitaBotApp.instance.settingsRepository
        overlayController = OverlayController(
            context = this,
            onStartClick = { startAutonomousLoop() },
            onPauseResumeClick = { togglePauseResume() },
            onStopClick = { stopAutonomousLoop(stopService = false) },
            onToggleDebugClick = {
                settingsRepo.updateSettings { it.copy(debugOverlayEnabled = !it.debugOverlayEnabled) }
                overlayController.setDebugVisible(settingsRepo.current().debugOverlayEnabled)
            }
        )

        lifecycleScope.launch {
            BotStateBus.runtimeState.collectLatest { state ->
                overlayController.updateRuntimeState(state)
            }
        }
        lifecycleScope.launch {
            BotStateBus.latestSnapshot.collectLatest { snap ->
                overlayController.updateSnapshot(snap)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        when (intent?.action) {
            ACTION_INIT_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_PROJECTION_DATA)
                if (resultCode == Activity.RESULT_OK && data != null) {
                    val ok = captureManager.start(resultCode, data)
                    if (ok) {
                        overlayController.show(VitaBotApp.instance.settingsRepository.current().debugOverlayEnabled)
                        BotStateBus.setStatus(BotStatus.IDLE, "Overlay ready. Open Vita Mahjong & tap Start.")
                    } else {
                        BotStateBus.setStatus(BotStatus.ERROR, "Failed to start MediaProjection", "MediaProjection error")
                    }
                }
            }
            ACTION_START_BOT -> startAutonomousLoop()
            ACTION_STOP_BOT -> stopAutonomousLoop(stopService = true)
        }

        return START_NOT_STICKY
    }

    private fun startAutonomousLoop() {
        if (!captureManager.isReady) {
            BotStateBus.setStatus(BotStatus.ERROR, "Screen capture not granted")
            return
        }
        if (!MahjongAccessibilityService.isConnected()) {
            BotStateBus.setStatus(BotStatus.ERROR, "Enable Accessibility Service first")
            return
        }
        if (playJob?.isActive == true) {
            isPaused = false
            BotStateBus.setStatus(BotStatus.PLAYING, "Resumed autonomous play")
            return
        }

        isPaused = false
        hadTilesPreviously = false
        emptyBoardScans = 0
        boardMemory.resetForNewLevel()
        BotStateBus.updateRuntime { it.copy(pairsCleared = 0, lastError = null) }

        playJob = lifecycleScope.launch(Dispatchers.Default) {
            try {
                runBotLoop()
            } catch (_: CancellationException) {
                Log.i(TAG, "Bot loop cancelled")
            } catch (e: Exception) {
                Log.e(TAG, "Bot loop crashed", e)
                BotStateBus.setStatus(BotStatus.ERROR, "Error: ${e.message}", e.message)
            }
        }
    }

    private suspend fun runBotLoop() {
        val settingsRepo = VitaBotApp.instance.settingsRepository

        while (lifecycleScope.coroutineContext.isActive) {
            if (isPaused) {
                BotStateBus.setStatus(BotStatus.PAUSED, "Paused")
                delay(250)
                continue
            }

            val a11y = MahjongAccessibilityService.instance
            if (a11y == null) {
                BotStateBus.setStatus(BotStatus.ERROR, "Accessibility disconnected")
                break
            }

            val settings = settingsRepo.current()
            BotStateBus.setStatus(BotStatus.SCANNING, "Scanning board...")

            val snapshot = scanAndEvaluateBoard(settings.recognitionConfidenceThreshold)
            if (snapshot == null) {
                BotStateBus.setStatus(BotStatus.SCANNING, "Waiting for frame...")
                delay(300)
                continue
            }

            BotStateBus.updateSnapshot(snapshot)

            if (snapshot.tiles.isEmpty()) {
                emptyBoardScans++
                if (hadTilesPreviously && emptyBoardScans >= 3 && settings.stopWhenLevelCompleted) {
                    boardMemory.resetForNewLevel()
                    BotStateBus.setStatus(BotStatus.LEVEL_COMPLETED, "Level completed!")
                    break
                }
                BotStateBus.setStatus(BotStatus.WAITING_FOR_USER, "No board detected (menu/ad?)")
                delay(600)
                continue
            }

            hadTilesPreviously = true
            emptyBoardScans = 0

            val bestMove = snapshot.legalMoves.firstOrNull()
            if (bestMove != null) {
                BotStateBus.setStatus(
                    BotStatus.PLAYING,
                    "Match: ${bestMove.first.identity?.label ?: "?"} (${bestMove.reason})"
                )
                val verified = executeAndVerifyMove(
                    a11y = a11y,
                    move = bestMove,
                    tapDurationMs = settings.tapDurationMs,
                    postMoveDelayMs = settings.delayBetweenMovesMs,
                    maxRetries = settings.maxRetriesPerMove,
                    confidenceThreshold = settings.recognitionConfidenceThreshold
                )
                if (verified) {
                    BotStateBus.updateRuntime { it.copy(pairsCleared = it.pairsCleared + 1) }
                } else {
                    BotStateBus.setStatus(BotStatus.SCANNING, "Move unverified, re-scanning...")
                }
                continue
            }

            val hiddenTile = snapshot.hiddenSelectableTiles.firstOrNull()
            if (hiddenTile != null) {
                BotStateBus.setStatus(BotStatus.PLAYING, "Revealing hidden tile...")
                a11y.tap(hiddenTile.centerX, hiddenTile.centerY, settings.tapDurationMs)
                delay(settings.hiddenTileRevealDelayMs)
                val revealFrame = captureManager.captureFrame()
                if (revealFrame != null) {
                    val revealed = tileClassifier.classifyTile(revealFrame, hiddenTile.copy(visibility = TileVisibility.FACE_UP))
                    boardMemory.remember(revealed)
                    revealFrame.recycle()
                }
                continue
            }

            if (settings.autoShuffleEnabled) {
                BotStateBus.setStatus(BotStatus.WAITING_FOR_USER, "No pairs found. Tap Shuffle or Resume.")
                isPaused = true
            } else {
                BotStateBus.setStatus(BotStatus.WAITING_FOR_USER, "No legal moves left")
                isPaused = true
            }
            delay(500)
        }
    }

    private suspend fun scanAndEvaluateBoard(confidenceThreshold: Float): BoardSnapshot? {
        val frame = captureManager.captureFrame() ?: return null
        return try {
            val rawTiles = tileDetector.detectTiles(frame)
            val classified = rawTiles.map { tile ->
                if (tile.visibility == TileVisibility.FACE_DOWN) {
                    val remembered = boardMemory.recall(tile)
                    if (remembered != null) {
                        tile.copy(
                            visibility = TileVisibility.FACE_UP,
                            identity = remembered,
                            confidence = 0.85f
                        )
                    } else {
                        tileClassifier.classifyTile(frame, tile)
                    }
                } else {
                    val classifiedTile = tileClassifier.classifyTile(frame, tile)
                    boardMemory.remember(classifiedTile)
                    classifiedTile
                }
            }
            solver.evaluateBoard(classified, confidenceThreshold)
        } finally {
            frame.recycle()
        }
    }

    private suspend fun executeAndVerifyMove(
        a11y: MahjongAccessibilityService,
        move: TileMove,
        tapDurationMs: Long,
        postMoveDelayMs: Long,
        maxRetries: Int,
        confidenceThreshold: Float
    ): Boolean {
        repeat(maxRetries.coerceAtLeast(1)) {
            a11y.tap(move.first.centerX, move.first.centerY, tapDurationMs)
            delay(95L)
            a11y.tap(move.second.centerX, move.second.centerY, tapDurationMs)
            delay(postMoveDelayMs)

            val after = scanAndEvaluateBoard(confidenceThreshold) ?: return false
            BotStateBus.updateSnapshot(after)

            val firstStillThere = after.tiles.any { nearSameTile(it, move.first) }
            val secondStillThere = after.tiles.any { nearSameTile(it, move.second) }

            if (!firstStillThere && !secondStillThere) {
                return true
            }
            delay(180L)
        }
        return false
    }

    private fun nearSameTile(a: DetectedTile, b: DetectedTile): Boolean {
        return abs(a.centerX - b.centerX) < a.bounds.width() * 0.45 &&
            abs(a.centerY - b.centerY) < a.bounds.height() * 0.45
    }

    private fun togglePauseResume() {
        isPaused = !isPaused
        if (isPaused) {
            BotStateBus.setStatus(BotStatus.PAUSED, "Paused by user")
        } else {
            BotStateBus.setStatus(BotStatus.PLAYING, "Resumed")
        }
    }

    private fun stopAutonomousLoop(stopService: Boolean) {
        playJob?.cancel()
        playJob = null
        isPaused = false
        BotStateBus.updateSnapshot(null)
        BotStateBus.setStatus(BotStatus.STOPPED, "Stopped")
        if (stopService) {
            overlayController.hide()
            captureManager.stop()
            stopSelf()
        }
    }

    override fun onDestroy() {
        playJob?.cancel()
        overlayController.hide()
        captureManager.stop()
        tileClassifier.close()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "BotForegroundService"
        private const val CHANNEL_ID = "vita_mahjong_bot_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_INIT_PROJECTION = "com.vitamahjong.bot.INIT_PROJECTION"
        const val ACTION_START_BOT = "com.vitamahjong.bot.START_BOT"
        const val ACTION_STOP_BOT = "com.vitamahjong.bot.STOP_BOT"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"
    }
}
