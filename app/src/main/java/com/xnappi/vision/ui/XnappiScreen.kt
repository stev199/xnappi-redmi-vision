package com.xnappi.vision.ui

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.util.Range
import android.util.Size
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.AnalysisResolution
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.FeedSource
import com.xnappi.vision.model.HeatmapPalette
import com.xnappi.vision.model.TripwireDirection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

private enum class ActiveSheet {
    NONE,
    ROIS,
    HARDWARE,
    PUSH,
    EVENTS
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XnappiScreen(viewModel: XnappiViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()

    var hasCamPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var activeSheet by remember { mutableStateOf(ActiveSheet.NONE) }
    var inspectedEvent by remember { mutableStateOf<DetectionEvent?>(null) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasCamPerm = grants[Manifest.permission.CAMERA] == true
    }

    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Throwable) {}
            viewModel.selectTestVideoUri(uri)
        }
    }

    LaunchedEffect(Unit) {
        val needed = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permLauncher.launch(missing.toTypedArray())
        }
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearStatusMessage()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07090C))
            .safeDrawingPadding()
    ) {
        // 1. Live Feed Surface + Pixel-Aligned Overlay Canvas
        if (state.feedSource == FeedSource.CAMERA) {
            if (hasCamPerm) {
                CameraPreviewSurface(
                    digitalZoom = state.digitalZoomRatio,
                    torchEnabled = state.torchEnabled,
                    cameraTargetFps = state.cameraProfile.cameraTargetFps,
                    analysisResolution = state.cameraProfile.analysisResolution,
                    useFrontCamera = state.cameraProfile.useFrontCamera,
                    exposureEv = state.cameraProfile.exposureEv,
                    enableVideoCapture = state.pushSettings.saveVideoClips,
                    onAttachVideoCapture = { viewModel.attachVideoCapture(it) },
                    onAnalyzeImage = { viewModel.analyzeCameraImage(it) },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Camera permission required for 50m Live Vision",
                        color = Color.White,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) }
                    ) {
                        Text("Grant Camera Permission")
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { viewModel.switchFeedSource(FeedSource.VIDEO_TEST) }) {
                        Text("Open Video Test Scenario", color = Color(0xFF38BDF8))
                    }
                }
            }

            RoiOverlayCanvas(
                rois = state.rois,
                selectedRoiId = state.selectedRoiId,
                activeProfile = state.activeProfile,
                drawRoiMode = state.drawRoiMode,
                hideOverlays = state.hideAllUi,
                heatmapBitmap = state.heatmapBitmap,
                heatmapEnabled = state.heatmapEnabled,
                heatmapAlpha = state.heatmapAlpha,
                tripwire = state.tripwire,
                showTrails = state.showTrails,
                trackTrails = state.trackTrails,
                detections = state.detections,
                activeCropRect = state.activeCropRect,
                onSelectRoi = { viewModel.selectRoi(it) },
                onAddRoi = { x0, y0, x1, y1 -> viewModel.addRoi(x0, y0, x1, y1) },
                onUpdateRoi = { id, x0, y0, x1, y1 -> viewModel.updateRoiGeometry(id, x0, y0, x1, y1) },
                onUpdateTripwire = { x0, y0, x1, y1 -> viewModel.updateTripwireEndpoints(x0, y0, x1, y1) },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val bmp = state.videoFrame
            val aspect = (state.videoPlayback.videoWidth.toFloat() /
                state.videoPlayback.videoHeight.coerceAtLeast(1)).coerceIn(0.45f, 2.2f)
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                val maxW = maxWidth
                val maxH = maxHeight
                val boxModifier = if (maxW / aspect <= maxH) {
                    Modifier.width(maxW).aspectRatio(aspect)
                } else {
                    Modifier.height(maxH).aspectRatio(aspect)
                }
                Box(modifier = boxModifier) {
                    if (bmp != null && !bmp.isRecycled) {
                        val imageBmp = remember(bmp) { bmp.asImageBitmap() }
                        Image(
                            bitmap = imageBmp,
                            contentDescription = "Video Test Preview",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Starting high-FPS video decoder...", color = Color(0xFF94A3B8))
                        }
                    }

                    RoiOverlayCanvas(
                        rois = state.rois,
                        selectedRoiId = state.selectedRoiId,
                        activeProfile = state.activeProfile,
                        drawRoiMode = state.drawRoiMode,
                        hideOverlays = state.hideAllUi,
                        heatmapBitmap = state.heatmapBitmap,
                        heatmapEnabled = state.heatmapEnabled,
                        heatmapAlpha = state.heatmapAlpha,
                        tripwire = state.tripwire,
                        showTrails = state.showTrails,
                        trackTrails = state.trackTrails,
                        detections = state.detections,
                        activeCropRect = state.activeCropRect,
                        onSelectRoi = { viewModel.selectRoi(it) },
                        onAddRoi = { x0, y0, x1, y1 -> viewModel.addRoi(x0, y0, x1, y1) },
                        onUpdateRoi = { id, x0, y0, x1, y1 -> viewModel.updateRoiGeometry(id, x0, y0, x1, y1) },
                        onUpdateTripwire = { x0, y0, x1, y1 -> viewModel.updateTripwireEndpoints(x0, y0, x1, y1) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // 2. When UI is hidden: ONLY detection boxes render + single tiny unhide icon
        if (state.hideAllUi) {
            IconButton(
                onClick = { viewModel.toggleHideAllUi() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .clip(CircleShape)
                    .background(Color(0x550A0D12))
                    .testTag("btn_toggle_ui")
            ) {
                Icon(
                    Icons.Default.Visibility,
                    contentDescription = "Show Controls",
                    tint = Color.White.copy(alpha = 0.85f)
                )
            }
        } else {
            // 3. Full Tactical Top HUD + Live CPU/GPU Usage Telemetry Bar
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color(0xD90A0D12))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Xnappi",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                modifier = Modifier.testTag("app_title")
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "P:${state.personCount} C:${state.carCount} A:${state.animalCount}",
                                color = Color(0xFF34D399),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { viewModel.resetDetectionCounters() }
                            )
                        }
                        val chipText = state.chipsetInfo?.let {
                            val tag = if (it.isRedmiNote10Pro) "RN10Pro · SD732G" else it.socName
                            "$tag · ${it.activeDelegate.label} · Saved ${state.cpuSavedPct}% AI"
                        } ?: "Benchmarking Rust + TFLite..."
                        Text(
                            text = chipText,
                            color = Color(0xFF94A3B8),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.isRecordingClip) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF7F1D1D))
                                    .padding(horizontal = 6.dp, vertical = 3.dp)
                            ) {
                                Icon(
                                    Icons.Default.FiberManualRecord,
                                    contentDescription = "Recording",
                                    tint = Color(0xFFEF4444),
                                    modifier = Modifier.size(11.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text("REC", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "Feed ${state.fps.toInt()} · Proc ${state.processingFps.toInt()} FPS",
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "R:${"%.1f".format(state.stage1Ms)}ms AI:${"%.0f".format(state.inferenceMs)}ms",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }

                        IconButton(
                            onClick = { viewModel.toggleHideAllUi() },
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF1E293B))
                                .testTag("btn_toggle_ui")
                        ) {
                            Icon(
                                Icons.Default.VisibilityOff,
                                contentDescription = "Hide All Controls",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Live CPU / GPU / RAM / Thermal Telemetry Strip
                val tel = state.telemetry
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFF111827))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("telemetry_bar"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val mhzText = if (tel.cpuFreqMhz > 0) " (${tel.cpuFreqMhz}MHz)" else ""
                    Text(
                        text = "CPU ${tel.cpuUsagePct}%$mhzText",
                        color = if (tel.cpuUsagePct > 75) Color(0xFFFCA5A5) else Color(0xFF38BDF8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "GPU ${tel.gpuUsagePct}% (${tel.gpuSource})",
                        color = Color(0xFFA78BFA),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "RAM ${tel.ramUsedMb}MB",
                        color = Color(0xFF94A3B8),
                        fontSize = 10.sp
                    )
                    Text(
                        text = "${"%.1f".format(tel.batteryTempC)}°C · ${tel.batteryPct}%",
                        color = if (tel.batteryTempC > 41f) Color(0xFFF59E0B) else Color(0xFF34D399),
                        fontSize = 10.sp
                    )
                }

                if (state.isCalibrating) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { state.calibrationProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFFF59E0B),
                        trackColor = Color(0xFF1E293B)
                    )
                }

                if (state.showTransferReady && state.feedSource == FeedSource.VIDEO_TEST) {
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        color = Color(0xFF0F2942),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Color(0xFF38BDF8), RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Video Calibration Ready (${state.videoProfile.sensitivity}%)",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Apply calibrated thresholds & ROIs to live camera",
                                    color = Color(0xFFBAE6FD),
                                    fontSize = 10.sp
                                )
                            }
                            Button(
                                onClick = { viewModel.transferVideoCalibrationToCamera() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                            ) {
                                Text("Transfer", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // 4. Bottom Compact Control Deck
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0xEB0A0D12))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                // Selected ROI quick bar
                state.selectedRoi?.let { sel ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF131C2B))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${sel.name}: S${sel.effectiveSensitivity(state.activeProfile)}% · ${sel.paceFps}Hz · ${if (sel.isMask) "Mask" else "Watch"}",
                            color = Color(0xFFE2E8F0),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { activeSheet = ActiveSheet.ROIS },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("Edit ROI", fontSize = 11.sp, color = Color(0xFF38BDF8))
                        }
                        TextButton(
                            onClick = { viewModel.selectRoi(null) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("Done", fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                    }
                }

                // Video Test Playback & Seek Bar
                if (state.feedSource == FeedSource.VIDEO_TEST) {
                    val vp = state.videoPlayback
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF111827))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { viewModel.toggleVideoPlayPause() },
                                    modifier = Modifier
                                        .size(30.dp)
                                        .testTag("btn_video_play_pause")
                                ) {
                                    Icon(
                                        if (vp.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = "Play Pause",
                                        tint = Color(0xFF38BDF8),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.stepVideoFrame() },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.SkipNext, contentDescription = "Step", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { viewModel.toggleVideoLoop() },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Loop,
                                        contentDescription = "Loop",
                                        tint = if (vp.loopEnabled) Color(0xFF34D399) else Color(0xFF64748B),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        val nextSpd = when {
                                            vp.speedMultiplier < 0.8f -> 1.0f
                                            vp.speedMultiplier < 1.3f -> 1.5f
                                            vp.speedMultiplier < 1.8f -> 2.0f
                                            else -> 0.5f
                                        }
                                        viewModel.setVideoSpeed(nextSpd)
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("${vp.speedMultiplier}x", fontSize = 11.sp, color = Color(0xFFF59E0B))
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = {
                                        try {
                                            videoPicker.launch(arrayOf("video/*"))
                                        } catch (_: Throwable) {
                                            Toast.makeText(context, "No video picker available on device", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("Pick MP4", fontSize = 11.sp, color = Color(0xFF38BDF8))
                                }
                                TextButton(
                                    onClick = { viewModel.selectTestVideoUri(null) },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("Sim", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                }
                                TextButton(
                                    onClick = { viewModel.transferVideoCalibrationToCamera() },
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("Transfer", fontSize = 11.sp, color = Color(0xFF34D399))
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${vp.decoderBackend} · ${formatDurationMs(vp.positionMs)}/${formatDurationMs(vp.durationMs)}",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                            Spacer(Modifier.width(8.dp))
                            Slider(
                                value = vp.positionMs.toFloat().coerceIn(0f, vp.durationMs.coerceAtLeast(100L).toFloat()),
                                onValueChange = { viewModel.seekVideoTo(it.toLong()) },
                                valueRange = 0f..vp.durationMs.coerceAtLeast(100L).toFloat(),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(22.dp)
                            )
                        }
                    }
                }

                // Row 1: Target classes + Feed Source Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = state.activeProfile.detectPerson,
                            onClick = { viewModel.updateActiveProfile { it.copy(detectPerson = !it.detectPerson) } },
                            label = { Text("Person", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF065F46),
                                selectedLabelColor = Color.White
                            )
                        )
                        FilterChip(
                            selected = state.activeProfile.detectCar,
                            onClick = { viewModel.updateActiveProfile { it.copy(detectCar = !it.detectCar) } },
                            label = { Text("Car", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF075985),
                                selectedLabelColor = Color.White
                            )
                        )
                        FilterChip(
                            selected = state.activeProfile.detectAnimal,
                            onClick = { viewModel.updateActiveProfile { it.copy(detectAnimal = !it.detectAnimal) } },
                            label = { Text("Animal", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF92400E),
                                selectedLabelColor = Color.White
                            )
                        )
                    }

                    FilterChip(
                        selected = state.feedSource == FeedSource.VIDEO_TEST,
                        onClick = {
                            val next = if (state.feedSource == FeedSource.CAMERA) {
                                FeedSource.VIDEO_TEST
                            } else {
                                FeedSource.CAMERA
                            }
                            viewModel.switchFeedSource(next)
                        },
                        label = {
                            Text(
                                text = if (state.feedSource == FeedSource.CAMERA) "Video Test" else "Live Cam",
                                fontSize = 11.sp
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF4C1D95),
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.testTag("btn_switch_source")
                    )
                }

                // Row 2: Quick Overlays & Functions
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = state.heatmapEnabled,
                        onClick = { viewModel.toggleHeatmap() },
                        label = { Text("Heat", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF9A3412),
                            selectedLabelColor = Color(0xFFFED7AA)
                        )
                    )
                    FilterChip(
                        selected = state.tripwire.enabled,
                        onClick = { viewModel.toggleTripwire() },
                        label = { Text("Tripwire", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF881337),
                            selectedLabelColor = Color(0xFFFDA4AF)
                        )
                    )
                    FilterChip(
                        selected = state.showTrails,
                        onClick = { viewModel.toggleShowTrails() },
                        label = { Text("Trails", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF164E63),
                            selectedLabelColor = Color(0xFFA5F3FC)
                        )
                    )
                    FilterChip(
                        selected = state.activeProfile.autoNightBoost,
                        onClick = { viewModel.updateActiveProfile { it.copy(autoNightBoost = !it.autoNightBoost) } },
                        label = { Text("Night", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF312E81),
                            selectedLabelColor = Color(0xFFC7D2FE)
                        )
                    )
                    FilterChip(
                        selected = state.activeProfile.enableDualScaleScan,
                        onClick = { viewModel.updateActiveProfile { it.copy(enableDualScaleScan = !it.enableDualScaleScan) } },
                        label = { Text("50m Scan", fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFF065F46),
                            selectedLabelColor = Color(0xFFA7F3D0)
                        )
                    )
                    FilterChip(
                        selected = false,
                        onClick = { viewModel.captureManualSnapshot() },
                        label = { Text("Snap", fontSize = 11.sp) }
                    )
                }

                // Row 3: Sensitivity Slider (targets selected independent ROI OR Global) + Auto-Calib
                val sel = state.selectedRoi
                val editingSelectedRoi = sel != null && !sel.isMask && !sel.useGlobalConfig
                val currentSens = if (editingSelectedRoi) sel!!.sensitivity else state.activeProfile.sensitivity
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (editingSelectedRoi) "${sel!!.name.take(5)} $currentSens%" else "Sens $currentSens%",
                        color = Color(0xFFE2E8F0),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.width(74.dp)
                    )
                    Slider(
                        value = currentSens.toFloat(),
                        onValueChange = { v ->
                            val clamped = v.toInt().coerceIn(1, 100)
                            if (editingSelectedRoi) {
                                viewModel.updateRoiConfig(sel!!.id) { it.copy(sensitivity = clamped) }
                            } else {
                                viewModel.updateActiveProfile {
                                    it.copy(sensitivity = clamped, calibratedFrom = "Manual")
                                }
                            }
                        },
                        valueRange = 1f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF38BDF8),
                            activeTrackColor = Color(0xFF38BDF8)
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { viewModel.startAutoCalibration() },
                        modifier = Modifier.testTag("btn_auto_calib")
                    ) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp), tint = Color(0xFFF59E0B))
                        Spacer(Modifier.width(4.dp))
                        Text("Auto", fontSize = 12.sp, color = Color(0xFFF59E0B))
                    }
                }

                // Row 4: Primary Action Deck
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { viewModel.toggleArmed() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isArmed) Color(0xFF059669) else Color(0xFF334155)
                        ),
                        modifier = Modifier.testTag("btn_arm")
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (state.isArmed) "Armed" else "Paused", fontSize = 12.sp)
                    }

                    IconButton(
                        onClick = { viewModel.toggleDrawRoiMode() },
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (state.drawRoiMode) Color(0xFF0284C7) else Color(0xFF1E293B))
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Draw ROI", tint = Color.White)
                    }

                    IconButton(onClick = { viewModel.toggleTorch() }) {
                        Icon(
                            if (state.torchEnabled) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                            contentDescription = "Torch",
                            tint = if (state.torchEnabled) Color(0xFFFBBF24) else Color(0xFFCBD5E1)
                        )
                    }

                    IconButton(
                        onClick = { activeSheet = ActiveSheet.ROIS },
                        modifier = Modifier.testTag("btn_sheet_rois")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "ROIs & Heat", tint = Color(0xFFCBD5E1))
                    }

                    IconButton(
                        onClick = { activeSheet = ActiveSheet.HARDWARE },
                        modifier = Modifier.testTag("btn_sheet_hardware")
                    ) {
                        Icon(Icons.Default.Memory, contentDescription = "Cam, FPS & Hardware", tint = Color(0xFFCBD5E1))
                    }

                    IconButton(onClick = { activeSheet = ActiveSheet.PUSH }) {
                        Icon(Icons.Default.Notifications, contentDescription = "Push & Clips", tint = Color(0xFFCBD5E1))
                    }

                    IconButton(onClick = { activeSheet = ActiveSheet.EVENTS }) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "Events", tint = Color(0xFFCBD5E1))
                    }
                }
            }
        }

        if (activeSheet != ActiveSheet.NONE) {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = ActiveSheet.NONE },
                containerColor = Color(0xFF111827),
                contentColor = Color.White
            ) {
                when (activeSheet) {
                    ActiveSheet.ROIS -> RoiAndHeatSheet(viewModel = viewModel, state = state)
                    ActiveSheet.HARDWARE -> HardwareSheet(viewModel = viewModel, state = state)
                    ActiveSheet.PUSH -> PushRecordingSheet(viewModel = viewModel, state = state)
                    ActiveSheet.EVENTS -> EventsSheet(
                        viewModel = viewModel,
                        state = state,
                        onInspectEvent = { inspectedEvent = it }
                    )
                    ActiveSheet.NONE -> Unit
                }
            }
        }

        inspectedEvent?.let { ev ->
            AlertDialog(
                onDismissRequest = { inspectedEvent = null },
                containerColor = Color(0xFF111827),
                titleContentColor = Color.White,
                textContentColor = Color(0xFFCBD5E1),
                title = { Text("${ev.category.label} · ${(ev.confidence * 100).toInt()}% (~${ev.estimatedMeters}m)") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Zone: ${ev.roiName} · Source: ${ev.source}")
                        if (ev.imageUri != null) {
                            Text("Snapshot saved: ${ev.imageUri}", fontSize = 11.sp, color = Color(0xFF34D399))
                        }
                        if (ev.videoUri != null) {
                            Text("MP4 Clip saved: ${ev.videoUri}", fontSize = 11.sp, color = Color(0xFF38BDF8))
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { inspectedEvent = null }) {
                        Text("Close")
                    }
                }
            )
        }
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%02d:%02d".format(min, sec)
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
private fun CameraPreviewSurface(
    digitalZoom: Float,
    torchEnabled: Boolean,
    cameraTargetFps: Int,
    analysisResolution: AnalysisResolution,
    useFrontCamera: Boolean,
    exposureEv: Int,
    enableVideoCapture: Boolean,
    onAttachVideoCapture: (VideoCapture<Recorder>?) -> Unit,
    onAnalyzeImage: (androidx.camera.core.ImageProxy) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var providerRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var analysisRef by remember { mutableStateOf<ImageAnalysis?>(null) }

    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    LaunchedEffect(digitalZoom, cameraRef) {
        try {
            cameraRef?.cameraControl?.setZoomRatio(digitalZoom)
        } catch (_: Throwable) {}
    }

    LaunchedEffect(torchEnabled, cameraRef) {
        try {
            cameraRef?.cameraControl?.enableTorch(torchEnabled)
        } catch (_: Throwable) {}
    }

    LaunchedEffect(exposureEv, cameraRef) {
        try {
            val cam = cameraRef ?: return@LaunchedEffect
            val range = cam.cameraInfo.exposureState.exposureCompensationRange
            val idx = exposureEv.coerceIn(range.lower, range.upper)
            cam.cameraControl.setExposureCompensationIndex(idx)
        } catch (_: Throwable) {}
    }

    LaunchedEffect(cameraTargetFps, analysisResolution, useFrontCamera, enableVideoCapture) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = try {
                future.get()
            } catch (_: Throwable) {
                return@addListener
            }

            val fpsRange = pickClosestFpsRange(context, cameraTargetFps, useFrontCamera)

            val previewBuilder = Preview.Builder()
            try {
                if (fpsRange != null) {
                    Camera2Interop.Extender(previewBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                }
            } catch (_: Throwable) {}

            val preview = previewBuilder.build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val resSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(analysisResolution.width, analysisResolution.height),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                ).build()

            val analysisBuilder = ImageAnalysis.Builder()
                .setResolutionSelector(resSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)

            try {
                if (fpsRange != null) {
                    Camera2Interop.Extender(analysisBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                }
            } catch (_: Throwable) {}

            providerRef = provider
            val analysis = analysisBuilder.build().also { ia ->
                analysisRef = ia
                ia.setAnalyzer(executor) { proxy ->
                    onAnalyzeImage(proxy)
                }
            }

            val videoCapture = if (enableVideoCapture) {
                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            Quality.HD,
                            FallbackStrategy.higherQualityOrLowerThan(Quality.SD)
                        )
                    )
                    .build()
                VideoCapture.withOutput(recorder).also { onAttachVideoCapture(it) }
            } else {
                onAttachVideoCapture(null)
                null
            }

            try {
                provider.unbindAll()
                val desired = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val selector = if (provider.hasCamera(desired)) {
                    desired
                } else if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                cameraRef = if (videoCapture != null) {
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis, videoCapture)
                } else {
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                }
            } catch (_: Throwable) {
                try {
                    provider.unbindAll()
                    cameraRef = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                } catch (_: Throwable) {}
            }
        }, ContextCompat.getMainExecutor(context))
    }

    DisposableEffect(Unit) {
        onDispose {
            try { analysisRef?.clearAnalyzer() } catch (_: Throwable) {}
            try { providerRef?.unbindAll() } catch (_: Throwable) {}
            try { executor.shutdown() } catch (_: Throwable) {}
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { previewView }
    )
}

private fun pickClosestFpsRange(
    context: android.content.Context,
    targetFps: Int,
    useFront: Boolean
): Range<Int>? {
    return try {
        val mgr = context.getSystemService(android.content.Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val desiredFacing = if (useFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        for (id in mgr.cameraIdList) {
            val chars = mgr.getCameraCharacteristics(id)
            if (chars.get(CameraCharacteristics.LENS_FACING) == desiredFacing) {
                val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: continue
                return ranges.minByOrNull { r ->
                    kotlin.math.abs(r.upper - targetFps) * 2 + kotlin.math.abs(r.lower - targetFps)
                }
            }
        }
        null
    } catch (_: Throwable) {
        null
    }
}

@Composable
private fun RoiAndHeatSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Multi-ROIs, Per-Zone Rules & Heat", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Row {
                TextButton(onClick = { viewModel.addRoi(0.22f, 0.25f, 0.72f, 0.75f, isMask = false) }) {
                    Text("+ Watch")
                }
                TextButton(onClick = { viewModel.addRoi(0.20f, 0.20f, 0.48f, 0.48f, isMask = true) }) {
                    Text("+ Mask", color = Color(0xFFF87171))
                }
            }
        }

        // Heatmap Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Heatmap:", fontSize = 12.sp, color = Color(0xFF94A3B8))
            HeatmapPalette.values().forEach { pal ->
                FilterChip(
                    selected = state.heatmapPalette == pal,
                    onClick = { viewModel.setHeatmapPalette(pal) },
                    label = { Text(pal.label, fontSize = 11.sp) }
                )
            }
        }
        Text("Heat Opacity (${(state.heatmapAlpha * 100).toInt()}%)", fontSize = 12.sp, color = Color(0xFF94A3B8))
        Slider(
            value = state.heatmapAlpha,
            onValueChange = { viewModel.setHeatmapAlpha(it) },
            valueRange = 0.20f..1.0f
        )

        if (state.tripwire.enabled) {
            Text("Tripwire Direction & Count (${state.tripwire.crossingCount})", fontSize = 12.sp, color = Color(0xFFFDA4AF))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TripwireDirection.values().forEach { dir ->
                        FilterChip(
                            selected = state.tripwire.direction == dir,
                            onClick = { viewModel.setTripwireDirection(dir) },
                            label = { Text(dir.label, fontSize = 11.sp) }
                        )
                    }
                }
                TextButton(onClick = { viewModel.resetTripwireCounter() }) {
                    Text("Reset")
                }
            }
        }

        if (state.lastCalibResult != null) {
            OutlinedButton(
                onClick = { viewModel.applyCalibrationToAllRois() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            ) {
                Text("Apply Auto-Calib (S${state.lastCalibResult.recommendedSensitivity}%) to All Watch ROIs", fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(6.dp))
        state.rois.forEach { roi ->
            val isSelected = roi.id == state.selectedRoiId
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isSelected) Color(0xFF1A2639) else Color(0xFF1E293B))
                    .border(
                        width = if (isSelected) 1.5.dp else 0.dp,
                        color = if (isSelected) Color(0xFF38BDF8) else Color.Transparent,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { viewModel.selectRoi(roi.id) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (roi.isMask) "${roi.name} (Ignore Mask)" else roi.name,
                            fontWeight = FontWeight.SemiBold,
                            color = if (roi.isMask) Color(0xFFFCA5A5) else Color.White,
                            fontSize = 13.sp
                        )
                        Text(
                            "Area ${((roi.x1 - roi.x0) * (roi.y1 - roi.y0) * 100).toInt()}% · Heat ${(roi.motionEnergy * 100).toInt()}% · ${roi.paceFps}Hz",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    TextButton(onClick = { viewModel.toggleRoiMask(roi.id) }) {
                        Text(if (roi.isMask) "Unmask" else "Mask", fontSize = 11.sp)
                    }
                    Switch(
                        checked = roi.enabled,
                        onCheckedChange = { viewModel.toggleRoiEnabled(roi.id) }
                    )
                    IconButton(onClick = { viewModel.deleteRoi(roi.id) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete ROI", tint = Color(0xFFF87171))
                    }
                }

                // Individual Per-ROI Config Editor when expanded/selected
                if (isSelected && !roi.isMask) {
                    HorizontalDivider(color = Color(0xFF334155), modifier = Modifier.padding(vertical = 6.dp))
                    OutlinedTextField(
                        value = roi.name,
                        onValueChange = { txt -> viewModel.updateRoiConfig(roi.id) { it.copy(name = txt.take(24)) } },
                        label = { Text("Zone Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Use Global Config", fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { viewModel.copyGlobalToRoi(roi.id) }) {
                                Text("Clone Global", fontSize = 11.sp, color = Color(0xFF38BDF8))
                            }
                            Switch(
                                checked = roi.useGlobalConfig,
                                onCheckedChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(useGlobalConfig = v) } }
                            )
                        }
                    }

                    // Per-ROI Pace (always individual!)
                    Text("ROI Scan Pace: ${roi.paceFps} FPS (ticks/sec)", fontSize = 12.sp, color = Color(0xFF38BDF8))
                    Slider(
                        value = roi.paceFps.toFloat(),
                        onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(paceFps = v.toInt()) } },
                        valueRange = 1f..30f
                    )

                    if (!roi.useGlobalConfig) {
                        Text("ROI Sensitivity: ${roi.sensitivity}%", fontSize = 12.sp)
                        Slider(
                            value = roi.sensitivity.toFloat(),
                            onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(sensitivity = v.toInt()) } },
                            valueRange = 1f..100f
                        )
                        Text("Min Motion Area: ${"%.2f".format(roi.minAreaPct)}%", fontSize = 12.sp)
                        Slider(
                            value = roi.minAreaPct,
                            onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(minAreaPct = v) } },
                            valueRange = 0.08f..2.5f
                        )
                        Text("AI Confidence Cutoff: ${(roi.confidenceThreshold * 100).toInt()}%", fontSize = 12.sp)
                        Slider(
                            value = roi.confidenceThreshold,
                            onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(confidenceThreshold = v) } },
                            valueRange = 0.15f..0.85f
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = roi.detectPerson,
                                onClick = { viewModel.updateRoiConfig(roi.id) { it.copy(detectPerson = !it.detectPerson) } },
                                label = { Text("Person", fontSize = 11.sp) }
                            )
                            FilterChip(
                                selected = roi.detectCar,
                                onClick = { viewModel.updateRoiConfig(roi.id) { it.copy(detectCar = !it.detectCar) } },
                                label = { Text("Car", fontSize = 11.sp) }
                            )
                            FilterChip(
                                selected = roi.detectAnimal,
                                onClick = { viewModel.updateRoiConfig(roi.id) { it.copy(detectAnimal = !it.detectAnimal) } },
                                label = { Text("Animal", fontSize = 11.sp) }
                            )
                        }
                        Text("ROI Dwell: ${roi.dwellSeconds}s · ROI Cooldown: ${roi.cooldownSec}s", fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Slider(
                                value = roi.dwellSeconds.toFloat(),
                                onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(dwellSeconds = v.toInt()) } },
                                valueRange = 0f..12f,
                                modifier = Modifier.weight(1f)
                            )
                            Slider(
                                value = roi.cooldownSec.toFloat(),
                                onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(cooldownSec = v.toInt()) } },
                                valueRange = 2f..30f,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HardwareSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    val profile = state.activeProfile
    val tel = state.telemetry
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text("Chipset Telemetry, FPS & Camera Optics", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))

        // Live CPU / GPU / RAM Usage Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF1E293B))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            state.chipsetInfo?.let { info ->
                Text("${info.deviceModel} · ${info.socName}", color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("Rust: ${info.rustAbi} · Thermal: ${info.thermalStatusLabel} · Delegate: ${info.activeDelegate.label}", color = Color(0xFF38BDF8), fontSize = 11.sp)
                if (info.benchmarkSummary.isNotBlank()) {
                    Text("Bench: ${info.benchmarkSummary}", color = Color(0xFF34D399), fontSize = 11.sp)
                }
            }
            Text("CPU Load: ${tel.cpuUsagePct}% (${tel.cpuFreqMhz} MHz)", fontSize = 11.sp, color = Color(0xFFCBD5E1))
            LinearProgressIndicator(
                progress = { (tel.cpuUsagePct / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = Color(0xFF38BDF8),
                trackColor = Color(0xFF0F172A)
            )
            Text("GPU Usage (${tel.gpuSource}): ${tel.gpuUsagePct}%", fontSize = 11.sp, color = Color(0xFFCBD5E1))
            LinearProgressIndicator(
                progress = { (tel.gpuUsagePct / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = Color(0xFFA78BFA),
                trackColor = Color(0xFF0F172A)
            )
            Text(
                "App Heap: ${tel.ramUsedMb} / ${tel.ramTotalMb} MB · Batt ${tel.batteryPct}% (${"%.1f".format(tel.batteryTempC)}°C)",
                fontSize = 11.sp,
                color = Color(0xFF94A3B8)
            )
        }

        Spacer(Modifier.height(10.dp))
        Text("AI Compute Backend", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AcceleratorMode.values().forEach { mode ->
                FilterChip(
                    selected = state.requestedAccelerator == mode,
                    onClick = { viewModel.setAcceleratorMode(mode) },
                    label = { Text(mode.label, fontSize = 11.sp) }
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        // Explicit Camera FPS + Processing FPS controls!
        Text("Camera / Video Feed Target FPS: ${profile.cameraTargetFps} FPS (Live: ${state.fps.toInt()} FPS)", fontSize = 12.sp, color = Color(0xFF38BDF8))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 24, 30, 60).forEach { fpsChoice ->
                FilterChip(
                    selected = profile.cameraTargetFps == fpsChoice,
                    onClick = { viewModel.setCameraTargetFps(fpsChoice) },
                    label = { Text("${fpsChoice}fps", fontSize = 11.sp) }
                )
            }
        }

        Text("Processing Target FPS: ${profile.processingTargetFps} FPS (Active: ${state.processingFps.toInt()} FPS)", fontSize = 12.sp, color = Color(0xFF34D399))
        Slider(
            value = profile.processingTargetFps.toFloat(),
            onValueChange = { viewModel.setProcessingTargetFps(it.toInt()) },
            valueRange = 1f..30f
        )

        Text("Analysis Resolution & Lens", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnalysisResolution.values().forEach { res ->
                    FilterChip(
                        selected = profile.analysisResolution == res,
                        onClick = { viewModel.setAnalysisResolution(res) },
                        label = { Text(res.label, fontSize = 11.sp) }
                    )
                }
            }
            IconButton(onClick = { viewModel.toggleFrontCamera() }) {
                Icon(Icons.Default.Cameraswitch, contentDescription = "Switch Lens", tint = Color(0xFF38BDF8))
            }
        }

        Text("50m Digital Zoom (${"%.1f".format(state.digitalZoomRatio)}x)", fontSize = 12.sp)
        Slider(
            value = state.digitalZoomRatio,
            onValueChange = { viewModel.setDigitalZoomRatio(it) },
            valueRange = 1.0f..4.0f
        )

        Text("Exposure Compensation (${profile.exposureEv} EV)", fontSize = 12.sp)
        Slider(
            value = profile.exposureEv.toFloat(),
            onValueChange = { viewModel.setExposureEv(it.toInt()) },
            valueRange = -4f..4f
        )

        Text("Global AI Confidence Cutoff (${(profile.confidenceThreshold * 100).toInt()}%)", fontSize = 12.sp)
        Slider(
            value = profile.confidenceThreshold,
            onValueChange = { v -> viewModel.updateActiveProfile { it.copy(confidenceThreshold = v) } },
            valueRange = 0.15f..0.85f
        )

        Text("Min Box Size (${"%.1f".format(profile.minBoxSizePct)}%) · Max (${profile.maxBoxSizePct.toInt()}%)", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Slider(
                value = profile.minBoxSizePct,
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(minBoxSizePct = v) } },
                valueRange = 0.5f..12f,
                modifier = Modifier.weight(1f)
            )
            Slider(
                value = profile.maxBoxSizePct,
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(maxBoxSizePct = v) } },
                valueRange = 35f..100f,
                modifier = Modifier.weight(1f)
            )
        }

        Text("NMS Deduplication IoU (${(profile.nmsIouThreshold * 100).toInt()}%) · Rust Grid Step (${profile.strideStep})", fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Slider(
                value = profile.nmsIouThreshold,
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(nmsIouThreshold = v) } },
                valueRange = 0.20f..0.75f,
                modifier = Modifier.weight(1f)
            )
            Slider(
                value = profile.strideStep.toFloat(),
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(strideStep = v.toInt().coerceIn(1, 5)) } },
                valueRange = 1f..5f,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Auto Night Luma Boost (Scene ${state.avgSceneLuma.toInt()})", fontSize = 13.sp)
            Switch(
                checked = profile.autoNightBoost,
                onCheckedChange = { v -> viewModel.updateActiveProfile { it.copy(autoNightBoost = v) } }
            )
        }
        Text("Dwell / Loiter Filter (${profile.dwellSeconds}s) · Hold (${profile.detectionHoldMs}ms)", fontSize = 12.sp)
        Slider(
            value = profile.dwellSeconds.toFloat(),
            onValueChange = { v -> viewModel.updateActiveProfile { it.copy(dwellSeconds = v.toInt()) } },
            valueRange = 0f..10f
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PushRecordingSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    val ps = state.pushSettings
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Push Alerts, Siren & Recording", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            TextButton(onClick = { viewModel.sendTestPushAlert() }) {
                Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Test Push", fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Instant Phone Heads-Up Alerts", fontSize = 14.sp)
            Switch(
                checked = ps.localNotificationsEnabled,
                onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(localNotificationsEnabled = v) } }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Audio Deterrent Beep on Detection", fontSize = 14.sp)
            Switch(
                checked = ps.playSirenOnDetect,
                onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(playSirenOnDetect = v) } }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Save Annotated Snapshots", fontSize = 14.sp)
            Switch(
                checked = ps.saveSnapshots,
                onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(saveSnapshots = v) } }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Record MP4 Clip on Motion", fontSize = 14.sp)
            Switch(
                checked = ps.saveVideoClips,
                onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(saveVideoClips = v) } }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Quiet Hours (${ps.quietStartHour}:00 - ${ps.quietEndHour}:00)", fontSize = 14.sp)
            Switch(
                checked = ps.quietHoursEnabled,
                onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(quietHoursEnabled = v) } }
            )
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = ps.remoteNtfyTopic,
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(remoteNtfyTopic = v) } },
            label = { Text("Remote Phone Push (ntfy.sh topic)") },
            placeholder = { Text("e.g. xnappi-myphone-alerts") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = ps.customWebhookUrl,
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(customWebhookUrl = v) } },
            label = { Text("Custom Webhook URL (Optional)") },
            placeholder = { Text("https://...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Text("Alert Cooldown (${ps.cooldownSec}s)", fontSize = 12.sp, color = Color(0xFF94A3B8))
        Slider(
            value = ps.cooldownSec.toFloat(),
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(cooldownSec = v.toInt()) } },
            valueRange = 2f..60f
        )
        Text("MP4 Clip Duration (${ps.clipDurationSec}s) · Snapshot Quality (${ps.jpegQuality}%)", fontSize = 12.sp, color = Color(0xFF94A3B8))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Slider(
                value = ps.clipDurationSec.toFloat(),
                onValueChange = { v -> viewModel.updatePushSettings { it.copy(clipDurationSec = v.toInt()) } },
                valueRange = 4f..60f,
                modifier = Modifier.weight(1f)
            )
            Slider(
                value = ps.jpegQuality.toFloat(),
                onValueChange = { v -> viewModel.updatePushSettings { it.copy(jpegQuality = v.toInt()) } },
                valueRange = 55f..100f,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun EventsSheet(
    viewModel: XnappiViewModel,
    state: XnappiUiState,
    onInspectEvent: (DetectionEvent) -> Unit
) {
    val fmt = remember { SimpleDateFormat("HH:mm:ss · MMM dd", Locale.US) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Saved Movement Events (${state.events.size})", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            TextButton(onClick = { viewModel.clearEvents() }) {
                Text("Clear", color = Color(0xFFF87171))
            }
        }
        Spacer(Modifier.height(8.dp))
        if (state.events.isEmpty()) {
            Text(
                "No movement events captured yet. Snapshots are saved to Pictures/Xnappi and clips to Movies/Xnappi.",
                color = Color(0xFF94A3B8),
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 24.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
            ) {
                items(state.events) { ev ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onInspectEvent(ev) }
                            .padding(vertical = 6.dp)
                    ) {
                        Text(
                            text = "${ev.category.label} (${ev.rawLabel}) · ${(ev.confidence * 100).toInt()}% · ~${ev.estimatedMeters}m",
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "${ev.roiName} · ${ev.source} · ${fmt.format(Date(ev.timestampMs))}",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                        val mediaTags = buildList {
                            if (ev.imageUri != null) add("Image Saved")
                            if (ev.videoUri != null) add("MP4 Clip Saved")
                        }.joinToString(" · ")
                        if (mediaTags.isNotEmpty()) {
                            Text(mediaTags, color = Color(0xFF34D399), fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        HorizontalDivider(color = Color(0xFF1E293B))
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
