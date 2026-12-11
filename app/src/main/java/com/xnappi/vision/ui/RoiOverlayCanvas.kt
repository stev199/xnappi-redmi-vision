package com.xnappi.vision.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.TargetCategory
import kotlin.math.hypot

private enum class DragMode {
    NONE,
    DRAW_NEW,
    MOVE_ROI,
    RESIZE_BR
}

@Composable
fun RoiOverlayCanvas(
    rois: List<RoiConfig>,
    selectedRoiId: Int?,
    drawRoiMode: Boolean,
    detections: List<DetectionBox>,
    activeCropRect: FloatArray?,
    onSelectRoi: (Int?) -> Unit,
    onAddRoi: (Float, Float, Float, Float) -> Unit,
    onUpdateRoi: (Int, Float, Float, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var draftStart by remember { mutableStateOf<Offset?>(null) }
    var draftEnd by remember { mutableStateOf<Offset?>(null) }
    var dragMode by remember { mutableStateOf(DragMode.NONE) }
    var draggingRoiId by remember { mutableStateOf<Int?>(null) }

    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 32f
            isAntiAlias = true
            isFakeBoldText = true
        }
    }
    val boxBgPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(215, 10, 14, 20)
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(drawRoiMode, rois) {
                detectTapGestures { tap ->
                    if (drawRoiMode) return@detectTapGestures
                    val nx = tap.x / size.width.coerceAtLeast(1)
                    val ny = tap.y / size.height.coerceAtLeast(1)
                    val hit = rois.lastOrNull { nx in it.x0..it.x1 && ny in it.y0..it.y1 }
                    onSelectRoi(hit?.id)
                }
            }
            .pointerInput(drawRoiMode, rois) {
                detectDragGestures(
                    onDragStart = { start ->
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val nx = (start.x / w).coerceIn(0f, 1f)
                        val ny = (start.y / h).coerceIn(0f, 1f)

                        if (drawRoiMode) {
                            dragMode = DragMode.DRAW_NEW
                            draftStart = Offset(nx, ny)
                            draftEnd = Offset(nx, ny)
                        } else {
                            // Check bottom-right resize handles first
                            val handleHit = rois.lastOrNull { r ->
                                hypot((nx - r.x1) * w, (ny - r.y1) * h) < 58f
                            }
                            if (handleHit != null) {
                                dragMode = DragMode.RESIZE_BR
                                draggingRoiId = handleHit.id
                                onSelectRoi(handleHit.id)
                            } else {
                                val insideHit = rois.lastOrNull { nx in it.x0..it.x1 && ny in it.y0..it.y1 }
                                if (insideHit != null) {
                                    dragMode = DragMode.MOVE_ROI
                                    draggingRoiId = insideHit.id
                                    onSelectRoi(insideHit.id)
                                } else {
                                    dragMode = DragMode.NONE
                                    draggingRoiId = null
                                }
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val dx = dragAmount.x / w
                        val dy = dragAmount.y / h

                        when (dragMode) {
                            DragMode.DRAW_NEW -> {
                                val cur = draftEnd ?: return@detectDragGestures
                                draftEnd = Offset(
                                    (cur.x + dx).coerceIn(0.01f, 0.99f),
                                    (cur.y + dy).coerceIn(0.01f, 0.99f)
                                )
                            }
                            DragMode.MOVE_ROI -> {
                                val target = rois.firstOrNull { it.id == draggingRoiId } ?: return@detectDragGestures
                                val rw = target.x1 - target.x0
                                val rh = target.y1 - target.y0
                                val nx0 = (target.x0 + dx).coerceIn(0.01f, 0.99f - rw)
                                val ny0 = (target.y0 + dy).coerceIn(0.01f, 0.99f - rh)
                                onUpdateRoi(target.id, nx0, ny0, nx0 + rw, ny0 + rh)
                            }
                            DragMode.RESIZE_BR -> {
                                val target = rois.firstOrNull { it.id == draggingRoiId } ?: return@detectDragGestures
                                val nx1 = (target.x1 + dx).coerceIn(target.x0 + 0.06f, 0.99f)
                                val ny1 = (target.y1 + dy).coerceIn(target.y0 + 0.06f, 0.99f)
                                onUpdateRoi(target.id, target.x0, target.y0, nx1, ny1)
                            }
                            DragMode.NONE -> Unit
                        }
                    },
                    onDragEnd = {
                        if (dragMode == DragMode.DRAW_NEW) {
                            val s = draftStart
                            val e = draftEnd
                            if (s != null && e != null && kotlin.math.abs(e.x - s.x) > 0.05f && kotlin.math.abs(e.y - s.y) > 0.05f) {
                                onAddRoi(s.x, s.y, e.x, e.y)
                            }
                        }
                        draftStart = null
                        draftEnd = null
                        dragMode = DragMode.NONE
                        draggingRoiId = null
                    },
                    onDragCancel = {
                        draftStart = null
                        draftEnd = null
                        dragMode = DragMode.NONE
                        draggingRoiId = null
                    }
                )
            }
    ) {
        val w = size.width
        val h = size.height

        // Draw ROIs
        rois.forEach { roi ->
            val baseColor = Color(roi.colorHex)
            val isSelected = roi.id == selectedRoiId
            val strokeColor = if (roi.enabled) baseColor else baseColor.copy(alpha = 0.35f)
            val fillAlpha = if (roi.enabled) (0.06f + roi.motionEnergy * 0.22f) else 0.02f

            val left = roi.x0 * w
            val top = roi.y0 * h
            val rw = (roi.x1 - roi.x0) * w
            val rh = (roi.y1 - roi.y0) * h

            drawRect(
                color = baseColor.copy(alpha = fillAlpha),
                topLeft = Offset(left, top),
                size = Size(rw, rh)
            )
            drawRect(
                color = strokeColor,
                topLeft = Offset(left, top),
                size = Size(rw, rh),
                style = Stroke(
                    width = if (isSelected) 5f else 3f,
                    pathEffect = if (roi.enabled) null else PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                )
            )

            // Bottom-right drag resize handle
            if (roi.enabled) {
                drawCircle(
                    color = strokeColor,
                    radius = if (isSelected) 14f else 10f,
                    center = Offset(roi.x1 * w, roi.y1 * h)
                )
            }

            // ROI Label
            val tag = "${roi.name} ${(roi.motionEnergy * 100).toInt()}%"
            val tw = labelPaint.measureText(tag)
            drawContext.canvas.nativeCanvas.apply {
                drawRect(left, (top - 36f).coerceAtLeast(0f), left + tw + 16f, top, boxBgPaint)
                drawText(tag, left + 8f, (top - 9f).coerceAtLeast(26f), labelPaint)
            }
        }

        // Draw active 50m telephoto crop indicator
        if (activeCropRect != null && activeCropRect.size >= 4) {
            val cl = activeCropRect[0] * w
            val ct = activeCropRect[1] * h
            val cw = (activeCropRect[2] - activeCropRect[0]) * w
            val ch = (activeCropRect[3] - activeCropRect[1]) * h
            drawRect(
                color = Color(0xFF22D3EE).copy(alpha = 0.75f),
                topLeft = Offset(cl, ct),
                size = Size(cw, ch),
                style = Stroke(
                    width = 2.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                )
            )
        }

        // Draft ROI while dragging
        val ds = draftStart
        val de = draftEnd
        if (ds != null && de != null) {
            val left = minOf(ds.x, de.x) * w
            val top = minOf(ds.y, de.y) * h
            val dw = kotlin.math.abs(de.x - ds.x) * w
            val dh = kotlin.math.abs(de.y - ds.y) * h
            drawRect(
                color = Color(0xFF38BDF8).copy(alpha = 0.18f),
                topLeft = Offset(left, top),
                size = Size(dw, dh)
            )
            drawRect(
                color = Color(0xFF38BDF8),
                topLeft = Offset(left, top),
                size = Size(dw, dh),
                style = Stroke(width = 4f)
            )
        }

        // Confirmed Person / Car / Animal bounding boxes
        detections.forEach { box ->
            val boxColor = when (box.category) {
                TargetCategory.PERSON -> Color(0xFF22C55E)
                TargetCategory.CAR -> Color(0xFF38BDF8)
                TargetCategory.ANIMAL -> Color(0xFFF59E0B)
            }
            val bl = box.x0 * w
            val bt = box.y0 * h
            val bw = (box.x1 - box.x0) * w
            val bh = (box.y1 - box.y0) * h

            drawRect(
                color = boxColor,
                topLeft = Offset(bl, bt),
                size = Size(bw, bh),
                style = Stroke(width = 5f)
            )
            val txt = "${box.category.label} ${(box.confidence * 100).toInt()}% · ~${box.estimatedMeters}m"
            val tw = labelPaint.measureText(txt)
            drawContext.canvas.nativeCanvas.apply {
                drawRect(bl, (bt - 38f).coerceAtLeast(0f), bl + tw + 18f, bt, boxBgPaint)
                drawText(txt, bl + 9f, (bt - 10f).coerceAtLeast(26f), labelPaint)
            }
        }
    }
}
