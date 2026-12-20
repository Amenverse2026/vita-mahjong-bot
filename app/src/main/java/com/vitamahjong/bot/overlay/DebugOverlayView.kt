package com.vitamahjong.bot.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.vitamahjong.bot.model.BoardSnapshot
import com.vitamahjong.bot.model.TileVisibility

class DebugOverlayView(context: Context) : View(context) {

    private var snapshot: BoardSnapshot? = null

    private val selectablePaint = Paint().apply {
        color = Color.argb(210, 52, 199, 89)
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    private val blockedPaint = Paint().apply {
        color = Color.argb(140, 255, 69, 58)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val hiddenPaint = Paint().apply {
        color = Color.argb(220, 255, 159, 10)
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    private val bestMovePaint = Paint().apply {
        color = Color.argb(240, 64, 156, 255)
        style = Paint.Style.STROKE
        strokeWidth = 7f
    }

    private val labelPaint = Paint().apply {
        color = Color.WHITE
        textSize = 26f
        isAntiAlias = true
        setShadowLayer(3f, 1f, 1f, Color.BLACK)
    }

    fun updateSnapshot(newSnapshot: BoardSnapshot?) {
        snapshot = newSnapshot
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val snap = snapshot ?: return

        for (tile in snap.tiles) {
            val paint = when {
                tile.visibility == TileVisibility.FACE_DOWN && tile.isSelectable -> hiddenPaint
                tile.isSelectable -> selectablePaint
                else -> blockedPaint
            }
            canvas.drawRect(tile.bounds.toAndroidRect(), paint)

            val label = when {
                tile.visibility == TileVisibility.FACE_DOWN -> "HID"
                tile.identity != null -> tile.identity.label
                else -> "?"
            }
            canvas.drawText(
                label,
                tile.bounds.left + 6f,
                tile.bounds.top + 28f,
                labelPaint
            )
        }

        snap.legalMoves.firstOrNull()?.let { best ->
            canvas.drawRect(best.first.bounds.toAndroidRect(), bestMovePaint)
            canvas.drawRect(best.second.bounds.toAndroidRect(), bestMovePaint)
            canvas.drawLine(
                best.first.centerX.toFloat(),
                best.first.centerY.toFloat(),
                best.second.centerX.toFloat(),
                best.second.centerY.toFloat(),
                bestMovePaint
            )
            val pct = (best.matchConfidence * 100).toInt()
            canvas.drawText(
                "${pct}%",
                (best.first.centerX + best.second.centerX) / 2f,
                (best.first.centerY + best.second.centerY) / 2f - 8f,
                labelPaint
            )
        }
    }
}
