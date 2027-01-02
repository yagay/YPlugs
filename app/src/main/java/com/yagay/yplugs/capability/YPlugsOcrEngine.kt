package com.yagay.yplugs.capability

import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/** Host ML Kit OCR engine implementing the YCommon YHostedOcrEngine contract via YPlugs capability bridge. */
object YPlugsOcrEngine {
    private val chinese by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    fun recognize(bytes: ByteArray): String {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalArgumentException("invalid image")
        val image = InputImage.fromBitmap(bitmap, 0)
        val chineseText = try {
            Tasks.await(chinese.process(image), 20, TimeUnit.SECONDS).text
        } catch (_: Exception) { "" }
        if (chineseText.isNotBlank()) return chineseText
        return try {
            Tasks.await(latin.process(image), 20, TimeUnit.SECONDS).text
        } catch (_: Exception) { "" }
    }
}
