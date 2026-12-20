package com.vitamahjong.bot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import com.vitamahjong.bot.R
import com.vitamahjong.bot.model.BoardSnapshot
import com.vitamahjong.bot.model.BotRuntimeState
import com.vitamahjong.bot.model.BotStatus

class OverlayController(
    private val context: Context,
    private val onStartClick: () -> Unit,
    private val onPauseResumeClick: () -> Unit,
    private val onStopClick: () -> Unit,
    private val onToggleDebugClick: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var controlView: View? = null
    private var controlParams: WindowManager.LayoutParams? = null
    private var debugView: DebugOverlayView? = null

    private var tvStatus: TextView? = null
    private var tvStats: TextView? = null
    private var btnStartPause: Button? = null

    private var isShowing = false

    @SuppressLint("ClickableViewAccessibility")
    fun show(showDebugOverlay: Boolean) {
        if (isShowing) return

        val dbg = DebugOverlayView(context)
        val dbgParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        dbg.visibility = if (showDebugOverlay) View.VISIBLE else View.GONE
        windowManager.addView(dbg, dbgParams)
        debugView = dbg

        val panel = LayoutInflater.from(context).inflate(R.layout.overlay_control_panel, null)
        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        tvStatus = panel.findViewById(R.id.tvOverlayStatus)
        tvStats = panel.findViewById(R.id.tvOverlayStats)
        btnStartPause = panel.findViewById(R.id.btnStartPause)

        btnStartPause?.setOnClickListener {
            val label = btnStartPause?.text?.toString()
            if (label == "Start") onStartClick() else onPauseResumeClick()
        }
        panel.findViewById<Button>(R.id.btnStop).setOnClickListener { onStopClick() }
        panel.findViewById<Button>(R.id.btnDebug).setOnClickListener { onToggleDebugClick() }

        val dragHandle = panel.findViewById<View>(R.id.dragHandle)
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = panelParams.x
                    initialY = panelParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = initialX + (event.rawX - initialTouchX).toInt()
                    panelParams.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(panel, panelParams)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(panel, panelParams)
        controlView = panel
        controlParams = panelParams
        isShowing = true
    }

    fun setDebugVisible(visible: Boolean) {
        debugView?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun updateRuntimeState(state: BotRuntimeState) {
        tvStatus?.post {
            tvStatus?.text = state.statusMessage
            tvStats?.text = "${state.pairsCleared} pairs • ${state.tilesDetected} tiles"
            btnStartPause?.text = when (state.status) {
                BotStatus.PLAYING, BotStatus.SCANNING, BotStatus.WAITING_FOR_AD -> "Pause"
                BotStatus.PAUSED, BotStatus.WAITING_FOR_USER -> "Resume"
                else -> "Start"
            }
        }
    }

    fun updateSnapshot(snapshot: BoardSnapshot?) {
        debugView?.updateSnapshot(snapshot)
    }

    fun hide() {
        if (!isShowing) return
        controlView?.let { runCatching { windowManager.removeView(it) } }
        debugView?.let { runCatching { windowManager.removeView(it) } }
        controlView = null
        debugView = null
        isShowing = false
    }
}
