package com.vitamahjong.bot.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.vitamahjong.bot.data.BotStateBus
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class MahjongAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "MahjongAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            BotStateBus.updateActivePackage(pkg)
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "MahjongAccessibilityService interrupted")
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    suspend fun tap(x: Int, y: Int, durationMs: Long = 55L): Boolean {
        val clampedDuration = durationMs.coerceIn(25L, 250L)
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, clampedDuration)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()

        return suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }
    }

    companion object {
        private const val TAG = "MahjongA11yService"

        @Volatile
        var instance: MahjongAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
