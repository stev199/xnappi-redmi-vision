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
import androidx.compose.runtime.rememberUpdatedState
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

    val labelPaint = remember {
        Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 26f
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
    val heatmapPaint = remember {
        Paint().apply {
            isFilterBitmap = true
            isAntiAlias = true
        }
    }

    val curRois by rememberUpdatedState(rois)
    val curSelectedId by rememberUpdatedState(selectedRoiId)
    val curTripwire by rememberUpdatedState(tripwire)
    val curDrawMode by rememberUpdatedState(drawRoiMode)
    val curHide by rememberUpdatedState(hideOverlays)
    val curOnSelect by rememberUpdatedState(onSelectRoi)
    val curOnAdd by rememberUpdatedState(onAddRoi)
    val curOnUpdateRoi by rememberUpdatedState(onUpdateRoi)
    val curOnUpdateTripwire by rememberUpdatedState(onUpdateTripwire)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { tap ->
                    if (curDrawMode || curHide) return@detectTapGestures
                    val nx = tap.x / size.width.coerceAtLeast(1)
                    val ny = tap.y / size.height.coerceAtLeast(1)
                    val hit = curRois.lastOrNull { nx in it.x0..it.x1 && ny in it.y0..it.y1 }
                    curOnSelect(hit?.id)
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        if (curHide) {
                            dragMode = DragMode.NONE
                            return@detectDragGestures
                        }
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val nx = (start.x / w).coerceIn(0f, 1f)
                        val ny = (start.y / h).coerceIn(0f, 1f)
                        val tw = curTripwire
                        val list = curRois
                        val selId = curSelectedId

                        if (curDrawMode) {
                            dragMode = DragMode.DRAW_NEW
                            draftStart = Offset(nx, ny)
                            draftEnd = Offset(nx, ny)
                        } else if (tw.enabled && hypot((nx - tw.x0) * w, (ny - tw.y0) * h) < 58f) {
                            dragMode = DragMode.TRIPWIRE_P0
                        } else if (tw.enabled && hypot((nx - tw.x1) * w, (ny - tw.y1) * h) < 58f) {
                            dragMode = DragMode.TRIPWIRE_P1
                        } else {
                            // Prioritize selected ROI for corner handles, then reverse draw order
                            val ordered = buildList {
                                list.firstOrNull { it.id == selId }?.let { add(it) }
                                list.asReversed().forEach { if (it.id != selId) add(it) }
                            }
                            val hitThreshold = 54f
                            var matchedMode = DragMode.NONE
                            var matchedId: Int? = null
                            for (r in ordered) {
                                when {
                                    hypot((nx - r.x0) * w, (ny - r.y0) * h) < hitThreshold -> {
                                        matchedMode = DragMode.RESIZE_TL
                                        matchedId = r.id
                                    }
                                    hypot((nx - r.x1) * w, (ny - r.y0) * h) < hitThreshold -> {
                                        matchedMode = DragMode.RESIZE_TR
                                        matchedId = r.id
                                    }
                                    hypot((nx - r.x0) * w, (ny - r.y1) * h) < hitThreshold -> {
                                        matchedMode = DragMode.RESIZE_BL
                                        matchedId = r.id
                                    }
                                    hypot((nx - r.x1) * w, (ny - r.y1) * h) < hitThreshold -> {
                                        matchedMode = DragMode.RESIZE_BR
                                        matchedId = r.id
                                    }
                                }
                                if (matchedId != null) break
                            }

                            if (matchedId != null) {
                                dragMode = matchedMode
                                draggingRoiId = matchedId
                                curOnSelect(matchedId)
                            } else {
                                val insideHit = ordered.firstOrNull { nx in it.x0..it.x1 && ny in it.y0..it.y1 }
                                if (insideHit != null) {
                                    dragMode = DragMode.MOVE_ROI
                                    draggingRoiId = insideHit.id
                                    curOnSelect(insideHit.id)
                                } else {
                                    dragMode = DragMode.NONE
                                    draggingRoiId = null
                                }
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (dragMode == DragMode.NONE) return@detectDragGestures
                        change.consume()
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val h = size.height.coerceAtLeast(1).toFloat()
                        val dx = dragAmount.x / w
                        val dy = dragAmount.y / h
                        val list = curRois
                        val tw = curTripwire

                        when (dragMode) {
                            DragMode.DRAW_NEW -> {
                                val cur = draftEnd ?: return@detectDragGestures
                                draftEnd = Offset(
                                    (cur.x + dx).coerceIn(0.01f, 0.99f),
                                    (cur.y + dy).coerceIn(0.01f, 0.99f)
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

        // Strict Zen Rule: When buttons are hidden (hideOverlays == true), ONLY detection bounding boxes render!
        if (!hideOverlays) {
            // 1. Live Motion Heatmap
            if (heatmapEnabled && heatmapBitmap != null && !heatmapBitmap.isRecycled) {
                heatmapPaint.alpha = (heatmapAlpha * 255).toInt().coerceIn(20, 255)
                drawContext.canvas.nativeCanvas.drawBitmap(
                    heatmapBitmap,
                    Rect(0, 0, heatmapBitmap.width, heatmapBitmap.height),
                    RectF(0f, 0f, w, h),
                    heatmapPaint
                )
            }

            // 2. Multi-ROIs with 4-corner resize handles + per-ROI pace & sensitivity labels
            rois.forEach { roi ->
                val baseColor = if (roi.isMask) Color(0xFFEF4444) else Color(roi.colorHex)
                val isSelected = roi.id == selectedRoiId
                val strokeColor = if (roi.enabled) baseColor else baseColor.copy(alpha = 0.35f)
                val fillAlpha = when {
                    !roi.enabled -> 0.02f
                    roi.isMask -> 0.14f
                    else -> 0.05f + roi.motionEnergy * 0.20f
                }

                val left = roi.x0 * w
                val top = roi.y0 * h
                val right = roi.x1 * w
                val bottom = roi.y1 * h
                val rw = right - left
                val rh = bottom - top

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
                        width = if (isSelected) 4.5f else 2.5f,
                        pathEffect = if (!roi.enabled || roi.isMask) PathEffect.dashPathEffect(floatArrayOf(12f, 10f)) else null
                    )
                )

                // 4-Corner Touch Resize Handles
                val handleRadius = if (isSelected) 12f else 7.5f
                if (roi.enabled) {
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(left, top))
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(right, top))
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(left, bottom))
                    drawCircle(color = strokeColor, radius = handleRadius, center = Offset(right, bottom))
                    if (isSelected) {
                        drawCircle(color = Color.White, radius = 5f, center = Offset(left, top))
                        drawCircle(color = Color.White, radius = 5f, center = Offset(right, top))
                        drawCircle(color = Color.White, radius = 5f, center = Offset(left, bottom))
                        drawCircle(color = Color.White, radius = 5f, center = Offset(right, bottom))
                    }
                }

                val effSens = roi.effectiveSensitivity(activeProfile)
                val tag = if (roi.isMask) {
                    "${roi.name} (Mask)"
                } else {
                    "${roi.name} · ${(roi.motionEnergy * 100).toInt()}% · S$effSens · ${roi.paceFps}Hz"
                }
                val tw = labelPaint.measureText(tag)
                drawContext.canvas.nativeCanvas.apply {
                    drawRect(left, (top - 32f).coerceAtLeast(0f), left + tw + 14f, top, boxBgPaint)
                    drawText(tag, left + 7f, (top - 7f).coerceAtLeast(22f), labelPaint)
                }
            }

            // 3. Virtual Tripwire Line
            if (tripwire.enabled) {
                val p0 = Offset(tripwire.x0 * w, tripwire.y0 * h)
                val p1 = Offset(tripwire.x1 * w, tripwire.y1 * h)
                drawLine(
                    color = Color(0xFFF43F5E),
                    start = p0,
                    end = p1,
                    strokeWidth = 5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f))
                )
                drawCircle(color = Color(0xFFF43F5E), radius = 14f, center = p0)
                drawCircle(color = Color(0xFFF43F5E), radius = 14f, center = p1)
                val midX = (p0.x + p1.x) * 0.5f
                val midY = (p0.y + p1.y) * 0.5f
                val twLabel = "Tripwire (${tripwire.direction.label}) · ${tripwire.crossingCount}"
                val twWidth = labelPaint.measureText(twLabel)
                drawContext.canvas.nativeCanvas.apply {
                    drawRect(midX - twWidth * 0.5f - 8f, midY - 36f, midX + twWidth * 0.5f + 8f, midY - 6f, boxBgPaint)
                    drawText(twLabel, midX - twWidth * 0.5f, midY - 12f, labelPaint)
                }
            }

            // 4. Active 50m zoom crop bracket
            if (activeCropRect != null && activeCropRect.size >= 4) {
                val cl = activeCropRect[0] * w
                val ct = activeCropRect[1] * h
                val cw = (activeCropRect[2] - activeCropRect[0]) * w
                val ch = (activeCropRect[3] - activeCropRect[1]) * h
                drawRect(
                    color = Color(0xFF22D3EE).copy(alpha = 0.7f),
                    topLeft = Offset(cl, ct),
                    size = Size(cw, ch),
                    style = Stroke(
                        width = 2.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    )
                )
            }

            // 5. Draft ROI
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

            // 6. Target Motion Trails
            if (showTrails) {
                trackTrails.forEach { trail ->
                    val trailColor = when (trail.category) {
                        TargetCategory.PERSON -> Color(0xFF22C55E)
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
                            strokeWidth = 4f
                        )
                    }
                }
            }
        }

        // 7. Confirmed Detection Boxes (ONLY element rendered when buttons/overlays are hidden!)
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
            val idStr = if (box.trackId > 0) "#${box.trackId} " else ""
            val txt = "$idStr${box.category.label} ${(box.confidence * 100).toInt()}% · ~${box.estimatedMeters}m"
            val tw = labelPaint.measureText(txt)
            drawContext.canvas.nativeCanvas.apply {
                drawRect(bl, (bt - 34f).coerceAtLeast(0f), bl + tw + 16f, bt, boxBgPaint)
                drawText(txt, bl + 8f, (bt - 8f).coerceAtLeast(24f), labelPaint)
            }
        }
    }
}
