package com.xnappi.vision.media

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.camera.video.FileDescriptorOutputOptions
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.PushSettings
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SaveLocationMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaCaptureManager(private val context: Context) {

    private var activeRecording: Recording? = null
    private var activePfd: ParcelFileDescriptor? = null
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
            color = Color.parseColor("#10B981")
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

    fun saveSnapshotToLocation(
        bitmap: Bitmap,
        tag: String,
        settings: PushSettings
    ): Uri? {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val filename = "camshield_${tag}_$stamp.jpg"
        val quality = settings.jpegQuality.coerceIn(50, 100)

        when (settings.saveLocationMode) {
            SaveLocationMode.CUSTOM_FOLDER -> {
                if (settings.customFolderUri.isNotBlank()) {
                    try {
                        val treeUri = Uri.parse(settings.customFolderUri)
                        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            DocumentsContract.getTreeDocumentId(treeUri)
                        )
                        val created = DocumentsContract.createDocument(
                            context.contentResolver,
                            parentDocUri,
                            "image/jpeg",
                            filename
                        )
                        if (created != null) {
                            context.contentResolver.openOutputStream(created)?.use { out ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                            }
                            return created
                        }
                    } catch (_: Throwable) {
                        // Fall through to app-private fallback if tree permission lapsed
                    }
                }
            }
            SaveLocationMode.APP_PRIVATE -> {
                return saveSnapshotPrivateFile(bitmap, filename, quality)
            }
            SaveLocationMode.DCIM_CAMERA, SaveLocationMode.PUBLIC_GALLERY -> {
                val relDir = if (settings.saveLocationMode == SaveLocationMode.DCIM_CAMERA) {
                    "${Environment.DIRECTORY_DCIM}/CamShield"
                } else {
                    "${Environment.DIRECTORY_PICTURES}/CamShield"
                }
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, relDir)
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    try {
                        resolver.openOutputStream(uri)?.use { out ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            values.clear()
                            values.put(MediaStore.Images.Media.IS_PENDING, 0)
                            resolver.update(uri, values, null, null)
                        }
                        return uri
                    } catch (_: Throwable) {
                        try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
                    }
                }
            }
        }
        return saveSnapshotPrivateFile(bitmap, filename, quality)
    }

    private fun saveSnapshotPrivateFile(bitmap: Bitmap, filename: String, quality: Int): Uri? {
        return try {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "CamShield")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, filename)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (_: Throwable) {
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
        settings: PushSettings,
        onClipFinished: (String?) -> Unit
    ): Boolean {
        if (videoCapture == null) return false
        if (activeRecording != null) return true

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "camshield_event_$stamp.mp4"

        var targetOutUriHint: String? = null
        val pendingRecording = when (settings.saveLocationMode) {
            SaveLocationMode.CUSTOM_FOLDER -> {
                var prepared: androidx.camera.video.PendingRecording? = null
                if (settings.customFolderUri.isNotBlank()) {
                    try {
                        val treeUri = Uri.parse(settings.customFolderUri)
                        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            DocumentsContract.getTreeDocumentId(treeUri)
                        )
                        val created = DocumentsContract.createDocument(
                            context.contentResolver,
                            parentDocUri,
                            "video/mp4",
                            name
                        )
                        if (created != null) {
                            val pfd = context.contentResolver.openFileDescriptor(created, "rw")
                            if (pfd != null) {
                                activePfd = pfd
                                targetOutUriHint = created.toString()
                                val fdOpts = FileDescriptorOutputOptions.Builder(pfd).build()
                                prepared = videoCapture.output.prepareRecording(context, fdOpts)
                            }
                        }
                    } catch (_: Throwable) {
                        closeActivePfd()
                    }
                }
                prepared ?: preparePrivateFileRecording(videoCapture, name).also { targetOutUriHint = it.second }.first
            }
            SaveLocationMode.APP_PRIVATE -> {
                val (prep, uriStr) = preparePrivateFileRecording(videoCapture, name)
                targetOutUriHint = uriStr
                prep
            }
            SaveLocationMode.DCIM_CAMERA, SaveLocationMode.PUBLIC_GALLERY -> {
                val relDir = if (settings.saveLocationMode == SaveLocationMode.DCIM_CAMERA) {
                    "${Environment.DIRECTORY_DCIM}/CamShield"
                } else {
                    "${Environment.DIRECTORY_MOVIES}/CamShield"
                }
                val contentValues = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, relDir)
                    }
                }
                val outputOptions = MediaStoreOutputOptions.Builder(
                    context.contentResolver,
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                ).setContentValues(contentValues).build()
                videoCapture.output.prepareRecording(context, outputOptions)
            }
        } ?: return false

        return try {
            activeRecording = pendingRecording.start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Finalize -> {
                        activeRecording = null
                        closeActivePfd()
                        val outUri = if (!event.hasError()) {
                            val u = event.outputResults.outputUri
                            if (u != Uri.EMPTY) u.toString() else targetOutUriHint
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
            closeActivePfd()
            false
        }
    }

    private fun preparePrivateFileRecording(
        videoCapture: VideoCapture<Recorder>,
        filename: String
    ): Pair<androidx.camera.video.PendingRecording?, String?> {
        return try {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "CamShield")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, filename)
            val opts = FileOutputOptions.Builder(file).build()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
            Pair(videoCapture.output.prepareRecording(context, opts), uri)
        } catch (_: Throwable) {
            Pair(null, null)
        }
    }

    private fun closeActivePfd() {
        try {
            activePfd?.close()
        } catch (_: Throwable) {}
        activePfd = null
    }

    fun stopClipRecording() {
        try {
            activeRecording?.stop()
        } catch (_: Throwable) {
            activeRecording = null
            closeActivePfd()
        }
    }

    fun loadBitmapFromUri(uriStr: String?, maxDim: Int = 1024): Bitmap? {
        if (uriStr.isNullOrBlank()) return null
        return try {
            val uri = Uri.parse(uriStr)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w > maxDim || h > maxDim) {
                while ((w / sample) > maxDim * 2 || (h / sample) > maxDim * 2) {
                    sample *= 2
                }
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun loadVideoThumbnail(uriStr: String?): Bitmap? {
        if (uriStr.isNullOrBlank()) return null
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, Uri.parse(uriStr))
            mmr.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            try { mmr.release() } catch (_: Throwable) {}
        }
    }

    fun isRecording(): Boolean = activeRecording != null
}
