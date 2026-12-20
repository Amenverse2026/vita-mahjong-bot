package com.vitamahjong.bot.vision

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.vitamahjong.bot.model.DetectedTile
import com.vitamahjong.bot.model.TileIdentity
import com.vitamahjong.bot.model.TileSignature
import com.vitamahjong.bot.model.TileSuit
import com.vitamahjong.bot.model.TileVisibility
import kotlinx.coroutines.suspendCancellableCoroutine
import org.opencv.android.Utils
import org.opencv.core.Mat
import kotlin.coroutines.resume

class TileClassifier {

    private val chineseRecognizer =
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())

    suspend fun classifyTile(screenBitmap: Bitmap, tile: DetectedTile): DetectedTile {
        if (tile.visibility == TileVisibility.FACE_DOWN) {
            return tile.copy(
                identity = TileIdentity(
                    suit = TileSuit.UNKNOWN,
                    label = "HIDDEN",
                    matchGroupKey = "HIDDEN",
                    isOcrVerified = false
                ),
                confidence = 1.0f
            )
        }

        val safeLeft = tile.bounds.left.coerceIn(0, screenBitmap.width - 1)
        val safeTop = tile.bounds.top.coerceIn(0, screenBitmap.height - 1)
        val safeWidth = tile.bounds.width().coerceIn(1, screenBitmap.width - safeLeft)
        val safeHeight = tile.bounds.height().coerceIn(1, screenBitmap.height - safeTop)

        val crop = Bitmap.createBitmap(screenBitmap, safeLeft, safeTop, safeWidth, safeHeight)
        val signature = tile.signature ?: extractSignatureFromBitmap(crop)
        val recognizedText = recognizeText(crop)
        crop.recycle()

        val mapped = mapTextToIdentity(recognizedText)
        if (mapped != null) {
            return tile.copy(
                identity = mapped,
                confidence = 0.90f,
                signature = signature
            )
        }

        val hashLabel = if (signature != null) "VIS" else "H${tile.visualHash.toString(16).take(4)}"
        return tile.copy(
            identity = TileIdentity(
                suit = TileSuit.UNKNOWN,
                label = hashLabel,
                matchGroupKey = "HASH_${tile.visualHash.toString(16)}",
                isOcrVerified = false
            ),
            confidence = if (signature != null) 0.85f else 0.70f,
            signature = signature
        )
    }

    fun extractSignatureFromBitmap(crop: Bitmap): TileSignature? {
        val mat = Mat()
        Utils.bitmapToMat(crop, mat)
        val sig = TileVisualMatcher.extractSignature(mat)
        mat.release()
        return sig
    }

    private suspend fun recognizeText(bitmap: Bitmap): String =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            chineseRecognizer.process(image)
                .addOnSuccessListener { visionText ->
                    if (cont.isActive) cont.resume(visionText.text.trim())
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume("")
                }
        }

    private fun mapTextToIdentity(raw: String): TileIdentity? {
        if (raw.isBlank()) return null
        val normalized = raw.replace("\\s+".toRegex(), "")

        val winds = mapOf(
            "東" to "WIND_EAST",
            "东" to "WIND_EAST",
            "南" to "WIND_SOUTH",
            "西" to "WIND_WEST",
            "北" to "WIND_NORTH"
        )
        winds.entries.firstOrNull { normalized.contains(it.key) }?.let {
            return TileIdentity(TileSuit.WIND, it.key, it.value, isOcrVerified = true)
        }

        val dragons = mapOf(
            "中" to "DRAGON_RED",
            "發" to "DRAGON_GREEN",
            "发" to "DRAGON_GREEN",
            "白" to "DRAGON_WHITE"
        )
        dragons.entries.firstOrNull { normalized.contains(it.key) }?.let {
            return TileIdentity(TileSuit.DRAGON, it.key, it.value, isOcrVerified = true)
        }

        val chineseNums = mapOf(
            '一' to 1, '二' to 2, '三' to 3, '四' to 4, '五' to 5,
            '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        for ((ch, num) in chineseNums) {
            if (normalized.contains(ch)) {
                return TileIdentity(TileSuit.CHARACTER, "${num}萬", "CHAR_$num", isOcrVerified = true)
            }
        }

        val digit = normalized.firstOrNull { it in '1'..'9' }
        if (digit != null) {
            return TileIdentity(TileSuit.CHARACTER, "${digit}萬", "CHAR_$digit", isOcrVerified = true)
        }

        return null
    }

    fun close() {
        chineseRecognizer.close()
    }
}
