package com.xnappi.vision.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import com.xnappi.vision.model.DetectionBox
import com.xnappi.vision.model.RoiConfig
import com.xnappi.vision.model.SensitivityProfile
import com.xnappi.vision.model.TargetCategory
import com.xnappi.vision.model.TrackTrail
import com.xnappi.vision.model.TripwireLine
import kotlin.math.hypot

private enum class DragMode {
    NONE,
    DRAW_NEW,
    MOVE_ROI,
    RESIZE_TL,
    RESIZE_TR,
    RESIZE_BL,
    RESIZE_BR,
    TRIPWIRE_P0,
    TRIPWIRE_P1
}

@Composable
fun RoiOverlayCanvas(
    rois: List<RoiConfig>,
    selectedRoiId: Int?,
    activeProfile: SensitivityProfile,
    drawRoiMode: Boolean,
    hideOverlays: Boolean,
    showAlignmentGuide: Boolean,
    heatmapBitmap: Bitmap?,
    heatmapEnabled: Boolean,
    heatmapAlpha: Float,
    tripwire: TripwireLine,
    showTrails: Boolean,
    trackTrails: List<TrackTrail>,
    detections: List<DetectionBox>,
    activeCropRect: FloatArray?,
    onSelectRoi: (Int?) -> Unit,
    onAddRoi: (Float, Float, Float, Float) -> Unit,
    onUpdateRoi: (Int, Float, Float, Float, Float) -> Unit,
    onUpdateTripwire: (Float, Float, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var draftStart by remember { mutableStateOf<Offset?>(null) }
    var draftEnd by remember { mutableStateOf<Offset?>(null) }
    var dragMode by remember { mutableStateOf(DragMode.NONE) }
    var draggingRoiId by remember { mutableStateOf<Int?>(null) }

    val curRois by rememberUpdatedState(rois)
    val curDrawMode by rememberUpdatedState(drawRoiMode)
    val curHideOverlays by rememberUpdatedState(hideOverlays)
    val curTripwire by rememberUpdatedState(tripwire)
    val curOnSelectRoi by rememberUpdatedState(onSelectRoi)
    val curOnAdd by rememberUpdatedState(onAddRoi)
    val curOnUpdateRoi by rememberUpdatedState(onUpdateRoi)
    val curOnUpdateTripwire by rememberUpdatedState(onUpdateTripwire)

    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 25f
            isAntiAlias = true
            isFakeBoldText = true
        }
    }
    val boxBgPaint = remember {
        Paint().apply {
            style = Paint.Style.FILL
            color = android.graphics.Color.argb(215, 7, 11, 18)
        }
    }
    val heatmapPaint = remember {
        Paint().apply {
            isFilterBitmap = true
            isAntiAlias = true
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (curHideOverlays) return@detectTapGestures
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val nx = (offset.x / w).coerceIn(0f, 1f)
                    val ny = (offset.y / h).coerceIn(0f, 1f)
                    val hit = curRois.lastOrNull { r -> nx in r.x0..r.x1 && ny in r.y0..r.y1 }
                    curOnSelectRoi(hit?.id)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        if (curHideOverlays) return@detectDragGestures
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val nx = (offset.x / w).coerceIn(0f, 1f)
                        val ny = (offset.y / h).coerceIn(0f, 1f)

                        if (curDrawMode) {
                            dragMode = DragMode.DRAW_NEW
                            draftStart = Offset(nx, ny)
                            draftEnd = Offset(nx, ny)
                            return@detectDragGestures
                        }

                        val tw = curTripwire
                        if (tw.enabled) {
                            if (hypot(nx - tw.x0, ny - tw.y0) < 0.06f) {
                                dragMode = DragMode.TRIPWIRE_P0
                                return@detectDragGestures
                            }
                            if (hypot(nx - tw.x1, ny - tw.y1) < 0.06f) {
                                dragMode = DragMode.TRIPWIRE_P1
                                return@detectDragGestures
                            }
                        }

                        val hr = 0.055f
                        for (r in curRois.reversed()) {
                            when {
                                hypot(nx - r.x0, ny - r.y0) < hr -> {
                                    dragMode = DragMode.RESIZE_TL
                                    draggingRoiId = r.id
                                    curOnSelectRoi(r.id)
                                    return@detectDragGestures
                                }
                                hypot(nx - r.x1, ny - r.y0) < hr -> {
                                    dragMode = DragMode.RESIZE_TR
                                    draggingRoiId = r.id
                                    curOnSelectRoi(r.id)
                                    return@detectDragGestures
                                }
                                hypot(nx - r.x0, ny - r.y1) < hr -> {
                                    dragMode = DragMode.RESIZE_BL
                                    draggingRoiId = r.id
                                    curOnSelectRoi(r.id)
                                    return@detectDragGestures
                                }
                                hypot(nx - r.x1, ny - r.y1) < hr -> {
                                    dragMode = DragMode.RESIZE_BR
                                    draggingRoiId = r.id
                                    curOnSelectRoi(r.id)
                                    return@detectDragGestures
                                }
                                nx in r.x0..r.x1 && ny in r.y0..r.y1 -> {
                                    dragMode = DragMode.MOVE_ROI
                                    draggingRoiId = r.id
                                    curOnSelectRoi(r.id)
                                    return@detectDragGestures
                                }
                            }
                        }
                        dragMode = DragMode.NONE
                        draggingRoiId = null
                    },
                    onDrag = { change, dragAmount ->
                        if (curHideOverlays || dragMode == DragMode.NONE) return@detectDragGestures
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val dx = dragAmount.x / w
                        val dy = dragAmount.y / h
                        val list = curRois
                        val tw = curTripwire

                        when (dragMode) {
                            DragMode.DRAW_NEW -> {
                                val end = draftEnd ?: return@detectDragGestures
                                draftEnd = Offset(
                                    (end.x + dx).coerceIn(0.01f, 0.99f),
                                    (end.y + dy).coerceIn(0.01f, 0.99f)
                                )
                            }
                            DragMode.MOVE_ROI -> {
                                val target = list.firstOrNull { it.id == draggingRoiId } ?: return@detectDragGestures
                                val rw = target.x1 - target.x0
                                val rh = target.y1 - target.y0
                                val nx0 = (target.x0 + dx).coerceIn(0.01f, 0.99f - rw)
                                val ny0 = (target.y0 + dy).coerceIn(0.01f, 0.99f - rh)
                                curOnUpdateRoi(target.id, nx0, ny0, nx0 + rw, ny0 + rh)
                            }
                            DragMode.RESIZE_TL -> {
                                val target = list.firstOrNull { it.id == draggingRoiId } ?: return@detectDragGestures
                                val nx0 = (target.x0 + dx).coerceIn(0.01f, target.x1 - 0.06f)
                                val ny0 = (target.y0 + dy).coerceIn(0.01f, target.y1 - 0.06f)
                                curOnUpdateRoi(target.id, nx0, ny0, target.x1, target.y1)
                            }
                            DragMode.RESIZE_TR -> {
                                val target = list.firstOrNull { it.id == draggingRoiId } ?: return@detectDragGestures
                                val nx1 = (target.x1 + dx).coerceIn(target.x0 + 0.06f, 0.99f)
                                val ny0 = (target.y0 + dy).coerceIn(0.01f, target.y1 - 0.06f)
                                curOnUpdateRoi(target.id, target.x0, ny0, nx1, target.y1)
                            }
                            DragMode.RESIZE_BL -> {
                                val target = list.firstOrNull { it.id == draggingRoiId } ?: return@detectDragGestures
                                val nx0 = (target.x0 + dx).coerceIn(0.01f, target.x1 - 0.06f)
                                val ny1 = (target.y1 + dy).coerceIn(target.y0 + 0.06f, 0.99f)
                                curOnUpdateRoi(target.id, nx0, target.y0, target.x1, ny1)
                            }
                            DragMode.RESIZE_BR -> {
                                val target = list.firstOrNull { it.id == draggingRoiId } ?: return@detectDragGestures
                                val nx1 = (target.x1 + dx).coerceIn(target.x0 + 0.06f, 0.99f)
                                val ny1 = (target.y1 + dy).coerceIn(target.y0 + 0.06f, 0.99f)
                                curOnUpdateRoi(target.id, target.x0, target.y0, nx1, ny1)
                            }
                            DragMode.TRIPWIRE_P0 -> {
                                curOnUpdateTripwire(tw.x0 + dx, tw.y0 + dy, tw.x1, tw.y1)
                            }
                            DragMode.TRIPWIRE_P1 -> {
                                curOnUpdateTripwire(tw.x0, tw.y0, tw.x1 + dx, tw.y1 + dy)
                            }
                            DragMode.NONE -> Unit
                        }
                    },
                    onDragEnd = {
                        if (dragMode == DragMode.DRAW_NEW) {
                            val s = draftStart
                            val e = draftEnd
                            if (s != null && e != null && kotlin.math.abs(e.x - s.x) > 0.05f && kotlin.math.abs(e.y - s.y) > 0.05f) {
                                curOnAdd(s.x, s.y, e.x, e.y)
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

        // Strict Zen Rule: When UI is hidden, ONLY detection bounding boxes render!
        if (!hideOverlays) {
            if (heatmapEnabled && heatmapBitmap != null && !heatmapBitmap.isRecycled) {
                heatmapPaint.alpha = (heatmapAlpha * 255).toInt().coerceIn(20, 255)
                drawContext.canvas.nativeCanvas.drawBitmap(
                    heatmapBitmap,
                    Rect(0, 0, heatmapBitmap.width, heatmapBitmap.height),
                    RectF(0f, 0f, w, h),
                    heatmapPaint
                )
            }

            rois.forEach { roi ->
                val baseColor = if (roi.isMask) Color(0xFFEF4444) else Color(roi.colorHex)
                val isSelected = roi.id == selectedRoiId
                val strokeColor = if (roi.enabled) baseColor else baseColor.copy(alpha = 0.30f)
                val fillAlpha = when {
                    !roi.enabled -> 0.01f
                    showAlignmentGuide && !roi.isMask -> 0.14f
                    roi.isMask -> 0.12f
                    else -> 0.04f + roi.motionEnergy * 0.18f
                }

                val left = roi.x0 * w
                val top = roi.y0 * h
                val right = roi.x1 * w
                val bottom = roi.y1 * h
                val rw = right - left
                val rh = bottom - top

                drawRoundRect(
                    color = baseColor.copy(alpha = fillAlpha),
                    topLeft = Offset(left, top),
                    size = Size(rw, rh),
                    cornerRadius = CornerRadius(10f, 10f)
                )
                drawRoundRect(
                    color = if (showAlignmentGuide && roi.enabled && !roi.isMask) Color(0xFF22D3EE) else strokeColor,
                    topLeft = Offset(left, top),
                    size = Size(rw, rh),
                    cornerRadius = CornerRadius(10f, 10f),
                    style = Stroke(
                        width = if (isSelected || (showAlignmentGuide && !roi.isMask)) 3.5f else 2f,
                        pathEffect = if (!roi.enabled || roi.isMask || (showAlignmentGuide && !roi.isMask)) {
                            PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                        } else null
                    )
                )

                if (roi.enabled) {
                    val handleRadius = if (isSelected) 11f else 6.5f
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(left, top))
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(right, top))
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(left, bottom))
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(right, bottom))
                    if (isSelected) {
                        drawCircle(color = Color.White, radius = 4.5f, center = Offset(left, top))
                        drawCircle(color = Color.White, radius = 4.5f, center = Offset(right, top))
                        drawCircle(color = Color.White, radius = 4.5f, center = Offset(left, bottom))
                        drawCircle(color = Color.White, radius = 4.5f, center = Offset(right, bottom))
                    }
                }

                val effSens = roi.effectiveSensitivity(activeProfile)
                val effConf = (roi.effectiveConfidence(activeProfile) * 100).toInt()
                val tag = when {
                    roi.isMask -> "${roi.name} [Mask]"
                    showAlignmentGuide && roi.enabled -> "ALIGN: ${roi.name} · ${effConf}%"
                    else -> "${roi.name} · S$effSens · ${effConf}% · ${roi.paceFps}Hz"
                }
                val tw = labelPaint.measureText(tag)
                drawContext.canvas.nativeCanvas.apply {
                    drawRoundRect(
                        left,
                        (top - 32f).coerceAtLeast(0f),
                        left + tw + 16f,
                        top,
                        8f,
                        8f,
                        boxBgPaint
                    )
                    drawText(tag, left + 8f, (top - 8f).coerceAtLeast(22f), labelPaint)
                }
            }

            if (tripwire.enabled) {
                val p0 = Offset(tripwire.x0 * w, tripwire.y0 * h)
                val p1 = Offset(tripwire.x1 * w, tripwire.y1 * h)
                drawLine(
                    color = Color(0xFFF43F5E),
                    start = p0,
                    end = p1,
                    strokeWidth = 4.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f))
                )
                drawCircle(color = Color(0xFFF43F5E), radius = 13f, center = p0)
                drawCircle(color = Color(0xFFF43F5E), radius = 13f, center = p1)
                val midX = (p0.x + p1.x) * 0.5f
                val midY = (p0.y + p1.y) * 0.5f
                val twLabel = "Tripwire (${tripwire.direction.label}) · ${tripwire.crossingCount}"
                val twWidth = labelPaint.measureText(twLabel)
                drawContext.canvas.nativeCanvas.apply {
                    drawRoundRect(
                        midX - twWidth * 0.5f - 8f,
                        midY - 36f,
                        midX + twWidth * 0.5f + 8f,
                        midY - 6f,
                        8f,
                        8f,
                        boxBgPaint
                    )
                    drawText(twLabel, midX - twWidth * 0.5f, midY - 12f, labelPaint)
                }
            }

            if (activeCropRect != null && activeCropRect.size >= 4) {
                val cl = activeCropRect[0] * w
                val ct = activeCropRect[1] * h
                val cw = (activeCropRect[2] - activeCropRect[0]) * w
                val ch = (activeCropRect[3] - activeCropRect[1]) * h
                drawRect(
                    color = Color(0xFF22D3EE).copy(alpha = 0.55f),
                    topLeft = Offset(cl, ct),
                    size = Size(cw, ch),
                    style = Stroke(
                        width = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    )
                )
            }

            val ds = draftStart
            val de = draftEnd
            if (ds != null && de != null) {
                val left = minOf(ds.x, de.x) * w
                val top = minOf(ds.y, de.y) * h
                val dw = kotlin.math.abs(de.x - ds.x) * w
                val dh = kotlin.math.abs(de.y - ds.y) * h
                drawRoundRect(
                    color = Color(0xFF38BDF8).copy(alpha = 0.16f),
                    topLeft = Offset(left, top),
                    size = Size(dw, dh),
                    cornerRadius = CornerRadius(10f, 10f)
                )
                drawRoundRect(
                    color = Color(0xFF38BDF8),
                    topLeft = Offset(left, top),
                    size = Size(dw, dh),
                    cornerRadius = CornerRadius(10f, 10f),
                    style = Stroke(width = 3.5f)
                )
            }

            if (showTrails) {
                trackTrails.forEach { trail ->
                    val trailColor = when (trail.category) {
                        TargetCategory.PERSON -> Color(0xFF10B981)
                        TargetCategory.CAR -> Color(0xFF38BDF8)
                        TargetCategory.ANIMAL -> Color(0xFFF59E0B)
                    }
                    for (i in 1 until trail.points.size) {
                        val prev = trail.points[i - 1]
                        val cur = trail.points[i]
                        val alpha = i.toFloat() / trail.points.size.toFloat()
                        drawLine(
                            color = trailColor.copy(alpha = alpha * 0.85f),
                            start = Offset(prev.first * w, prev.second * h),
                            end = Offset(cur.first * w, cur.second * h),
                            strokeWidth = 3.5f
                        )
                    }
                }
            }
        }

        // Confirmed Detection Boxes (ONLY element rendered when buttons are hidden!)
        detections.forEach { box ->
            val boxColor = when (box.category) {
                TargetCategory.PERSON -> Color(0xFF10B981)
                TargetCategory.CAR -> Color(0xFF38BDF8)
                TargetCategory.ANIMAL -> Color(0xFFF59E0B)
            }
            val bl = box.x0 * w
            val bt = box.y0 * h
            val bw = (box.x1 - box.x0) * w
            val bh = (box.y1 - box.y0) * h
            drawRoundRect(
                color = boxColor,
                topLeft = Offset(bl, bt),
                size = Size(bw, bh),
                cornerRadius = CornerRadius(8f, 8f),
                style = Stroke(width = 4.5f)
            )
            val idStr = if (box.trackId > 0) "#${box.trackId} " else ""
            val txt = "$idStr${box.category.label} ${(box.confidence * 100).toInt()}% · ~${box.estimatedMeters}m"
            val tw = labelPaint.measureText(txt)
            drawContext.canvas.nativeCanvas.apply {
                drawRoundRect(
                    bl,
                    (bt - 34f).coerceAtLeast(0f),
                    bl + tw + 18f,
                    bt,
                    8f,
                    8f,
                    boxBgPaint
                )
                drawText(txt, bl + 9f, (bt - 9f).coerceAtLeast(24f), labelPaint)
            }
        }
    }
}
