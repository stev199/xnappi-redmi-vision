package com.xnappi.vision.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.util.Range
import android.util.Size
import android.view.ViewGroup
import android.widget.MediaController
import android.widget.Toast
import android.widget.VideoView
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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.xnappi.vision.model.AcceleratorMode
import com.xnappi.vision.model.AnalysisResolution
import com.xnappi.vision.model.DetectionEvent
import com.xnappi.vision.model.FeedSource
import com.xnappi.vision.model.HeatmapPalette
import com.xnappi.vision.model.SaveLocationMode
import com.xnappi.vision.model.TripwireDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

private enum class QuickSliderMode {
    CONFIDENCE,
    SENSITIVITY
}

private enum class MediaFilter {
    ALL,
    PHOTOS,
    VIDEOS
}

private val GlassSurface = Color(0xB8080C12)
private val GlassStrong = Color(0xDD080C12)
private val GlassBorder = Color(0x2BFFFFFF)
private val CardBg = Color(0xFF0E1522)
private val CardBorder = Color(0xFF1E293B)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentEmerald = Color(0xFF10B981)
private val AccentAmber = Color(0xFFF59E0B)

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XnappiScreen(viewModel: XnappiViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    var activeSheet by remember { mutableStateOf(ActiveSheet.NONE) }
    var inspectedEvent by remember { mutableStateOf<DetectionEvent?>(null) }
    var quickSliderMode by remember { mutableStateOf(QuickSliderMode.CONFIDENCE) }

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasCameraPerm = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    val videoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Throwable) {}
            viewModel.selectTestVideoUri(uri)
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Throwable) {}
            val docId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (_: Throwable) {
                treeUri.lastPathSegment ?: "Custom Folder"
            }
            val cleanLabel = docId.substringAfter(':').ifBlank { docId }
            viewModel.setCustomSaveFolder(treeUri, cleanLabel)
        }
    }

    LaunchedEffect(Unit) {
        val needed = buildList {
            if (!hasCameraPerm) add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
            }
        }
        if (needed.isNotEmpty()) {
            permLauncher.launch(needed.toTypedArray())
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
            .background(Color(0xFF04060A))
            .safeDrawingPadding()
    ) {
        // 1. Unobstructed Edge-to-Edge Live Preview + Vision Overlay
        if (state.feedSource == FeedSource.CAMERA) {
            if (hasCameraPerm) {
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
                    Icon(Icons.Default.Shield, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "CamShield needs camera access for live 50m detection",
                        color = Color(0xFFE2E8F0),
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                    ) {
                        Text("Allow Camera", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { viewModel.switchFeedSource(FeedSource.VIDEO_TEST) }) {
                        Text("Open Video Test Mode", color = AccentCyan)
                    }
                }
            }

            RoiOverlayCanvas(
                rois = state.rois,
                selectedRoiId = state.selectedRoiId,
                activeProfile = state.activeProfile,
                drawRoiMode = state.drawRoiMode,
                hideOverlays = state.hideAllUi,
                showAlignmentGuide = state.showAlignmentGuide,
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
                            Text("Warming hardware decoder...", color = Color(0xFF94A3B8), fontSize = 13.sp)
                        }
                    }

                    RoiOverlayCanvas(
                        rois = state.rois,
                        selectedRoiId = state.selectedRoiId,
                        activeProfile = state.activeProfile,
                        drawRoiMode = state.drawRoiMode,
                        hideOverlays = state.hideAllUi,
                        showAlignmentGuide = false,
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

        // Subtle Top & Bottom Edge Scrims for legibility without covering preview
        if (!state.hideAllUi) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(
                        Brush.verticalGradient(listOf(Color(0x9904060A), Color.Transparent))
                    )
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(150.dp)
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA04060A)))
                    )
            )
        }

        // 2. Zen Mode (Buttons hidden -> ONLY detection boxes + translucent corner unhide icon)
        if (state.hideAllUi) {
            IconButton(
                onClick = { viewModel.toggleHideAllUi() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color(0x4D080C12))
                    .border(1.dp, Color(0x28FFFFFF), CircleShape)
                    .testTag("btn_toggle_ui")
            ) {
                Icon(
                    Icons.Default.Visibility,
                    contentDescription = "Show Controls",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp)
                )
            }
        } else {
            // 3. Sleek Airy Top Header Cluster
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left Brand & Live Counts Pill
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(GlassSurface)
                            .border(1.dp, GlassBorder, RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        state.isRecordingClip -> Color(0xFFEF4444)
                                        state.isArmed -> AccentEmerald
                                        else -> Color(0xFF64748B)
                                    }
                                )
                        )
                        Text(
                            text = "CamShield",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            modifier = Modifier.testTag("app_title")
                        )
                        Text(
                            text = "P${state.personCount}·C${state.carCount}·A${state.animalCount}",
                            color = AccentEmerald,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Right Camera Preview Action Bar: Feed Switch, Direct Front/Rear Camera Flip, Torch, Hide UI
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.feedSource == FeedSource.CAMERA) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(GlassSurface)
                                    .border(
                                        1.dp,
                                        if (state.cameraProfile.useFrontCamera) AccentCyan else GlassBorder,
                                        RoundedCornerShape(18.dp)
                                    )
                                    .clickable { viewModel.toggleFrontCamera() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("btn_flip_camera"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Default.Cameraswitch,
                                    contentDescription = "Switch Front/Rear Camera",
                                    tint = if (state.cameraProfile.useFrontCamera) AccentCyan else Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (state.cameraProfile.useFrontCamera) "Front" else "Rear",
                                    color = if (state.cameraProfile.useFrontCamera) AccentCyan else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (state.feedSource == FeedSource.VIDEO_TEST) Color(0xCC0284C7) else GlassSurface
                                )
                                .border(1.dp, GlassBorder, RoundedCornerShape(18.dp))
                                .clickable {
                                    val next = if (state.feedSource == FeedSource.CAMERA) {
                                        FeedSource.VIDEO_TEST
                                    } else {
                                        FeedSource.CAMERA
                                    }
                                    viewModel.switchFeedSource(next)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("btn_switch_source"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (state.feedSource == FeedSource.CAMERA) {
                                    Icons.Default.Videocam
                                } else {
                                    Icons.Default.CameraAlt
                                },
                                contentDescription = "Switch Source",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (state.feedSource == FeedSource.CAMERA) "Video" else "Cam",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        if (state.feedSource == FeedSource.CAMERA && !state.cameraProfile.useFrontCamera) {
                            GlassCircleIconBtn(
                                icon = if (state.torchEnabled) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                                contentDescription = "Torch",
                                tint = if (state.torchEnabled) Color(0xFFFBBF24) else Color(0xFFE2E8F0),
                                onClick = { viewModel.toggleTorch() }
                            )
                        }

                        GlassCircleIconBtn(
                            icon = Icons.Default.VisibilityOff,
                            contentDescription = "Hide UI",
                            tint = Color(0xFFE2E8F0),
                            modifier = Modifier.testTag("btn_toggle_ui"),
                            onClick = { viewModel.toggleHideAllUi() }
                        )
                    }
                }

                // Micro Hardware & Speed Pill (tappable -> Compute Benchmark & Tuning)
                val tel = state.telemetry
                val chip = state.chipsetInfo
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassSurface)
                        .border(1.dp, GlassBorder, RoundedCornerShape(12.dp))
                        .clickable { activeSheet = ActiveSheet.HARDWARE }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("telemetry_bar"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${state.fps.toInt()}/${state.processingFps.toInt()}fps · ${chip?.activeDelegate?.label ?: "CPU"} · AI ${"%.0f".format(state.inferenceMs)}ms · CPU ${tel.cpuUsagePct}% · GPU ${tel.gpuUsagePct}% · ${"%.0f".format(tel.batteryTempC)}°C",
                        color = Color(0xFFCBD5E1),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Contextual Calibration / Transfer / Alignment Banner
                if (state.isCalibrating) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xDC1C1810))
                            .border(1.dp, AccentAmber.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Learning Targets & Configs · ${(state.calibrationProgress * 100).toInt()}%",
                                color = Color(0xFFFDE68A),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = state.calibrationStatusNote.ifBlank { "Sampling..." },
                                color = Color(0xFFFCD34D),
                                fontSize = 10.sp
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        LinearProgressIndicator(
                            progress = { state.calibrationProgress },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = AccentAmber,
                            trackColor = Color(0xFF334155)
                        )
                    }
                } else if (state.showTransferReady && state.feedSource == FeedSource.VIDEO_TEST) {
                    val cal = state.lastCalibResult
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xDC06281E))
                            .border(1.dp, AccentEmerald.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Learned ${cal?.learnedZonesCount ?: 0} Place(s) · S${cal?.recommendedSensitivity ?: 74}% · ${((cal?.recommendedConfidence ?: 0.54f) * 100).toInt()}%",
                                color = Color(0xFFA7F3D0),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Transfer all settings + place ROIs to Live Camera",
                                color = Color(0xFF6EE7B7),
                                fontSize = 10.sp
                            )
                        }
                        Button(
                            onClick = { viewModel.transferVideoCalibrationToCamera(switchToLiveCamera = true) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("Transfer -> Cam", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else if (state.showAlignmentGuide && state.feedSource == FeedSource.CAMERA) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xDC082230))
                            .border(1.dp, AccentCyan.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Aim camera to align highlighted test-video place ROIs",
                            color = Color(0xFFBAE6FD),
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { viewModel.dismissAlignmentGuide() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(28.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Aligned", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 4. Clean Floating Viewfinder Bottom Deck
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Floating Video Scrub Strip (when in Video Test)
                if (state.feedSource == FeedSource.VIDEO_TEST) {
                    val vp = state.videoPlayback
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(GlassStrong)
                            .border(1.dp, GlassBorder, RoundedCornerShape(16.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = { viewModel.toggleVideoPlayPause() },
                            modifier = Modifier.size(28.dp).testTag("btn_video_play_pause")
                        ) {
                            Icon(
                                imageVector = if (vp.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Play/Pause",
                                tint = AccentCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { viewModel.stepVideoFrame() },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Step", tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                        IconButton(
                            onClick = { viewModel.toggleVideoLoop() },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(
                                Icons.Default.Loop,
                                contentDescription = "Loop",
                                tint = if (vp.loopEnabled) AccentEmerald else Color(0xFF64748B),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Text(
                            text = "${vp.speedMultiplier}x",
                            color = AccentAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    val nextSpd = when {
                                        vp.speedMultiplier < 0.8f -> 1.0f
                                        vp.speedMultiplier < 1.3f -> 1.5f
                                        vp.speedMultiplier < 1.8f -> 2.0f
                                        else -> 0.5f
                                    }
                                    viewModel.setVideoSpeed(nextSpd)
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                        Slider(
                            value = vp.positionMs.toFloat().coerceIn(0f, vp.durationMs.coerceAtLeast(100L).toFloat()),
                            onValueChange = { viewModel.seekVideoTo(it.toLong()) },
                            valueRange = 0f..vp.durationMs.coerceAtLeast(100L).toFloat(),
                            colors = SliderDefaults.colors(
                                thumbColor = AccentCyan,
                                activeTrackColor = AccentCyan,
                                inactiveTrackColor = Color(0xFF1E293B)
                            ),
                            modifier = Modifier.weight(1f).height(20.dp)
                        )
                        Text(
                            text = "MP4",
                            color = AccentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF111A29))
                                .clickable {
                                    try {
                                        videoPicker.launch(arrayOf("video/*"))
                                    } catch (_: Throwable) {
                                        Toast.makeText(context, "No video picker available", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                        Text(
                            text = "Sim",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clickable { viewModel.selectTestVideoUri(null) }
                                .padding(horizontal = 4.dp, vertical = 3.dp)
                        )
                    }
                }

                // Main Frosted Control Capsule
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(GlassStrong)
                        .border(1.dp, GlassBorder, RoundedCornerShape(24.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Top quick tune row
                    val sel = state.selectedRoi
                    val editingCustomRoi = sel != null && !sel.isMask && !sel.useGlobalConfig
                    val prof = state.activeProfile
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CompactCatToggle("P", prof.detectPerson, AccentEmerald) {
                            viewModel.updateActiveProfile { it.copy(detectPerson = !it.detectPerson) }
                        }
                        CompactCatToggle("C", prof.detectCar, AccentCyan) {
                            viewModel.updateActiveProfile { it.copy(detectCar = !it.detectCar) }
                        }
                        CompactCatToggle("A", prof.detectAnimal, AccentAmber) {
                            viewModel.updateActiveProfile { it.copy(detectAnimal = !it.detectAnimal) }
                        }

                        val modeLabel = if (quickSliderMode == QuickSliderMode.CONFIDENCE) {
                            val c = if (editingCustomRoi) sel!!.confidenceThreshold else prof.confidenceThreshold
                            "${if (editingCustomRoi) "Zone" else "Conf"} ${(c * 100).toInt()}%"
                        } else {
                            val s = if (editingCustomRoi) sel!!.sensitivity else prof.sensitivity
                            "${if (editingCustomRoi) "Zone" else "Sens"} $s%"
                        }
                        Text(
                            text = modeLabel,
                            color = if (quickSliderMode == QuickSliderMode.CONFIDENCE) AccentCyan else AccentAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF111827))
                                .clickable {
                                    quickSliderMode = if (quickSliderMode == QuickSliderMode.CONFIDENCE) {
                                        QuickSliderMode.SENSITIVITY
                                    } else {
                                        QuickSliderMode.CONFIDENCE
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )

                        if (quickSliderMode == QuickSliderMode.CONFIDENCE) {
                            val curConf = if (editingCustomRoi) sel!!.confidenceThreshold else prof.confidenceThreshold
                            Slider(
                                value = curConf,
                                onValueChange = { v ->
                                    val clamped = v.coerceIn(0.25f, 0.90f)
                                    if (editingCustomRoi) {
                                        viewModel.updateRoiConfig(sel!!.id) { it.copy(confidenceThreshold = clamped) }
                                    } else {
                                        viewModel.updateActiveProfile { it.copy(confidenceThreshold = clamped, calibratedFrom = "Manual") }
                                    }
                                },
                                valueRange = 0.25f..0.90f,
                                colors = SliderDefaults.colors(
                                    thumbColor = AccentCyan,
                                    activeTrackColor = AccentCyan,
                                    inactiveTrackColor = Color(0xFF1E293B)
                                ),
                                modifier = Modifier.weight(1f).height(24.dp)
                            )
                        } else {
                            val curSens = if (editingCustomRoi) sel!!.sensitivity else prof.sensitivity
                            Slider(
                                value = curSens.toFloat(),
                                onValueChange = { v ->
                                    val clamped = v.toInt().coerceIn(1, 100)
                                    if (editingCustomRoi) {
                                        viewModel.updateRoiConfig(sel!!.id) { it.copy(sensitivity = clamped) }
                                    } else {
                                        viewModel.updateActiveProfile { it.copy(sensitivity = clamped, calibratedFrom = "Manual") }
                                    }
                                },
                                valueRange = 1f..100f,
                                colors = SliderDefaults.colors(
                                    thumbColor = AccentAmber,
                                    activeTrackColor = AccentAmber,
                                    inactiveTrackColor = Color(0xFF1E293B)
                                ),
                                modifier = Modifier.weight(1f).height(24.dp)
                            )
                        }
                    }

                    // Bottom Primary Action & Sheet Dock
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = { viewModel.toggleArmed() },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.isArmed) AccentEmerald else Color(0xFF334155)
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.height(36.dp).testTag("btn_arm")
                            ) {
                                Icon(
                                    Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (state.isArmed) Color.Black else Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (state.isArmed) "Armed" else "Paused",
                                    color = if (state.isArmed) Color.Black else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            // Manual Shutter Capture Button
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF172030))
                                    .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                                    .clickable { viewModel.captureManualSnapshot() },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.9f))
                                )
                            }

                            IconButton(
                                onClick = { viewModel.startAutoCalibration() },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF1E1B12))
                                    .border(1.dp, AccentAmber.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                    .testTag("btn_auto_calib")
                            ) {
                                Icon(Icons.Default.AutoFixHigh, contentDescription = "Auto Calib", tint = AccentAmber, modifier = Modifier.size(17.dp))
                            }

                            IconButton(
                                onClick = { viewModel.toggleDrawRoiMode() },
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (state.drawRoiMode) AccentCyan else Color(0xFF172030))
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = "Draw ROI",
                                    tint = if (state.drawRoiMode) Color.Black else Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                            DockIconBtn(
                                icon = Icons.Default.Tune,
                                label = "Zones",
                                badgeCount = state.rois.count { it.enabled && !it.isMask },
                                modifier = Modifier.testTag("btn_sheet_rois"),
                                onClick = { activeSheet = ActiveSheet.ROIS }
                            )
                            DockIconBtn(
                                icon = Icons.Default.Memory,
                                label = "Tune",
                                modifier = Modifier.testTag("btn_sheet_hardware"),
                                onClick = { activeSheet = ActiveSheet.HARDWARE }
                            )
                            DockIconBtn(
                                icon = Icons.Default.Notifications,
                                label = "Alerts",
                                onClick = { activeSheet = ActiveSheet.PUSH }
                            )
                            DockIconBtn(
                                icon = Icons.Default.PhotoLibrary,
                                label = "Media",
                                badgeCount = state.events.size,
                                onClick = { activeSheet = ActiveSheet.EVENTS }
                            )
                        }
                    }
                }
            }
        }

        if (activeSheet != ActiveSheet.NONE) {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = ActiveSheet.NONE },
                containerColor = Color(0xFF0A0F18),
                contentColor = Color.White
            ) {
                when (activeSheet) {
                    ActiveSheet.ROIS -> RoiAndHeatSheet(viewModel = viewModel, state = state)
                    ActiveSheet.HARDWARE -> HardwareSheet(viewModel = viewModel, state = state)
                    ActiveSheet.PUSH -> PushRecordingSheet(
                        viewModel = viewModel,
                        state = state,
                        onPickCustomFolder = {
                            try {
                                folderPicker.launch(null)
                            } catch (_: Throwable) {
                                Toast.makeText(context, "Folder picker unavailable", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    ActiveSheet.EVENTS -> EventsSheet(
                        viewModel = viewModel,
                        state = state,
                        onInspectEvent = { inspectedEvent = it }
                    )
                    ActiveSheet.NONE -> Unit
                }
            }
        }

        // Full-Screen In-App Image & Video Viewer
        inspectedEvent?.let { ev ->
            InAppMediaViewerDialog(
                event = ev,
                viewModel = viewModel,
                onDelete = {
                    viewModel.deleteEvent(ev.id)
                    inspectedEvent = null
                },
                onDismiss = { inspectedEvent = null }
            )
        }
    }
}

@Composable
private fun GlassCircleIconBtn(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(GlassSurface)
            .border(1.dp, GlassBorder, CircleShape)
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun CompactCatToggle(
    letter: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Color(0xFF111827))
            .border(1.dp, if (selected) accent else Color(0xFF1E293B), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            color = if (selected) accent else Color(0xFF64748B),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun DockIconBtn(
    icon: ImageVector,
    label: String,
    badgeCount: Int = 0,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box {
            Icon(icon, contentDescription = label, tint = Color(0xFFCBD5E1), modifier = Modifier.size(18.dp))
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(AccentCyan)
                )
            }
        }
        Text(label, fontSize = 9.sp, color = Color(0xFF94A3B8))
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%d:%02d".format(mins, secs)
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
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Zones, Heatmap & Tripwire", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(onClick = { viewModel.syncGlobalToAllWatchRois() }) {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(15.dp), tint = AccentCyan)
                Spacer(Modifier.width(4.dp))
                Text("Sync Global -> All", fontSize = 11.sp, color = AccentCyan)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Live Movement Heatmap", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Switch(checked = state.heatmapEnabled, onCheckedChange = { viewModel.toggleHeatmap() })
            }
            if (state.heatmapEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    valueRange = 0.15f..1.0f
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Target Motion Trails", fontSize = 14.sp)
                Switch(checked = state.showTrails, onCheckedChange = { viewModel.toggleShowTrails() })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Virtual Tripwire (${state.tripwire.crossingCount} crossed)", fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.resetTripwireCounter() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset Counter", tint = Color(0xFF94A3B8))
                    }
                    Switch(checked = state.tripwire.enabled, onCheckedChange = { viewModel.toggleTripwire() })
                }
            }
            if (state.tripwire.enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TripwireDirection.values().forEach { dir ->
                        FilterChip(
                            selected = state.tripwire.direction == dir,
                            onClick = { viewModel.setTripwireDirection(dir) },
                            label = { Text(dir.label, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }

        state.lastCalibResult?.let { cal ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0A2018))
                    .border(1.dp, AccentEmerald.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Text(
                    "Auto-Calibration Plan: S${cal.recommendedSensitivity}% · Conf ${(cal.recommendedConfidence * 100).toInt()}% · ${cal.recommendedProcFps} FPS",
                    fontSize = 12.sp,
                    color = Color(0xFF6EE7B7),
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Noise RMS ${"%.1f".format(cal.ambientNoiseRms)} · Targets observed ${cal.observedTargetsCount} · Place zones ${cal.learnedZonesCount}",
                    fontSize = 11.sp,
                    color = Color(0xFFA7F3D0)
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { viewModel.applyCalibrationToAllRois() }) {
                        Text("Apply to All Zones", color = AccentCyan, fontSize = 11.sp)
                    }
                    if (state.feedSource == FeedSource.VIDEO_TEST) {
                        TextButton(onClick = { viewModel.transferVideoCalibrationToCamera(switchToLiveCamera = true) }) {
                            Text("Transfer -> Live Cam", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { viewModel.addRoi(0.22f, 0.25f, 0.78f, 0.78f, isMask = false) },
                modifier = Modifier.weight(1f)
            ) {
                Text("+ Watch ROI", fontSize = 12.sp, color = AccentCyan)
            }
            OutlinedButton(
                onClick = { viewModel.addRoi(0.65f, 0.12f, 0.94f, 0.36f, isMask = true) },
                modifier = Modifier.weight(1f)
            ) {
                Text("+ Ignore Mask", fontSize = 12.sp, color = Color(0xFFFCA5A5))
            }
        }

        state.rois.forEach { roi ->
            val isSelected = roi.id == state.selectedRoiId
            val effConf = (roi.effectiveConfidence(state.activeProfile) * 100).toInt()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isSelected) Color(0xFF131D2E) else CardBg)
                    .border(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) AccentCyan else CardBorder,
                        shape = RoundedCornerShape(14.dp)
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
                            text = if (roi.isMask) {
                                "Blocks false triggers inside box"
                            } else {
                                val modeTag = if (roi.useGlobalConfig) "Global" else "Custom"
                                "$modeTag · Conf $effConf% · S${roi.effectiveSensitivity(state.activeProfile)}% · ${roi.paceFps}Hz"
                            },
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

                if (isSelected && !roi.isMask) {
                    HorizontalDivider(color = Color(0xFF1E293B), modifier = Modifier.padding(vertical = 6.dp))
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
                        Text("Sync With Global Settings", fontSize = 12.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { viewModel.copyGlobalToRoi(roi.id) }) {
                                Text("Customize Copy", fontSize = 11.sp, color = AccentCyan)
                            }
                            Switch(
                                checked = roi.useGlobalConfig,
                                onCheckedChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(useGlobalConfig = v) } }
                            )
                        }
                    }

                    Text("ROI Scan Pace: ${roi.paceFps} FPS", fontSize = 12.sp, color = AccentCyan)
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
                        Text("Strict Confidence Cutoff: ${(roi.confidenceThreshold * 100).toInt()}%", fontSize = 12.sp, color = AccentCyan)
                        Slider(
                            value = roi.confidenceThreshold,
                            onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(confidenceThreshold = v) } },
                            valueRange = 0.25f..0.90f
                        )
                        Text("Min Motion Area: ${"%.2f".format(roi.minAreaPct)}%", fontSize = 12.sp)
                        Slider(
                            value = roi.minAreaPct,
                            onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(minAreaPct = v) } },
                            valueRange = 0.08f..2.5f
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
                        Text("Dwell: ${roi.dwellSeconds}s · Alert Cooldown: ${roi.cooldownSec}s", fontSize = 12.sp)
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
    val chip = state.chipsetInfo
    val tel = state.telemetry

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Compute Benchmark, FPS & Tuning", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(onClick = { viewModel.resetDetectionCounters() }) {
                Text("Reset Counts", fontSize = 12.sp, color = Color(0xFFF87171))
            }
        }

        // Compute Backend Tested Speed Comparison Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("AI Compute Benchmark", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (chip != null) {
                        Text("${chip.deviceModel} · ${chip.socName}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                    }
                }
                TextButton(onClick = { viewModel.runComputeBenchmark() }) {
                    Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(15.dp), tint = AccentCyan)
                    Spacer(Modifier.width(4.dp))
                    Text("Test All", fontSize = 11.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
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

            val results = chip?.benchmarkResults ?: emptyList()
            if (results.isEmpty()) {
                Text("Benchmarking CPU, NNAPI DSP, and Adreno GPU...", fontSize = 11.sp, color = AccentAmber)
            } else {
                val maxMs = results.filter { it.supported && it.avgMs > 0f }.maxOfOrNull { it.avgMs }?.coerceAtLeast(40f) ?: 60f
                results.forEach { res ->
                    val barFraction = if (res.supported && res.avgMs > 0f) {
                        (1f - (res.avgMs / (maxMs * 1.25f))).coerceIn(0.22f, 1f)
                    } else {
                        0.08f
                    }
                    val barColor = when {
                        !res.supported -> Color(0xFF475569)
                        res.isSelected -> AccentEmerald
                        res.avgMs < 35f -> AccentCyan
                        else -> AccentAmber
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (res.isSelected) Color(0xFF0A2018) else Color(0xFF090E17))
                            .border(1.dp, if (res.isSelected) AccentEmerald.copy(alpha = 0.55f) else Color(0xFF172030), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (res.isSelected) "${res.mode.label} · ACTIVE" else res.mode.label,
                                fontSize = 12.sp,
                                fontWeight = if (res.isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (res.isSelected) AccentEmerald else Color.White
                            )
                            Text(
                                text = if (res.supported) "${"%.1f".format(res.avgMs)} ms (${res.maxFps} FPS max)" else "Unavailable",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (res.supported) AccentCyan else Color(0xFF64748B)
                            )
                        }
                        LinearProgressIndicator(
                            progress = { barFraction },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = barColor,
                            trackColor = Color(0xFF04060A)
                        )
                        Text(res.note, fontSize = 10.sp, color = Color(0xFF94A3B8))
                    }
                }
            }
            Text(
                text = "Note: 20–35ms per Stage-2 inference is normal for quantized MobileNetV1 SSD. Rust Stage-1 skips empty frames in ~2ms so live feed stays 30–60 FPS.",
                fontSize = 10.sp,
                color = Color(0xFF94A3B8)
            )
        }

        // System Telemetry Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (chip != null) {
                Text("Rust Engine: ${chip.rustAbi} · Thermal: ${chip.thermalStatusLabel}", color = AccentCyan, fontSize = 11.sp)
            }
            Text("CPU ${tel.cpuUsagePct}% (${tel.cpuFreqMhz} MHz) · GPU (${tel.gpuSource}) ${tel.gpuUsagePct}%", fontSize = 11.sp, color = Color(0xFFCBD5E1))
            LinearProgressIndicator(
                progress = { (tel.cpuUsagePct / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                color = AccentCyan,
                trackColor = Color(0xFF090D14)
            )
            LinearProgressIndicator(
                progress = { (tel.gpuUsagePct / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                color = Color(0xFFA78BFA),
                trackColor = Color(0xFF090D14)
            )
            Text(
                "Heap ${tel.ramUsedMb}/${tel.ramTotalMb} MB · Batt ${tel.batteryPct}% (${"%.1f".format(tel.batteryTempC)}°C)",
                fontSize = 11.sp,
                color = Color(0xFF94A3B8)
            )
        }

        // Detection Precision & Motion Gate Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Reject Static Empty Places (Motion Gate)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("Requires real movement inside predicted bounding boxes", fontSize = 11.sp, color = Color(0xFF94A3B8))
                }
                Switch(
                    checked = profile.motionGateEnabled,
                    onCheckedChange = { v -> viewModel.updateActiveProfile { it.copy(motionGateEnabled = v) } }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Global Confidence Cutoff (${(profile.confidenceThreshold * 100).toInt()}%)", fontSize = 13.sp, color = AccentCyan, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { viewModel.syncGlobalToAllWatchRois() }) {
                    Text("Sync All Zones", fontSize = 11.sp, color = AccentEmerald)
                }
            }
            Slider(
                value = profile.confidenceThreshold,
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(confidenceThreshold = v, calibratedFrom = "Manual") } },
                valueRange = 0.25f..0.90f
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

            Text("NMS Dedupe IoU (${(profile.nmsIouThreshold * 100).toInt()}%) · Rust Grid Step (${profile.strideStep})", fontSize = 12.sp)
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
            Text("Dwell Filter (${profile.dwellSeconds}s)", fontSize = 12.sp)
            Slider(
                value = profile.dwellSeconds.toFloat(),
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(dwellSeconds = v.toInt()) } },
                valueRange = 0f..10f
            )
        }

        // Camera FPS, Processing FPS, Resolution & Lens Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Camera / Video Target FPS: ${profile.cameraTargetFps} (Live: ${state.fps.toInt()})", fontSize = 12.sp, color = AccentCyan)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 24, 30, 60).forEach { fpsChoice ->
                    FilterChip(
                        selected = profile.cameraTargetFps == fpsChoice,
                        onClick = { viewModel.setCameraTargetFps(fpsChoice) },
                        label = { Text("${fpsChoice}fps", fontSize = 11.sp) }
                    )
                }
            }

            Text("AI Processing Target FPS: ${profile.processingTargetFps} (Active: ${state.processingFps.toInt()})", fontSize = 12.sp, color = AccentEmerald)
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
                    Icon(Icons.Default.Cameraswitch, contentDescription = "Switch Lens", tint = AccentCyan)
                }
            }

            Text("50m Digital Zoom (${"%.1f".format(state.digitalZoomRatio)}x) · EV (${profile.exposureEv})", fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Slider(
                    value = state.digitalZoomRatio,
                    onValueChange = { viewModel.setDigitalZoomRatio(it) },
                    valueRange = 1.0f..4.0f,
                    modifier = Modifier.weight(1f)
                )
                Slider(
                    value = profile.exposureEv.toFloat(),
                    onValueChange = { viewModel.setExposureEv(it.toInt()) },
                    valueRange = -4f..4f,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PushRecordingSheet(
    viewModel: XnappiViewModel,
    state: XnappiUiState,
    onPickCustomFolder: () -> Unit
) {
    val ps = state.pushSettings
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Alerts, Recording & Storage", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(onClick = { viewModel.sendTestPushAlert() }) {
                Icon(Icons.Default.Send, contentDescription = null, modifier = Modifier.size(16.dp), tint = AccentCyan)
                Spacer(Modifier.width(4.dp))
                Text("Test Alert", color = AccentCyan, fontSize = 12.sp)
            }
        }

        // Save Location Picker Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Save Location (Images & Video Clips)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    val curPath = if (ps.saveLocationMode == SaveLocationMode.CUSTOM_FOLDER && ps.customFolderLabel.isNotBlank()) {
                        "Custom: ${ps.customFolderLabel}"
                    } else {
                        ps.saveLocationMode.subtitle
                    }
                    Text(curPath, fontSize = 11.sp, color = AccentCyan)
                }
                TextButton(onClick = onPickCustomFolder) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = AccentEmerald)
                    Spacer(Modifier.width(4.dp))
                    Text("Pick Folder", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SaveLocationMode.values().forEach { mode ->
                    val selected = ps.saveLocationMode == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Color(0xFF0A2018) else Color(0xFF090E17))
                            .border(
                                1.dp,
                                if (selected) AccentEmerald.copy(alpha = 0.6f) else Color(0xFF172030),
                                RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                if (mode == SaveLocationMode.CUSTOM_FOLDER && ps.customFolderUri.isBlank()) {
                                    onPickCustomFolder()
                                } else {
                                    viewModel.setSaveLocationMode(mode)
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) AccentEmerald else Color.White
                            )
                            Text(
                                text = if (mode == SaveLocationMode.CUSTOM_FOLDER && ps.customFolderLabel.isNotBlank()) {
                                    "Selected: ${ps.customFolderLabel}"
                                } else {
                                    mode.subtitle
                                },
                                fontSize = 10.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        if (selected) {
                            Icon(Icons.Default.Check, contentDescription = "Selected", tint = AccentEmerald, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Instant Phone Heads-Up Alerts", fontSize = 14.sp)
                Switch(checked = ps.localNotificationsEnabled, onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(localNotificationsEnabled = v) } })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Audio Deterrent Beep on Detection", fontSize = 14.sp)
                Switch(checked = ps.playSirenOnDetect, onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(playSirenOnDetect = v) } })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Save Annotated Snapshots", fontSize = 14.sp)
                Switch(checked = ps.saveSnapshots, onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(saveSnapshots = v) } })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Record MP4 Clip on Motion", fontSize = 14.sp)
                Switch(checked = ps.saveVideoClips, onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(saveVideoClips = v) } })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Quiet Hours (${ps.quietStartHour}:00 - ${ps.quietEndHour}:00)", fontSize = 14.sp)
                Switch(checked = ps.quietHoursEnabled, onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(quietHoursEnabled = v) } })
            }
        }

        OutlinedTextField(
            value = ps.remoteNtfyTopic,
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(remoteNtfyTopic = v) } },
            label = { Text("Remote Phone Push (ntfy.sh topic)") },
            placeholder = { Text("e.g. camshield-myphone") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = ps.customWebhookUrl,
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(customWebhookUrl = v) } },
            label = { Text("Custom Webhook URL (Optional)") },
            placeholder = { Text("https://...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text("Alert Cooldown (${ps.cooldownSec}s)", fontSize = 12.sp, color = Color(0xFF94A3B8))
        Slider(
            value = ps.cooldownSec.toFloat(),
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(cooldownSec = v.toInt()) } },
            valueRange = 2f..60f
        )
        Text("MP4 Duration (${ps.clipDurationSec}s) · Snapshot JPEG Quality (${ps.jpegQuality}%)", fontSize = 12.sp, color = Color(0xFF94A3B8))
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
    var filter by remember { mutableStateOf(MediaFilter.ALL) }

    val filtered = remember(state.events, filter) {
        when (filter) {
            MediaFilter.ALL -> state.events
            MediaFilter.PHOTOS -> state.events.filter { it.imageUri != null }
            MediaFilter.VIDEOS -> state.events.filter { it.videoUri != null }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Captured Media (${filtered.size})", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(onClick = { viewModel.clearEvents() }) {
                Text("Clear All", color = Color(0xFFF87171))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = filter == MediaFilter.ALL,
                onClick = { filter = MediaFilter.ALL },
                label = { Text("All (${state.events.size})", fontSize = 11.sp) }
            )
            FilterChip(
                selected = filter == MediaFilter.PHOTOS,
                onClick = { filter = MediaFilter.PHOTOS },
                label = { Text("Photos", fontSize = 11.sp) }
            )
            FilterChip(
                selected = filter == MediaFilter.VIDEOS,
                onClick = { filter = MediaFilter.VIDEOS },
                label = { Text("Videos", fontSize = 11.sp) }
            )
        }

        Spacer(Modifier.height(8.dp))
        if (filtered.isEmpty()) {
            Text(
                "No captured images or videos yet. Snapshots or detection clips will appear right here to view and play.",
                color = Color(0xFF94A3B8),
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 28.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.id }) { ev ->
                    val thumbBmp by produceState<Bitmap?>(initialValue = null, ev.imageUri, ev.videoUri) {
                        value = withContext(Dispatchers.IO) {
                            when {
                                ev.imageUri != null -> viewModel.loadEventThumbnail(ev.imageUri, isVideo = false)
                                ev.videoUri != null -> viewModel.loadEventThumbnail(ev.videoUri, isVideo = true)
                                else -> null
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(CardBg)
                            .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                            .clickable { onInspectEvent(ev) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 86.dp, height = 62.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF04060A)),
                            contentAlignment = Alignment.Center
                        ) {
                            val t = thumbBmp
                            if (t != null && !t.isRecycled) {
                                Image(
                                    bitmap = t.asImageBitmap(),
                                    contentDescription = "Captured Thumbnail",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = if (ev.videoUri != null) Icons.Default.Videocam else Icons.Default.CameraAlt,
                                    contentDescription = null,
                                    tint = Color(0xFF475569),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            if (ev.videoUri != null) {
                                Icon(
                                    Icons.Default.PlayCircleFilled,
                                    contentDescription = "Play Video",
                                    tint = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${ev.category.label} · ${(ev.confidence * 100).toInt()}% · ~${ev.estimatedMeters}m",
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${ev.roiName} · ${ev.source}",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                            Text(
                                text = fmt.format(Date(ev.timestampMs)),
                                color = Color(0xFF64748B),
                                fontSize = 10.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (ev.imageUri != null) {
                                    Text("Photo", color = AccentEmerald, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                                if (ev.videoUri != null) {
                                    Text("MP4 Video", color = AccentCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        IconButton(onClick = { viewModel.deleteEvent(ev.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFF64748B), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun InAppMediaViewerDialog(
    event: DetectionEvent,
    viewModel: XnappiViewModel,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var showVideoTab by remember(event.id) {
        mutableStateOf(event.videoUri != null && event.imageUri == null)
    }

    val fullBitmap by produceState<Bitmap?>(initialValue = null, event.imageUri) {
        value = withContext(Dispatchers.IO) {
            viewModel.loadFullEventBitmap(event.imageUri)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF04060A))
                .safeDrawingPadding()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${event.category.label} (${event.rawLabel}) · ${(event.confidence * 100).toInt()}%",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        text = "${event.roiName} · ~${event.estimatedMeters}m · ${event.source}",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            if (event.imageUri != null && event.videoUri != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showVideoTab,
                        onClick = { showVideoTab = false },
                        label = { Text("Captured Photo") }
                    )
                    FilterChip(
                        selected = showVideoTab,
                        onClick = { showVideoTab = true },
                        label = { Text("Captured Video") }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black)
                    .border(1.dp, CardBorder, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (showVideoTab && event.videoUri != null) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val controller = MediaController(ctx)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setVideoURI(Uri.parse(event.videoUri))
                                setOnPreparedListener { mp ->
                                    mp.isLooping = true
                                    start()
                                }
                            }
                        }
                    )
                } else {
                    val bmp = fullBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Full Captured Image",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = if (event.imageUri != null) "Loading image..." else "No photo stored for this event",
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFF87171))
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Remove")
                }
                val shareUri = if (showVideoTab) event.videoUri ?: event.imageUri else event.imageUri ?: event.videoUri
                if (shareUri != null) {
                    Button(
                        onClick = {
                            try {
                                val mime = if (showVideoTab && event.videoUri != null) "video/mp4" else "image/jpeg"
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = mime
                                    putExtra(Intent.EXTRA_STREAM, Uri.parse(shareUri))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share CamShield Capture"))
                            } catch (_: Throwable) {
                                Toast.makeText(context, "Unable to share this media URI", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Share", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
