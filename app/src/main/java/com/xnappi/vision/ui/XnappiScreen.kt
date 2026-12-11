package com.xnappi.vision.ui

import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.FeedSource
import com.xnappi.vision.model.HeatmapPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

private enum class ActiveSheet {
    NONE, ROIS, HARDWARE, PUSH, EVENTS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XnappiScreen(
    viewModel: XnappiViewModel,
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var activeSheet by remember { mutableStateOf(ActiveSheet.NONE) }
    var inspectedEvent by remember { mutableStateOf<DetectionEvent?>(null) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.selectTestVideoUri(uri)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    Scaffold(
        containerColor = Color(0xFF0A0D12),
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(Color(0xFF0A0D12))
        ) {
            // 1. Primary Camera or Video Test Feed Preview
            if (state.feedSource == FeedSource.CAMERA) {
                if (hasCameraPermission) {
                    CameraPreviewSurface(
                        digitalZoom = state.digitalZoomRatio,
                        torchEnabled = state.torchEnabled,
                        enableVideoCapture = state.pushSettings.saveVideoClips,
                        onAttachVideoCapture = { viewModel.attachVideoCapture(it) },
                        onAnalyzeImage = { viewModel.analyzeCameraImage(it) },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF10151E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = "Camera Access Required for Live Feed",
                                color = Color(0xFFF1F5F9),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 18.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "Grant camera permission or switch to Video Test Mode below.",
                                color = Color(0xFF94A3B8),
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(onClick = onRequestCameraPermission) {
                                    Text("Enable Camera")
                                }
                                OutlinedButton(onClick = { viewModel.switchFeedSource(FeedSource.VIDEO_TEST, null) }) {
                                    Text("Use Video Test")
                                }
                            }
                        }
                    }
                }
            } else {
                val frame = state.videoFrame
                if (frame != null) {
                    Image(
                        bitmap = frame.asImageBitmap(),
                        contentDescription = "Video Test Preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Loading test scenario...", color = Color(0xFF94A3B8))
                    }
                }
            }

            // 2. Motion Heatmap + Touch-and-Drag Multi-ROI + Tripwire + Detection Overlay
            RoiOverlayCanvas(
                rois = state.rois,
                selectedRoiId = state.selectedRoiId,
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

            // 3. When UI is hidden: single subtle floating restore button in top-right corner
            if (state.hideAllUi) {
                IconButton(
                    onClick = { viewModel.toggleHideAllUi() },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .clip(CircleShape)
                        .background(Color(0x660A0D12))
                        .testTag("btn_toggle_ui")
                ) {
                    Icon(
                        Icons.Default.Visibility,
                        contentDescription = "Show Controls",
                        tint = Color.White.copy(alpha = 0.85f)
                    )
                }
            } else {
                // 4. Full Tactical Top HUD Bar
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Color(0xCC0A0D12))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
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
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            val chipText = state.chipsetInfo?.let {
                                val tag = if (it.isRedmiNote10Pro) "Redmi Note 10 Pro · SD732G" else it.socName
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
                                    text = "${state.fps.toInt()} FPS · ${"%.0f".format(state.inferenceMs)}ms",
                                    color = Color(0xFF38BDF8),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Heat ${(state.motionScore * 100).toInt()}% · ${state.activeProfile.calibratedFrom}",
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

                // 5. Bottom Compact Control Deck
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xE60A0D12))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    // Row 1: Target classes + Feed Source Switch (all visible without scrolling)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val profile = state.activeProfile
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            FilterChip(
                                selected = profile.detectPerson,
                                onClick = { viewModel.updateActiveProfile { it.copy(detectPerson = !it.detectPerson) } },
                                label = { Text("Person", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF14532D),
                                    selectedLabelColor = Color(0xFF86EFAC)
                                )
                            )
                            FilterChip(
                                selected = profile.detectCar,
                                onClick = { viewModel.updateActiveProfile { it.copy(detectCar = !it.detectCar) } },
                                label = { Text("Car", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF0C4A6E),
                                    selectedLabelColor = Color(0xFF7DD3FC)
                                )
                            )
                            FilterChip(
                                selected = profile.detectAnimal,
                                onClick = { viewModel.updateActiveProfile { it.copy(detectAnimal = !it.detectAnimal) } },
                                label = { Text("Animal", fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF78350F),
                                    selectedLabelColor = Color(0xFFFDE68A)
                                )
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val next = if (state.feedSource == FeedSource.CAMERA) FeedSource.VIDEO_TEST else FeedSource.CAMERA
                                viewModel.switchFeedSource(next)
                            },
                            modifier = Modifier.testTag("btn_switch_source")
                        ) {
                            Icon(
                                if (state.feedSource == FeedSource.CAMERA) Icons.Default.PlayArrow else Icons.Default.Videocam,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                if (state.feedSource == FeedSource.CAMERA) "Video" else "Cam",
                                fontSize = 11.sp
                            )
                        }
                    }

                    // Row 2: Heat + Tripwire + Auto Night Boost quick chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = state.heatmapEnabled,
                            onClick = { viewModel.toggleHeatmap() },
                            leadingIcon = {
                                Icon(Icons.Default.LocalFireDepartment, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                            label = { Text("Heat", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7C2D12),
                                selectedLabelColor = Color(0xFFFDBA74)
                            )
                        )
                        FilterChip(
                            selected = state.tripwire.enabled,
                            onClick = { viewModel.toggleTripwire() },
                            leadingIcon = {
                                Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(14.dp))
                            },
                            label = { Text("Tripwire", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF881337),
                                selectedLabelColor = Color(0xFFFDA4AF)
                            )
                        )
                        FilterChip(
                            selected = state.activeProfile.autoNightBoost,
                            onClick = { viewModel.updateActiveProfile { it.copy(autoNightBoost = !it.autoNightBoost) } },
                            label = { Text("Night Boost", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF312E81),
                                selectedLabelColor = Color(0xFFC7D2FE)
                            )
                        )
                    }

                    if (state.feedSource == FeedSource.VIDEO_TEST) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = state.selectedVideoUri?.lastPathSegment ?: "Built-in 50m Scenario",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { videoPicker.launch(arrayOf("video/*")) }) {
                                Text("Pick MP4", fontSize = 11.sp, color = Color(0xFF38BDF8))
                            }
                            TextButton(onClick = { viewModel.transferVideoCalibrationToCamera() }) {
                                Text("Transfer to Cam", fontSize = 11.sp, color = Color(0xFF34D399))
                            }
                        }
                    }

                    // Sensitivity slider + Auto-Calibrate
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sens ${state.activeProfile.sensitivity}%",
                            color = Color(0xFFE2E8F0),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(66.dp)
                        )
                        Slider(
                            value = state.activeProfile.sensitivity.toFloat(),
                            onValueChange = { v ->
                                viewModel.updateActiveProfile {
                                    it.copy(sensitivity = v.toInt().coerceIn(1, 100), calibratedFrom = "Manual")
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

                    // Primary Actions Row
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

                        IconButton(onClick = { activeSheet = ActiveSheet.ROIS }) {
                            Icon(Icons.Default.Tune, contentDescription = "ROIs & Heat", tint = Color(0xFFCBD5E1))
                        }

                        IconButton(onClick = { activeSheet = ActiveSheet.HARDWARE }) {
                            Icon(Icons.Default.Memory, contentDescription = "Hardware", tint = Color(0xFFCBD5E1))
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

@Composable
private fun CameraPreviewSurface(
    digitalZoom: Float,
    torchEnabled: Boolean,
    enableVideoCapture: Boolean,
    onAttachVideoCapture: (VideoCapture<Recorder>?) -> Unit,
    onAnalyzeImage: (androidx.camera.core.ImageProxy) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }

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

    DisposableEffect(Unit) {
        onDispose {
            executor.shutdown()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }

            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                val provider = try {
                    future.get()
                } catch (_: Throwable) {
                    return@addListener
                }

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                // 640x480 ImageAnalysis gives true 30 FPS on Snapdragon 732G while Rust crops 50m ROIs!
                val resSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    ).build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                    .also { ia ->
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
                    val selector = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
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
            }, ContextCompat.getMainExecutor(ctx))

            previewView
        }
    )
}

@Composable
private fun RoiAndHeatSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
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
            Text("Multi-ROIs, Masks & Motion Heat", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Row {
                TextButton(onClick = { viewModel.addRoi(0.25f, 0.25f, 0.75f, 0.75f, isMask = false) }) {
                    Text("+ Watch")
                }
                TextButton(onClick = { viewModel.addRoi(0.20f, 0.20f, 0.50f, 0.50f, isMask = true) }) {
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Target Motion Trails", fontSize = 13.sp)
            Switch(checked = state.showTrails, onCheckedChange = { viewModel.toggleShowTrails() })
        }

        if (state.tripwire.enabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Tripwire Crossings: ${state.tripwire.crossingCount}", fontSize = 13.sp, color = Color(0xFFFDA4AF))
                TextButton(onClick = { viewModel.resetTripwireCounter() }) {
                    Text("Reset Count")
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        state.rois.forEach { roi ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1E293B))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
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
                        "Area ${((roi.x1 - roi.x0) * (roi.y1 - roi.y0) * 100).toInt()}% · Heat ${(roi.motionEnergy * 100).toInt()}%",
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
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HardwareSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text("Chipset, Night Boost & 50m Compute", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(4.dp))
        state.chipsetInfo?.let { info ->
            Text("${info.deviceModel} · ${info.socName}", color = Color(0xFF94A3B8), fontSize = 12.sp)
            Text(
                "Rust: ${info.rustAbi} · Thermal: ${info.thermalStatusLabel} · Active: ${info.activeDelegate.label}",
                color = Color(0xFF38BDF8),
                fontSize = 11.sp
            )
            if (info.benchmarkSummary.isNotBlank()) {
                Text(
                    "Bench: ${info.benchmarkSummary}",
                    color = Color(0xFF34D399),
                    fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.height(10.dp))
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
        Spacer(Modifier.height(10.dp))
        Text("50m Optical/Sensor Zoom (${"%.1f".format(state.digitalZoomRatio)}x)", fontSize = 12.sp)
        Slider(
            value = state.digitalZoomRatio,
            onValueChange = { viewModel.setDigitalZoomRatio(it) },
            valueRange = 1.0f..4.0f
        )
        Text("AI Confidence Cutoff (${(state.activeProfile.confidenceThreshold * 100).toInt()}%)", fontSize = 12.sp)
        Slider(
            value = state.activeProfile.confidenceThreshold,
            onValueChange = { v -> viewModel.updateActiveProfile { it.copy(confidenceThreshold = v) } },
            valueRange = 0.20f..0.85f
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Auto Night Luma Boost (Scene ${state.avgSceneLuma.toInt()})", fontSize = 13.sp)
            Switch(
                checked = state.activeProfile.autoNightBoost,
                onCheckedChange = { v -> viewModel.updateActiveProfile { it.copy(autoNightBoost = v) } }
            )
        }
        Text("Dwell / Loiter Filter (${state.activeProfile.dwellSeconds}s before alert)", fontSize = 12.sp)
        Slider(
            value = state.activeProfile.dwellSeconds.toFloat(),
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
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text("Push Alerts, Siren & Recording", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(8.dp))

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
        Text("Alert Cooldown (${ps.cooldownSec}s) · Clip Length (${ps.clipDurationSec}s)", fontSize = 12.sp, color = Color(0xFF94A3B8))
        Slider(
            value = ps.cooldownSec.toFloat(),
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(cooldownSec = v.toInt()) } },
            valueRange = 2f..30f
        )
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
