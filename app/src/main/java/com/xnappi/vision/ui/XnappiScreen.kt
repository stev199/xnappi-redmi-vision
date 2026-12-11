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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import com.xnappi.vision.model.FeedSource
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

            // 2. Touch-and-Drag Multi-ROI + Detection Overlay
            RoiOverlayCanvas(
                rois = state.rois,
                selectedRoiId = state.selectedRoiId,
                drawRoiMode = state.drawRoiMode,
                detections = state.detections,
                activeCropRect = state.activeCropRect,
                onSelectRoi = { viewModel.selectRoi(it) },
                onAddRoi = { x0, y0, x1, y1 -> viewModel.addRoi(x0, y0, x1, y1) },
                onUpdateRoi = { id, x0, y0, x1, y1 -> viewModel.updateRoiGeometry(id, x0, y0, x1, y1) },
                modifier = Modifier.fillMaxSize()
            )

            // 3. Top Tactical HUD Bar
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color(0xCC0A0D12))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Xnappi",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            modifier = Modifier.testTag("app_title")
                        )
                        val chipText = state.chipsetInfo?.let {
                            val tag = if (it.isRedmiNote10Pro) "Redmi Note 10 Pro · SD732G" else it.socName
                            "$tag · ${it.activeDelegate.label}"
                        } ?: "Initializing Rust + TFLite..."
                        Text(
                            text = chipText,
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.isRecordingClip) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF7F1D1D))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(
                                    Icons.Default.FiberManualRecord,
                                    contentDescription = "Recording",
                                    tint = Color(0xFFEF4444),
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("REC", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${state.fps.toInt()} FPS · ${"%.1f".format(state.inferenceMs)} ms",
                                color = Color(0xFF38BDF8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Motion ${(state.motionScore * 100).toInt()}% · ${state.activeProfile.calibratedFrom}",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                if (state.isCalibrating) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { state.calibrationProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFFF59E0B),
                        trackColor = Color(0xFF1E293B)
                    )
                }

                if (state.showTransferReady && state.feedSource == FeedSource.VIDEO_TEST) {
                    Spacer(Modifier.height(8.dp))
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
                                .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                    fontSize = 11.sp
                                )
                            }
                            Button(
                                onClick = { viewModel.transferVideoCalibrationToCamera() },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7))
                            ) {
                                Text("Transfer to Camera", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // 4. Bottom Floating Control Deck
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0xE60A0D12))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                // Class filters + Source Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val profile = state.activeProfile
                        FilterChip(
                            selected = profile.detectPerson,
                            onClick = {
                                viewModel.updateActiveProfile { it.copy(detectPerson = !it.detectPerson) }
                            },
                            label = { Text("Person", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF14532D),
                                selectedLabelColor = Color(0xFF86EFAC)
                            )
                        )
                        FilterChip(
                            selected = profile.detectCar,
                            onClick = {
                                viewModel.updateActiveProfile { it.copy(detectCar = !it.detectCar) }
                            },
                            label = { Text("Car", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF0C4A6E),
                                selectedLabelColor = Color(0xFF7DD3FC)
                            )
                        )
                        FilterChip(
                            selected = profile.detectAnimal,
                            onClick = {
                                viewModel.updateActiveProfile { it.copy(detectAnimal = !it.detectAnimal) }
                            },
                            label = { Text("Animal", fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF78350F),
                                selectedLabelColor = Color(0xFFFDE68A)
                            )
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                val next = if (state.feedSource == FeedSource.CAMERA) {
                                    FeedSource.VIDEO_TEST
                                } else {
                                    FeedSource.CAMERA
                                }
                                viewModel.switchFeedSource(next)
                            },
                            modifier = Modifier.testTag("btn_switch_source")
                        ) {
                            Icon(
                                if (state.feedSource == FeedSource.CAMERA) Icons.Default.PlayArrow else Icons.Default.Videocam,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (state.feedSource == FeedSource.CAMERA) "Video Test" else "Live Cam",
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                if (state.feedSource == FeedSource.VIDEO_TEST) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = state.selectedVideoUri?.lastPathSegment ?: "Built-in 50m Simulation Feed",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { videoPicker.launch(arrayOf("video/*")) }) {
                            Text("Pick MP4 Video", fontSize = 11.sp, color = Color(0xFF38BDF8))
                        }
                        if (state.cameraProfile.calibratedFrom != "Transferred from Video") {
                            TextButton(onClick = { viewModel.transferVideoCalibrationToCamera() }) {
                                Text("Transfer to Cam", fontSize = 11.sp, color = Color(0xFF34D399))
                            }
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
                        modifier = Modifier.width(68.dp)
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
                        Spacer(Modifier.width(6.dp))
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

                    IconButton(onClick = { activeSheet = ActiveSheet.ROIS }) {
                        Icon(Icons.Default.Tune, contentDescription = "ROIs", tint = Color(0xFFCBD5E1))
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

        // Bottom Sheets
        if (activeSheet != ActiveSheet.NONE) {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = ActiveSheet.NONE },
                containerColor = Color(0xFF111827),
                contentColor = Color.White
            ) {
                when (activeSheet) {
                    ActiveSheet.ROIS -> RoiManagementSheet(
                        viewModel = viewModel,
                        state = state
                    )
                    ActiveSheet.HARDWARE -> HardwareSheet(
                        viewModel = viewModel,
                        state = state
                    )
                    ActiveSheet.PUSH -> PushRecordingSheet(
                        viewModel = viewModel,
                        state = state
                    )
                    ActiveSheet.EVENTS -> EventsSheet(
                        viewModel = viewModel,
                        state = state
                    )
                    ActiveSheet.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun CameraPreviewSurface(
    digitalZoom: Float,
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

                val resSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(1280, 720),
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

                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            Quality.HD,
                            FallbackStrategy.higherQualityOrLowerThan(Quality.SD)
                        )
                    )
                    .build()
                val videoCapture = VideoCapture.withOutput(recorder)
                onAttachVideoCapture(videoCapture)

                try {
                    provider.unbindAll()
                    val selector = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    } else {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    }
                    cameraRef = provider.bindToLifecycle(
                        lifecycleOwner,
                        selector,
                        preview,
                        analysis,
                        videoCapture
                    )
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
private fun RoiManagementSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Multi-ROI Zones (Touch & Drag)", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            TextButton(onClick = {
                viewModel.addRoi(0.25f, 0.25f, 0.75f, 0.75f)
            }) {
                Text("+ Add Zone")
            }
        }
        Text(
            "Only pixels inside enabled zones are scanned by Rust Stage-1 to keep CPU ultra-light.",
            color = Color(0xFF94A3B8),
            fontSize = 12.sp
        )
        Spacer(Modifier.height(12.dp))
        state.rois.forEach { roi ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1E293B))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(roi.name, fontWeight = FontWeight.SemiBold, color = Color.White, fontSize = 14.sp)
                    Text(
                        "Area ${(roi.x1 - roi.x0).let { w -> (w * (roi.y1 - roi.y0) * 100).toInt() }}% · Energy ${(roi.motionEnergy * 100).toInt()}%",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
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
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun HardwareSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text("Chipset & 50m Compute Tuning", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(6.dp))
        state.chipsetInfo?.let { info ->
            Text("${info.deviceModel} · ${info.socName}", color = Color(0xFF94A3B8), fontSize = 12.sp)
            Text(
                "Rust Core: ${info.rustAbi} · Thermal: ${info.thermalStatusLabel} · Active: ${info.activeDelegate.label}",
                color = Color(0xFF38BDF8),
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.height(14.dp))
        Text("Hardware Accelerator", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AcceleratorMode.values().forEach { mode ->
                val selected = state.requestedAccelerator == mode
                FilterChip(
                    selected = selected,
                    onClick = { viewModel.setAcceleratorMode(mode) },
                    label = { Text(mode.label, fontSize = 11.sp) }
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("50m Optical/Sensor Zoom Assist (${"%.1f".format(state.digitalZoomRatio)}x)", fontSize = 13.sp)
        Slider(
            value = state.digitalZoomRatio,
            onValueChange = { viewModel.setDigitalZoomRatio(it) },
            valueRange = 1.0f..4.0f
        )
        Text("Rust Stage-1 Pixel Stride (${state.activeProfile.strideStep}x skip)", fontSize = 13.sp)
        Slider(
            value = state.activeProfile.strideStep.toFloat(),
            onValueChange = { v ->
                viewModel.updateActiveProfile { it.copy(strideStep = v.toInt().coerceIn(1, 5)) }
            },
            valueRange = 1f..5f,
            steps = 3
        )
        Text("AI Confidence Cutoff (${(state.activeProfile.confidenceThreshold * 100).toInt()}%)", fontSize = 13.sp)
        Slider(
            value = state.activeProfile.confidenceThreshold,
            onValueChange = { v ->
                viewModel.updateActiveProfile { it.copy(confidenceThreshold = v) }
            },
            valueRange = 0.25f..0.85f
        )
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun PushRecordingSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    val ps = state.pushSettings
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text("Push Notifications & Event Recording", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(10.dp))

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

        Spacer(Modifier.height(10.dp))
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
        Spacer(Modifier.height(10.dp))
        Text("Alert Cooldown (${ps.cooldownSec}s) · Clip Length (${ps.clipDurationSec}s)", fontSize = 12.sp, color = Color(0xFF94A3B8))
        Slider(
            value = ps.cooldownSec.toFloat(),
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(cooldownSec = v.toInt()) } },
            valueRange = 2f..30f
        )
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun EventsSheet(viewModel: XnappiViewModel, state: XnappiUiState) {
    val fmt = remember { SimpleDateFormat("HH:mm:ss · MMM dd", Locale.US) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp)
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
