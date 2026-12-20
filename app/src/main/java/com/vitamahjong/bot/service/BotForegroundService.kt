package com.vitamahjong.bot.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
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
import com.vitamahjong.bot.model.BotSettings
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
    private var hintAttemptedOnCurrentState = false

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
            ACTION_UNDO_LAST -> lifecycleScope.launch(Dispatchers.Default) {
                triggerUndoButton(VitaBotApp.instance.settingsRepository.current())
            }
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
        hintAttemptedOnCurrentState = false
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

            val snapshot = scanAndEvaluateBoard(settings)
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
                val verified = executeAndVerifyMove(a11y, bestMove, settings)
                if (verified) {
                    hintAttemptedOnCurrentState = false
                    BotStateBus.updateRuntime { it.copy(pairsCleared = it.pairsCleared + 1) }
                } else {
                    BotStateBus.setStatus(BotStatus.SCANNING, "Move unverified, re-scanning...")
                }
                continue
            }

            val hiddenTile = snapshot.hiddenSelectableTiles.firstOrNull {
                boardMemory.getFailedRevealAttempts(it) < 2
            }
            if (hiddenTile != null) {
                BotStateBus.setStatus(BotStatus.PLAYING, "Revealing hidden tile...")
                a11y.tap(hiddenTile.centerX, hiddenTile.centerY, settings.tapDurationMs)
                delay(settings.hiddenTileRevealDelayMs)
                val revealFrame = captureManager.captureFrame()
                if (revealFrame != null) {
                    try {
                        val revealed = tileClassifier.classifyTile(
                            revealFrame,
                            hiddenTile.copy(visibility = TileVisibility.FACE_UP)
                        )
                        if (revealed.signature != null || revealed.identity?.isOcrVerified == true) {
                            boardMemory.remember(revealed)
                            hintAttemptedOnCurrentState = false
                        } else {
                            boardMemory.markRevealAttemptFailed(hiddenTile)
                        }
                    } finally {
                        revealFrame.recycle()
                    }
                }
                continue
            }

            if (settings.autoHintEnabled && !hintAttemptedOnCurrentState) {
                hintAttemptedOnCurrentState = true
                val hintWorked = tryHintAndPlayHighlightedPair(a11y, snapshot.selectableTiles, settings)
                if (hintWorked) {
                    hintAttemptedOnCurrentState = false
                    BotStateBus.updateRuntime { it.copy(pairsCleared = it.pairsCleared + 1) }
                    continue
                }
            }

            if (settings.autoShuffleEnabled) {
                val shuffled = triggerShuffleAndWaitForAd(a11y, settings)
                if (shuffled) {
                    hintAttemptedOnCurrentState = false
                    boardMemory.resetForNewLevel()
                    continue
                }
            }

            BotStateBus.setStatus(BotStatus.WAITING_FOR_USER, "No legal moves left. Tap Shuffle/Undo or Resume.")
            isPaused = true
            delay(500)
        }
    }

    private suspend fun tryHintAndPlayHighlightedPair(
        a11y: MahjongAccessibilityService,
        selectableTiles: List<DetectedTile>,
        settings: BotSettings
    ): Boolean {
        val before = captureManager.captureFrame() ?: return false
        val hintX = (captureManager.screenWidth * settings.hintButtonX).toInt()
        val hintY = (captureManager.screenHeight * settings.hintButtonY).toInt()

        BotStateBus.setStatus(BotStatus.PLAYING, "No pair found — tapping Hint...")
        a11y.tap(hintX, hintY, settings.tapDurationMs)
        delay(750L)

        val after = captureManager.captureFrame()
        if (after == null) {
            before.recycle()
            return false
        }

        val highlightedPair = try {
            findHighlightedPair(before, after, selectableTiles)
        } finally {
            before.recycle()
            after.recycle()
        }

        if (highlightedPair == null) {
            BotStateBus.setStatus(BotStatus.SCANNING, "Hint pair not detected")
            return false
        }

        val move = TileMove(
            first = highlightedPair.first,
            second = highlightedPair.second,
            score = 100.0,
            reason = "hinted pair",
            matchConfidence = 1.0f
        )
        return executeAndVerifyMove(a11y, move, settings, fromHint = true)
    }

    private fun findHighlightedPair(
        before: Bitmap,
        after: Bitmap,
        selectable: List<DetectedTile>
    ): Pair<DetectedTile, DetectedTile>? {
        if (selectable.size < 2) return null

        val scored = selectable.map { tile ->
            var diffSum = 0L
            var count = 0
            val x0 = tile.bounds.left.coerceIn(0, before.width - 1)
            val x1 = tile.bounds.right.coerceIn(x0 + 1, before.width)
            val y0 = tile.bounds.top.coerceIn(0, before.height - 1)
            val y1 = tile.bounds.bottom.coerceIn(y0 + 1, before.height)

            for (y in y0 until y1 step 4) {
                for (x in x0 until x1 step 4) {
                    val p1 = before.getPixel(x, y)
                    val p2 = after.getPixel(x, y)
                    diffSum += abs(Color.red(p1) - Color.red(p2)) +
                        abs(Color.green(p1) - Color.green(p2)) +
                        abs(Color.blue(p1) - Color.blue(p2))
                    count++
                }
            }
            val avgDiff = if (count > 0) diffSum.toFloat() / count else 0f
            tile to avgDiff
        }.sortedByDescending { it.second }

        val first = scored[0]
        val second = scored[1]
        return if (first.second > 18f && second.second > 18f) {
            first.first to second.first
        } else {
            null
        }
    }

    private suspend fun triggerShuffleAndWaitForAd(
        a11y: MahjongAccessibilityService,
        settings: BotSettings
    ): Boolean {
        val shuffleX = (captureManager.screenWidth * settings.shuffleButtonX).toInt()
        val shuffleY = (captureManager.screenHeight * settings.shuffleButtonY).toInt()

        BotStateBus.setStatus(BotStatus.WAITING_FOR_AD, "Tapping Shuffle — waiting for ad...")
        a11y.tap(shuffleX, shuffleY, settings.tapDurationMs)

        delay(if (settings.shuffleTriggersAd) 2500L else 1200L)

        val maxWaitMs = settings.adWaitTimeoutSeconds.coerceIn(10, 180) * 1000L
        val startMs = System.currentTimeMillis()
        var sawAdOrNoBoard = false

        while (System.currentTimeMillis() - startMs < maxWaitMs) {
            if (isPaused) return false
            val frame = captureManager.captureFrame()
            if (frame != null) {
                val detected = try {
                    tileDetector.detectTiles(frame)
                } finally {
                    frame.recycle()
                }
                if (detected.size < 2) {
                    sawAdOrNoBoard = true
                    BotStateBus.setStatus(BotStatus.WAITING_FOR_AD, "Waiting for ad to finish...")
                } else if (sawAdOrNoBoard || !settings.shuffleTriggersAd) {
                    BotStateBus.setStatus(BotStatus.SCANNING, "Board returned after Shuffle!")
                    delay(1200L)
                    return true
                }
            }
            delay(1500L)
        }

        BotStateBus.setStatus(BotStatus.WAITING_FOR_USER, "Ad wait timed out. Close ad & press Resume.")
        isPaused = true
        return false
    }

    private suspend fun triggerUndoButton(settings: BotSettings) {
        val a11y = MahjongAccessibilityService.instance ?: return
        if (captureManager.screenWidth <= 0 || captureManager.screenHeight <= 0) return
        val undoX = (captureManager.screenWidth * settings.undoButtonX).toInt()
        val undoY = (captureManager.screenHeight * settings.undoButtonY).toInt()
        BotStateBus.setStatus(BotStatus.PLAYING, "Tapping Undo...")
        a11y.tap(undoX, undoY, settings.tapDurationMs)
    }

    private suspend fun scanAndEvaluateBoard(settings: BotSettings): BoardSnapshot? {
        val frame = captureManager.captureFrame() ?: return null
        return try {
            val rawTiles = tileDetector.detectTiles(frame)
            val classified = rawTiles.map { tile ->
                if (tile.visibility == TileVisibility.FACE_DOWN) {
                    val remembered = boardMemory.recallEntry(tile)
                    if (remembered != null) {
                        tile.copy(
                            visibility = TileVisibility.FACE_UP,
                            identity = remembered.identity,
                            signature = remembered.signature,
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
            solver.evaluateBoard(
                tiles = classified,
                confidenceThreshold = settings.recognitionConfidenceThreshold,
                matchScoreThreshold = settings.matchScoreThreshold
            )
        } finally {
            frame.recycle()
        }
    }

    private suspend fun executeAndVerifyMove(
        a11y: MahjongAccessibilityService,
        move: TileMove,
        settings: BotSettings,
        fromHint: Boolean = false
    ): Boolean {
        repeat(settings.maxRetriesPerMove.coerceAtLeast(1)) { attempt ->
            // Strict safety check: confirm both tiles are still present, free (unblocked),
            // and identically matched before tapping either tile.
            if (attempt > 0) {
                val confirmSnap = scanAndEvaluateBoard(settings) ?: return false
                BotStateBus.updateSnapshot(confirmSnap)
                val firstConfirmed = confirmSnap.selectableTiles.firstOrNull { nearSameTile(it, move.first) }
                val secondConfirmed = confirmSnap.selectableTiles.firstOrNull { nearSameTile(it, move.second) }
                if (firstConfirmed == null || secondConfirmed == null || firstConfirmed.id == secondConfirmed.id) {
                    return false
                }
                if (!fromHint) {
                    val conf = solver.computeMatchConfidence(firstConfirmed, secondConfirmed, settings.matchScoreThreshold)
                    if (conf < settings.matchScoreThreshold) {
                        return false
                    }
                }
            } else {
                if (!move.first.isSelectable || !move.second.isSelectable || move.first.id == move.second.id) {
                    return false
                }
            }

            a11y.tap(move.first.centerX, move.first.centerY, settings.tapDurationMs)
            delay(95L)
            a11y.tap(move.second.centerX, move.second.centerY, settings.tapDurationMs)
            delay(settings.delayBetweenMovesMs)

            val after = scanAndEvaluateBoard(settings) ?: return false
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
        hintAttemptedOnCurrentState = false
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
        const val ACTION_UNDO_LAST = "com.vitamahjong.bot.UNDO_LAST"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"
    }
}
