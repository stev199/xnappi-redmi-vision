package com.xnappi.vision.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.RoiConfig
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaCaptureManager(private val context: Context) {

    private var activeRecording: Recording? = null
    private var lastSavedVideoUri: String? = null

    fun renderAnnotatedSnapshot(
        source: Bitmap,
        boxes: List<DetectionBox>,
        rois: List<RoiConfig>
    ): Bitmap {
        val annotated = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(annotated)
        val w = annotated.width.toFloat()
        val h = annotated.height.toFloat()

        val roiPaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = (w * 0.003f).coerceAtLeast(2f)
            isAntiAlias = true
        }
        rois.filter { it.enabled }.forEach { roi ->
            roiPaint.color = roi.colorHex.toInt()
            canvas.drawRect(roi.x0 * w, roi.y0 * h, roi.x1 * w, roi.y1 * h, roiPaint)
        }

        val boxPaint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = (w * 0.005f).coerceAtLeast(3f)
            color = Color.parseColor("#22C55E")
            isAntiAlias = true
        }
        val bgPaint = Paint().apply {
            style = Paint.Style.FILL
            color = Color.argb(200, 10, 13, 18)
        }
        val textPaint = Paint().apply {
            color = Color.WHITE
            textSize = (w * 0.026f).coerceAtLeast(18f)
            isAntiAlias = true
        }

        boxes.forEach { b ->
            val left = b.x0 * w
            val top = b.y0 * h
            val right = b.x1 * w
            val bottom = b.y1 * h
            canvas.drawRect(left, top, right, bottom, boxPaint)

            val label = "${b.category.label} ${(b.confidence * 100).toInt()}% ~${b.estimatedMeters}m"
            val tw = textPaint.measureText(label)
            val th = textPaint.textSize + 10f
            val labelTop = (top - th).coerceAtLeast(0f)
            canvas.drawRect(left, labelTop, left + tw + 16f, labelTop + th, bgPaint)
            canvas.drawText(label, left + 8f, labelTop + textPaint.textSize, textPaint)
        }
        return annotated
    }

    fun saveSnapshotToGallery(bitmap: Bitmap, tag: String, quality: Int = 90): Uri? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val filename = "xnappi_${tag}_$stamp.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Xnappi")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(50, 100), out)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Throwable) {
            resolver.delete(uri, null, null)
            null
        }
    }

    fun bitmapToJpegBytes(bitmap: Bitmap, quality: Int = 82): ByteArray {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(50, 100), baos)
        return baos.toByteArray()
    }

    fun startOrExtendClipRecording(
        videoCapture: VideoCapture<Recorder>?,
        onClipFinished: (String?) -> Unit
    ): Boolean {
        if (videoCapture == null) return false
        if (activeRecording != null) return true

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "xnappi_event_$stamp.mp4"
        val contentValues = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Xnappi")
            }
        }
        val outputOptions = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues).build()

        return try {
            activeRecording = videoCapture.output
                .prepareRecording(context, outputOptions)
                .start(ContextCompat.getMainExecutor(context)) { event ->
                    when (event) {
                        is VideoRecordEvent.Finalize -> {
                            activeRecording = null
                            val outUri = if (!event.hasError()) {
                                event.outputResults.outputUri.toString()
                            } else {
                                null
                            }
                            lastSavedVideoUri = outUri
                            onClipFinished(outUri)
                        }
                    }
                }
            true
        } catch (_: Throwable) {
            activeRecording = null
            false
        }
    }

    fun stopClipRecording() {
        try {
            activeRecording?.stop()
        } catch (_: Throwable) {
            activeRecording = null
        }
    }

    fun isRecording(): Boolean = activeRecording != null
}
