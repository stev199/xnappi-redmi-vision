package com.xnappi.vision.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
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
import android.view.Surface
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
import androidx.camera.core.resolutionselector.AspectRatioStrategy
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.xnappi.vision.model.AiModelMode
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

private val StudioBg = Color(0xFF07090E)
private val DeckBg = Color(0xFF0B0F17)
private val StripBg = Color(0xFF101622)
private val Hairline = Color(0xFF1A2233)
private val CardBg = Color(0xFF111827)
private val CardBorder = Color(0xFF1F2A3E)
private val SegmentTrack = Color(0xFF090D15)
private val HudScrim = Color(0xB306080D)
private val AccentCyan = Color(0xFF38BDF8)
private val AccentEmerald = Color(0xFF10B981)
private val AccentAmber = Color(0xFFF59E0B)
private val AccentRed = Color(0xFFEF4444)
private val TextMuted = Color(0xFF94A3B8)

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
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioBg)
            .safeDrawingPadding()
    ) {
        val isLandscape = maxWidth > maxHeight * 1.15f
        val tel = state.telemetry
        val chip = state.chipsetInfo
        val sel = state.selectedRoi
        val editingCustomRoi = sel != null && !sel.isMask && !sel.useGlobalConfig
        val prof = state.activeProfile

        val launchVideoPicker = {
            try {
                videoPicker.launch(arrayOf("video/*"))
            } catch (_: Throwable) {
                Toast.makeText(context, "No video picker available", Toast.LENGTH_SHORT).show()
            }
        }

        if (state.hideAllUi) {
            // Pure Edge-to-Edge Surveillance Viewfinder (detection boxes only, works portrait & landscape)
            ViewfinderStage(
                state = state,
                hasCameraPerm = hasCameraPerm,
                onRequestCameraPerm = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) },
                onSwitchToVideo = { viewModel.switchFeedSource(FeedSource.VIDEO_TEST) },
                onPickVideo = launchVideoPicker,
                onAttachVideoCapture = { viewModel.attachVideoCapture(it) },
                onAnalyzeImage = { viewModel.analyzeCameraImage(it) },
                onSelectRoi = { viewModel.selectRoi(it) },
                onAddRoi = { x0, y0, x1, y1 -> viewModel.addRoi(x0, y0, x1, y1) },
                onUpdateRoi = { id, x0, y0, x1, y1 -> viewModel.updateRoiGeometry(id, x0, y0, x1, y1) },
                onUpdateTripwire = { x0, y0, x1, y1 -> viewModel.updateTripwireEndpoints(x0, y0, x1, y1) },
                modifier = Modifier.fillMaxSize()
            )
            IconButton(
                onClick = { viewModel.toggleHideAllUi() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0x8807090E))
                    .border(1.dp, Color(0x40FFFFFF), CircleShape)
                    .testTag("btn_toggle_ui")
            ) {
                Icon(
                    Icons.Default.Visibility,
                    contentDescription = "Show Controls",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        } else if (isLandscape) {
            // HORIZONTAL / LANDSCAPE STUDIO LAYOUT: Compact Left Rail + Full-Height Center Viewfinder + Right Control Rail
            Row(modifier = Modifier.fillMaxSize()) {
                // LEFT TOOL RAIL
                Column(
                    modifier = Modifier
                        .width(58.dp)
                        .fillMaxHeight()
                        .background(DeckBg)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        state.isRecordingClip -> AccentRed
                                        state.isArmed -> AccentEmerald
                                        else -> Color(0xFF475569)
                                    }
                                )
                        )
                        Text(
                            text = "CamShield",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 9.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                            modifier = Modifier.testTag("app_title")
                        )
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (state.feedSource == FeedSource.CAMERA) {
                            HeaderIconBtn(
                                icon = Icons.Default.Cameraswitch,
                                contentDescription = "Switch Front/Rear Camera",
                                tint = if (state.cameraProfile.useFrontCamera) AccentCyan else Color(0xFFE2E8F0),
                                highlighted = state.cameraProfile.useFrontCamera,
                                modifier = Modifier.testTag("btn_flip_camera"),
                                onClick = { viewModel.toggleFrontCamera() }
                            )
                            if (!state.cameraProfile.useFrontCamera) {
                                HeaderIconBtn(
                                    icon = if (state.torchEnabled) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                                    contentDescription = "Torch",
                                    tint = if (state.torchEnabled) AccentAmber else Color(0xFFE2E8F0),
                                    highlighted = state.torchEnabled,
                                    onClick = { viewModel.toggleTorch() }
                                )
                            }
                        }
                        HeaderIconBtn(
                            icon = if (state.feedSource == FeedSource.CAMERA) Icons.Default.Videocam else Icons.Default.CameraAlt,
                            contentDescription = "Switch Source",
                            tint = AccentCyan,
                            highlighted = state.feedSource == FeedSource.VIDEO_TEST,
                            modifier = Modifier.testTag("btn_switch_source"),
                            onClick = {
                                val next = if (state.feedSource == FeedSource.CAMERA) FeedSource.VIDEO_TEST else FeedSource.CAMERA
                                viewModel.switchFeedSource(next)
                            }
                        )
                        HeaderIconBtn(
                            icon = Icons.Default.VisibilityOff,
                            contentDescription = "Hide UI",
                            tint = Color(0xFFE2E8F0),
                            highlighted = false,
                            modifier = Modifier.testTag("btn_toggle_ui"),
                            onClick = { viewModel.toggleHideAllUi() }
                        )
                    }
                }

                VerticalDivider(color = Hairline, thickness = 1.dp)

                // CENTER FULL-HEIGHT VIEWFINDER STAGE
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(Color.Black)
                ) {
                    ViewfinderStage(
                        state = state,
                        hasCameraPerm = hasCameraPerm,
                        onRequestCameraPerm = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) },
                        onSwitchToVideo = { viewModel.switchFeedSource(FeedSource.VIDEO_TEST) },
                        onPickVideo = launchVideoPicker,
                        onAttachVideoCapture = { viewModel.attachVideoCapture(it) },
                        onAnalyzeImage = { viewModel.analyzeCameraImage(it) },
                        onSelectRoi = { viewModel.selectRoi(it) },
                        onAddRoi = { x0, y0, x1, y1 -> viewModel.addRoi(x0, y0, x1, y1) },
                        onUpdateRoi = { id, x0, y0, x1, y1 -> viewModel.updateRoiGeometry(id, x0, y0, x1, y1) },
                        onUpdateTripwire = { x0, y0, x1, y1 -> viewModel.updateTripwireEndpoints(x0, y0, x1, y1) },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Top Corner HUD inside Landscape Viewfinder
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(HudScrim)
                                    .clickable { activeSheet = ActiveSheet.HARDWARE }
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                                    .testTag("telemetry_bar")
                            ) {
                                Text(
                                    text = "${state.fps.toInt()}/${state.processingFps.toInt()}fps · ${chip?.activeDelegate?.label ?: "CPU"} ${"%.0f".format(state.inferenceMs)}ms · ${"%.0f".format(tel.batteryTempC)}°C",
                                    color = Color(0xFFE2E8F0),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "P${state.personCount}  C${state.carCount}  A${state.animalCount}",
                                color = if (state.personCount + state.carCount + state.animalCount > 0) AccentEmerald else Color(0xFFE2E8F0),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(HudScrim)
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }

                        ContextRibbonBanner(
                            state = state,
                            onCancelDraw = { viewModel.toggleDrawRoiMode() },
                            onApplyToCam = { viewModel.transferVideoCalibrationToCamera(switchToLiveCamera = true) },
                            onDismissGuide = { viewModel.dismissAlignmentGuide() }
                        )
                    }

                    // Bottom Video Transport Overlay in Landscape so Video Fills Screen
                    if (state.feedSource == FeedSource.VIDEO_TEST) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xCC0A0E16))
                                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(10.dp))
                        ) {
                            VideoTransportBar(
                                vp = state.videoPlayback,
                                onTogglePlay = { viewModel.toggleVideoPlayPause() },
                                onStep = { viewModel.stepVideoFrame() },
                                onToggleLoop = { viewModel.toggleVideoLoop() },
                                onSetSpeed = { viewModel.setVideoSpeed(it) },
                                onSeek = { viewModel.seekVideoTo(it) },
                                onPickVideo = launchVideoPicker
                            )
                        }
                    } else if (state.tripwire.enabled) {
                        Text(
                            text = "Tripwire ${state.tripwire.crossingCount}",
                            color = AccentAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(10.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(HudScrim)
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }

                VerticalDivider(color = Hairline, thickness = 1.dp)

                // RIGHT CONTROL RAIL
                Column(
                    modifier = Modifier
                        .width(248.dp)
                        .fillMaxHeight()
                        .background(DeckBg)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { viewModel.toggleArmed() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.isArmed) AccentEmerald else Color(0xFF263143)
                                ),
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .testTag("btn_arm")
                            ) {
                                Icon(
                                    Icons.Default.Shield,
                                    contentDescription = null,
                                    tint = if (state.isArmed) Color.Black else Color.White,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (state.isArmed) "Armed" else "Paused",
                                    color = if (state.isArmed) Color.Black else Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .border(
                                        width = 2.5.dp,
                                        color = if (state.isRecordingClip) AccentRed else Color.White,
                                        shape = CircleShape
                                    )
                                    .clickable { viewModel.captureManualSnapshot() },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(if (state.isRecordingClip) AccentRed else Color.White)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DeckActionButton(
                                icon = Icons.Default.Add,
                                label = "Zone",
                                active = state.drawRoiMode,
                                accent = AccentCyan,
                                onClick = { viewModel.toggleDrawRoiMode() }
                            )
                            DeckActionButton(
                                icon = Icons.Default.AutoFixHigh,
                                label = "Auto",
                                active = state.isCalibrating,
                                accent = AccentAmber,
                                modifier = Modifier.testTag("btn_auto_calib"),
                                onClick = { viewModel.startAutoCalibration() }
                            )
                            DeckActionButton(
                                icon = Icons.Default.Whatshot,
                                label = "Heat",
                                active = state.heatmapEnabled,
                                accent = AccentEmerald,
                                onClick = { viewModel.toggleHeatmap() }
                            )
                        }

                        HorizontalDivider(color = Hairline, thickness = 1.dp)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TargetMiniToggle("P", prof.detectPerson, AccentEmerald) {
                                    viewModel.updateActiveProfile { it.copy(detectPerson = !it.detectPerson) }
                                }
                                TargetMiniToggle("C", prof.detectCar, AccentCyan) {
                                    viewModel.updateActiveProfile { it.copy(detectCar = !it.detectCar) }
                                }
                                TargetMiniToggle("A", prof.detectAnimal, AccentAmber) {
                                    viewModel.updateActiveProfile { it.copy(detectAnimal = !it.detectAnimal) }
                                }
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
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF172030))
                                    .clickable {
                                        quickSliderMode = if (quickSliderMode == QuickSliderMode.CONFIDENCE) {
                                            QuickSliderMode.SENSITIVITY
                                        } else {
                                            QuickSliderMode.CONFIDENCE
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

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
                                modifier = Modifier.fillMaxWidth().height(24.dp)
                            )
                        } else {
                            val curSens = (if (editingCustomRoi) sel!!.sensitivity else prof.sensitivity).toFloat()
                            Slider(
                                value = curSens,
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
                                modifier = Modifier.fillMaxWidth().height(24.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = Hairline, thickness = 1.dp)

                    StudioBottomNavBar(
                        activeSheet = activeSheet,
                        watchZoneCount = state.rois.count { it.enabled && !it.isMask },
                        eventsCount = state.events.size,
                        onSelectSheet = { activeSheet = it }
                    )
                }
            }
        } else {
            // PORTRAIT 3-ZONE STUDIO LAYOUT: Top Bar + Unobstructed Viewfinder + Bottom Deck
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(DeckBg)
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        state.isRecordingClip -> AccentRed
                                        state.isArmed -> AccentEmerald
                                        else -> Color(0xFF475569)
                                    }
                                )
                        )
                        Text(
                            text = "CamShield",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.testTag("app_title")
                        )
                        Text(
                            text = "P${state.personCount}  C${state.carCount}  A${state.animalCount}",
                            color = if (state.personCount + state.carCount + state.animalCount > 0) AccentEmerald else TextMuted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.feedSource == FeedSource.CAMERA) {
                            HeaderIconBtn(
                                icon = Icons.Default.Cameraswitch,
                                contentDescription = "Switch Front/Rear Camera",
                                tint = if (state.cameraProfile.useFrontCamera) AccentCyan else Color(0xFFE2E8F0),
                                highlighted = state.cameraProfile.useFrontCamera,
                                modifier = Modifier.testTag("btn_flip_camera"),
                                onClick = { viewModel.toggleFrontCamera() }
                            )
                            if (!state.cameraProfile.useFrontCamera) {
                                HeaderIconBtn(
                                    icon = if (state.torchEnabled) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                                    contentDescription = "Torch",
                                    tint = if (state.torchEnabled) AccentAmber else Color(0xFFE2E8F0),
                                    highlighted = state.torchEnabled,
                                    onClick = { viewModel.toggleTorch() }
                                )
                            }
                        }
                        HeaderIconBtn(
                            icon = Icons.Default.VisibilityOff,
                            contentDescription = "Hide UI",
                            tint = Color(0xFFE2E8F0),
                            highlighted = false,
                            modifier = Modifier.testTag("btn_toggle_ui"),
                            onClick = { viewModel.toggleHideAllUi() }
                        )
                    }
                }
                HorizontalDivider(color = Hairline, thickness = 1.dp)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black)
                ) {
                    ViewfinderStage(
                        state = state,
                        hasCameraPerm = hasCameraPerm,
                        onRequestCameraPerm = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) },
                        onSwitchToVideo = { viewModel.switchFeedSource(FeedSource.VIDEO_TEST) },
                        onPickVideo = launchVideoPicker,
                        onAttachVideoCapture = { viewModel.attachVideoCapture(it) },
                        onAnalyzeImage = { viewModel.analyzeCameraImage(it) },
                        onSelectRoi = { viewModel.selectRoi(it) },
                        onAddRoi = { x0, y0, x1, y1 -> viewModel.addRoi(x0, y0, x1, y1) },
                        onUpdateRoi = { id, x0, y0, x1, y1 -> viewModel.updateRoiGeometry(id, x0, y0, x1, y1) },
                        onUpdateTripwire = { x0, y0, x1, y1 -> viewModel.updateTripwireEndpoints(x0, y0, x1, y1) },
                        modifier = Modifier.fillMaxSize()
                    )

                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(HudScrim)
                                    .clickable { activeSheet = ActiveSheet.HARDWARE }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                                    .testTag("telemetry_bar")
                            ) {
                                Text(
                                    text = "${state.fps.toInt()}/${state.processingFps.toInt()}fps · ${chip?.activeDelegate?.label ?: "CPU"} ${"%.0f".format(state.inferenceMs)}ms · ${"%.0f".format(tel.batteryTempC)}°C",
                                    color = Color(0xFFE2E8F0),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(Modifier.width(8.dp))

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(HudScrim)
                                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(8.dp))
                                    .clickable {
                                        val next = if (state.feedSource == FeedSource.CAMERA) {
                                            FeedSource.VIDEO_TEST
                                        } else {
                                            FeedSource.CAMERA
                                        }
                                        viewModel.switchFeedSource(next)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                    .testTag("btn_switch_source"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = if (state.feedSource == FeedSource.CAMERA) Icons.Default.Videocam else Icons.Default.CameraAlt,
                                    contentDescription = "Switch Source",
                                    tint = AccentCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = if (state.feedSource == FeedSource.CAMERA) "Video" else "Live Cam",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        ContextRibbonBanner(
                            state = state,
                            onCancelDraw = { viewModel.toggleDrawRoiMode() },
                            onApplyToCam = { viewModel.transferVideoCalibrationToCamera(switchToLiveCamera = true) },
                            onDismissGuide = { viewModel.dismissAlignmentGuide() }
                        )
                    }

                    if (state.tripwire.enabled) {
                        Text(
                            text = "Tripwire ${state.tripwire.crossingCount}",
                            color = AccentAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(10.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(HudScrim)
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }

                HorizontalDivider(color = Hairline, thickness = 1.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DeckBg)
                ) {
                    if (state.feedSource == FeedSource.VIDEO_TEST) {
                        VideoTransportBar(
                            vp = state.videoPlayback,
                            onTogglePlay = { viewModel.toggleVideoPlayPause() },
                            onStep = { viewModel.stepVideoFrame() },
                            onToggleLoop = { viewModel.toggleVideoLoop() },
                            onSetSpeed = { viewModel.setVideoSpeed(it) },
                            onSeek = { viewModel.seekVideoTo(it) },
                            onPickVideo = launchVideoPicker
                        )
                        HorizontalDivider(color = Hairline, thickness = 1.dp)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(StripBg)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TargetMiniToggle("P", prof.detectPerson, AccentEmerald) {
                            viewModel.updateActiveProfile { it.copy(detectPerson = !it.detectPerson) }
                        }
                        TargetMiniToggle("C", prof.detectCar, AccentCyan) {
                            viewModel.updateActiveProfile { it.copy(detectCar = !it.detectCar) }
                        }
                        TargetMiniToggle("A", prof.detectAnimal, AccentAmber) {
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
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF172030))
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
                            val curSens = (if (editingCustomRoi) sel!!.sensitivity else prof.sensitivity).toFloat()
                            Slider(
                                value = curSens,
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

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { viewModel.toggleArmed() },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.isArmed) AccentEmerald else Color(0xFF263143)
                            ),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .height(38.dp)
                                .widthIn(min = 84.dp)
                                .testTag("btn_arm")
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
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        DeckActionButton(
                            icon = Icons.Default.Add,
                            label = "Zone",
                            active = state.drawRoiMode,
                            accent = AccentCyan,
                            onClick = { viewModel.toggleDrawRoiMode() }
                        )

                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .border(
                                    width = 3.dp,
                                    color = if (state.isRecordingClip) AccentRed else Color.White,
                                    shape = CircleShape
                                )
                                .clickable { viewModel.captureManualSnapshot() },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(if (state.isRecordingClip) AccentRed else Color.White)
                            )
                        }

                        DeckActionButton(
                            icon = Icons.Default.AutoFixHigh,
                            label = "Auto",
                            active = state.isCalibrating,
                            accent = AccentAmber,
                            modifier = Modifier.testTag("btn_auto_calib"),
                            onClick = { viewModel.startAutoCalibration() }
                        )

                        DeckActionButton(
                            icon = Icons.Default.Whatshot,
                            label = "Heat",
                            active = state.heatmapEnabled,
                            accent = AccentEmerald,
                            onClick = { viewModel.toggleHeatmap() }
                        )
                    }

                    HorizontalDivider(color = Hairline, thickness = 1.dp)

                    StudioBottomNavBar(
                        activeSheet = activeSheet,
                        watchZoneCount = state.rois.count { it.enabled && !it.isMask },
                        eventsCount = state.events.size,
                        onSelectSheet = { activeSheet = it }
                    )
                }
            }
        }

        if (activeSheet != ActiveSheet.NONE) {
            ModalBottomSheet(
                onDismissRequest = { activeSheet = ActiveSheet.NONE },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = DeckBg,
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
private fun ContextRibbonBanner(
    state: com.xnappi.vision.ui.XnappiUiState,
    onCancelDraw: () -> Unit,
    onApplyToCam: () -> Unit,
    onDismissGuide: () -> Unit
) {
    when {
        state.drawRoiMode -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xD90A1B2A))
                    .border(1.dp, AccentCyan.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Drag across preview to draw a Watch Zone",
                    color = AccentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Cancel",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onCancelDraw)
                )
            }
        }
        state.isCalibrating -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xE01A150B))
                    .border(1.dp, AccentAmber.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Auto-Calibrating · ${(state.calibrationProgress * 100).toInt()}%",
                        color = Color(0xFFFDE68A),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        state.calibrationStatusNote.ifBlank { "Sampling..." },
                        color = AccentAmber,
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
        }
        state.showTransferReady && state.feedSource == FeedSource.VIDEO_TEST -> {
            val cal = state.lastCalibResult
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xE006231A))
                    .border(1.dp, AccentEmerald.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Calibrated ${cal?.learnedZonesCount ?: 0} zone(s) · S${cal?.recommendedSensitivity ?: 74}%",
                    color = Color(0xFFA7F3D0),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Button(
                    onClick = onApplyToCam,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                    modifier = Modifier.height(28.dp)
                ) {
                    Text("Apply -> Cam", color = Color.Black, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        state.showAlignmentGuide && state.feedSource == FeedSource.CAMERA -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(HudScrim)
                    .border(1.dp, AccentEmerald.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Align camera frame with learned zones",
                    color = Color(0xFFD1FAE5),
                    fontSize = 11.sp
                )
                Text(
                    "Done",
                    color = AccentEmerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onDismissGuide)
                )
            }
        }
    }
}

@Composable
private fun VideoTransportBar(
    vp: com.xnappi.vision.model.VideoPlaybackState,
    onTogglePlay: () -> Unit,
    onStep: () -> Unit,
    onToggleLoop: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSeek: (Long) -> Unit,
    onPickVideo: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0E131D))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(
            onClick = onTogglePlay,
            modifier = Modifier.size(30.dp).testTag("btn_video_play_pause")
        ) {
            Icon(
                imageVector = if (vp.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = "Play/Pause",
                tint = AccentCyan,
                modifier = Modifier.size(19.dp)
            )
        }
        IconButton(
            onClick = onStep,
            modifier = Modifier.size(26.dp)
        ) {
            Icon(Icons.Default.SkipNext, contentDescription = "Step", tint = Color.White, modifier = Modifier.size(16.dp))
        }
        IconButton(
            onClick = onToggleLoop,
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
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable {
                    val nextSpd = when {
                        vp.speedMultiplier < 0.8f -> 1.0f
                        vp.speedMultiplier < 1.3f -> 1.5f
                        vp.speedMultiplier < 1.8f -> 2.0f
                        else -> 0.5f
                    }
                    onSetSpeed(nextSpd)
                }
                .padding(horizontal = 5.dp, vertical = 2.dp)
        )
        Slider(
            value = vp.positionMs.toFloat().coerceIn(0f, vp.durationMs.coerceAtLeast(100L).toFloat()),
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..vp.durationMs.coerceAtLeast(100L).toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = AccentCyan,
                activeTrackColor = AccentCyan,
                inactiveTrackColor = Color(0xFF1E293B)
            ),
            modifier = Modifier.weight(1f).height(24.dp)
        )
        Text(
            text = "MP4",
            color = AccentCyan,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF172030))
                .clickable(onClick = onPickVideo)
                .padding(horizontal = 7.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun StudioBottomNavBar(
    activeSheet: ActiveSheet,
    watchZoneCount: Int,
    eventsCount: Int,
    onSelectSheet: (ActiveSheet) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(StudioBg)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioNavTab(
            icon = Icons.Default.Tune,
            label = "Zones",
            selected = activeSheet == ActiveSheet.ROIS,
            badgeCount = watchZoneCount,
            modifier = Modifier.weight(1f).testTag("btn_sheet_rois"),
            onClick = { onSelectSheet(ActiveSheet.ROIS) }
        )
        StudioNavTab(
            icon = Icons.Default.Memory,
            label = "Engine",
            selected = activeSheet == ActiveSheet.HARDWARE,
            modifier = Modifier.weight(1f).testTag("btn_sheet_hardware"),
            onClick = { onSelectSheet(ActiveSheet.HARDWARE) }
        )
        StudioNavTab(
            icon = Icons.Default.Notifications,
            label = "Alerts",
            selected = activeSheet == ActiveSheet.PUSH,
            modifier = Modifier.weight(1f),
            onClick = { onSelectSheet(ActiveSheet.PUSH) }
        )
        StudioNavTab(
            icon = Icons.Default.PhotoLibrary,
            label = "Media",
            selected = activeSheet == ActiveSheet.EVENTS,
            badgeCount = eventsCount,
            modifier = Modifier.weight(1f),
            onClick = { onSelectSheet(ActiveSheet.EVENTS) }
        )
    }
}

@Composable
private fun ViewfinderStage(
    state: XnappiUiState,
    hasCameraPerm: Boolean,
    onRequestCameraPerm: () -> Unit,
    onSwitchToVideo: () -> Unit,
    onPickVideo: () -> Unit,
    onAttachVideoCapture: (VideoCapture<Recorder>?) -> Unit,
    onAnalyzeImage: (androidx.camera.core.ImageProxy) -> Unit,
    onSelectRoi: (Int?) -> Unit,
    onAddRoi: (Float, Float, Float, Float) -> Unit,
    onUpdateRoi: (Int, Float, Float, Float, Float) -> Unit,
    onUpdateTripwire: (Float, Float, Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        if (state.feedSource == FeedSource.CAMERA) {
            if (hasCameraPerm) {
                CameraPreviewSurface(
                    digitalZoom = state.digitalZoomRatio,
                    torchEnabled = state.torchEnabled,
                    cameraTargetFps = state.cameraProfile.cameraTargetFps,
                    analysisResolution = state.cameraProfile.analysisResolution,
                    useFrontCamera = state.cameraProfile.useFrontCamera,
                    allowLowLightSlowShutter = state.cameraProfile.autoNightBoost,
                    exposureEv = state.cameraProfile.exposureEv,
                    enableVideoCapture = state.pushSettings.saveVideoClips,
                    onAttachVideoCapture = onAttachVideoCapture,
                    onAnalyzeImage = onAnalyzeImage,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Allow camera access for live 50m detection",
                        color = Color(0xFFE2E8F0),
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onRequestCameraPerm,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                    ) {
                        Text("Allow Camera", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = onSwitchToVideo) {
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
                onSelectRoi = onSelectRoi,
                onAddRoi = onAddRoi,
                onUpdateRoi = onUpdateRoi,
                onUpdateTripwire = onUpdateTripwire,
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
                    } else if (state.selectedVideoUri == null) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.Videocam, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(44.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Select a real MP4 video clip to test detection",
                                color = Color(0xFFE2E8F0),
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = onPickVideo,
                                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                            ) {
                                Text("Open MP4 Video", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Decoding video frames...", color = TextMuted, fontSize = 13.sp)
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
                        onSelectRoi = onSelectRoi,
                        onAddRoi = onAddRoi,
                        onUpdateRoi = onUpdateRoi,
                        onUpdateTripwire = onUpdateTripwire,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderIconBtn(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlighted) tint.copy(alpha = 0.14f) else StripBg)
            .border(
                width = 1.dp,
                color = if (highlighted) tint.copy(alpha = 0.55f) else Hairline,
                shape = RoundedCornerShape(10.dp)
            )
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun TargetMiniToggle(
    letter: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) accent.copy(alpha = 0.2f) else Color(0xFF0A0E16))
            .border(1.dp, if (selected) accent else Hairline, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            color = if (selected) accent else Color(0xFF64748B),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun DeckActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) accent.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) accent else Color(0xFFE2E8F0),
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = if (active) accent else TextMuted,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun StudioNavTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeCount: Int = 0,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) AccentCyan else Color(0xFFCBD5E1),
                modifier = Modifier.size(20.dp)
            )
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(AccentEmerald)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = if (selected) AccentCyan else TextMuted,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun <T> SegmentedTrack(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    accent: Color = AccentCyan,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(SegmentTrack)
            .border(1.dp, Hairline, RoundedCornerShape(10.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { opt ->
            val isSel = opt == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSel) accent.copy(alpha = 0.2f) else Color.Transparent)
                    .border(
                        width = if (isSel) 1.dp else 0.dp,
                        color = if (isSel) accent.copy(alpha = 0.7f) else Color.Transparent,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clickable { onSelect(opt) }
                    .padding(vertical = 7.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelFor(opt),
                    color = if (isSel) accent else TextMuted,
                    fontSize = 11.sp,
                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalCamera2Interop::class)
@Composable
private fun CameraPreviewSurface(
    digitalZoom: Float,
    torchEnabled: Boolean,
    cameraTargetFps: Int,
    analysisResolution: AnalysisResolution,
    useFrontCamera: Boolean,
    allowLowLightSlowShutter: Boolean,
    exposureEv: Int,
    enableVideoCapture: Boolean,
    onAttachVideoCapture: (VideoCapture<Recorder>?) -> Unit,
    onAnalyzeImage: (androidx.camera.core.ImageProxy) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var providerRef by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var previewRef by remember { mutableStateOf<Preview?>(null) }
    var analysisRef by remember { mutableStateOf<ImageAnalysis?>(null) }
    var videoCapRef by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }

    DisposableEffect(context) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val rot = previewView.display?.rotation ?: return
                previewRef?.targetRotation = rot
                analysisRef?.targetRotation = rot
                videoCapRef?.targetRotation = rot
            }
        }
        dm?.registerDisplayListener(listener, null)
        onDispose {
            dm?.unregisterDisplayListener(listener)
        }
    }

    LaunchedEffect(digitalZoom, torchEnabled, exposureEv, useFrontCamera) {
        cameraRef?.cameraControl?.setZoomRatio(digitalZoom.coerceIn(1.0f, 4.0f))
        cameraRef?.cameraControl?.enableTorch(torchEnabled && !useFrontCamera)
        try {
            val idxRange = cameraRef?.cameraInfo?.exposureState?.exposureCompensationRange
            if (idxRange != null && exposureEv != 0) {
                cameraRef?.cameraControl?.setExposureCompensationIndex(
                    exposureEv.coerceIn(idxRange.lower, idxRange.upper)
                )
            } else if (idxRange != null) {
                cameraRef?.cameraControl?.setExposureCompensationIndex(0)
            }
        } catch (_: Throwable) {}
    }

    LaunchedEffect(cameraTargetFps, analysisResolution, enableVideoCapture, useFrontCamera, allowLowLightSlowShutter) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            val currentRot = previewView.display?.rotation ?: Surface.ROTATION_0
            val sharedResSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        Size(analysisResolution.width, analysisResolution.height),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()
            val previewBuilder = Preview.Builder()
                .setResolutionSelector(sharedResSelector)
                .setTargetRotation(currentRot)
            val analysisBuilder = ImageAnalysis.Builder()
                .setResolutionSelector(sharedResSelector)
                .setTargetRotation(currentRot)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)

            try {
                val fpsRange = pickClosestFpsRange(context, cameraTargetFps, useFrontCamera, allowLowLightSlowShutter)
                if (fpsRange != null) {
                    Camera2Interop.Extender(previewBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                    Camera2Interop.Extender(analysisBuilder)
                        .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                }
            } catch (_: Throwable) {}

            val preview = previewBuilder.build().also {
                previewRef = it
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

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
                VideoCapture.withOutput(recorder).also { vc -> vc.targetRotation = currentRot; videoCapRef = vc; onAttachVideoCapture(vc) }
            } else {
                videoCapRef = null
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
    useFront: Boolean,
    allowLowLightSlowShutter: Boolean
): Range<Int>? {
    return try {
        val mgr = context.getSystemService(android.content.Context.CAMERA_SERVICE) as? CameraManager ?: return null
        val desiredFacing = if (useFront) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        for (id in mgr.cameraIdList) {
            val chars = mgr.getCameraCharacteristics(id)
            if (chars.get(CameraCharacteristics.LENS_FACING) == desiredFacing) {
                val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: continue
                return if (allowLowLightSlowShutter && targetFps <= 30) {
                    // Prefer variable [10..15, targetFps] so Xiaomi ISP can extend exposure at night
                    ranges.minByOrNull { r ->
                        val upperDiff = kotlin.math.abs(r.upper - targetFps) * 4
                        val lowerPenalty = if (r.lower >= r.upper) 20 else kotlin.math.abs(r.lower - 12)
                        upperDiff + lowerPenalty
                    }
                } else {
                    ranges.minByOrNull { r ->
                        kotlin.math.abs(r.upper - targetFps) * 2 + kotlin.math.abs(r.lower - targetFps)
                    }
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Watch Zones & Heatmaps", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(onClick = { viewModel.syncGlobalToAllWatchRois() }) {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(15.dp), tint = AccentCyan)
                Spacer(Modifier.width(4.dp))
                Text("Sync Global", fontSize = 11.sp, color = AccentCyan)
            }
        }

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
                Text("Movement Heatmap", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Switch(checked = state.heatmapEnabled, onCheckedChange = { viewModel.toggleHeatmap() })
            }
            if (state.heatmapEnabled) {
                SegmentedTrack(
                    options = HeatmapPalette.values().toList(),
                    selected = state.heatmapPalette,
                    labelFor = { it.label },
                    accent = AccentAmber,
                    onSelect = { viewModel.setHeatmapPalette(it) }
                )
                Text("Opacity ${(state.heatmapAlpha * 100).toInt()}%", fontSize = 12.sp, color = TextMuted)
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
                Text("Tripwire (${state.tripwire.crossingCount} crossed)", fontSize = 14.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.resetTripwireCounter() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Reset Counter", tint = TextMuted)
                    }
                    Switch(checked = state.tripwire.enabled, onCheckedChange = { viewModel.toggleTripwire() })
                }
            }
            if (state.tripwire.enabled) {
                SegmentedTrack(
                    options = TripwireDirection.values().toList(),
                    selected = state.tripwire.direction,
                    labelFor = { it.label },
                    accent = AccentCyan,
                    onSelect = { viewModel.setTripwireDirection(it) }
                )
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
                    "Calibrated: S${cal.recommendedSensitivity}% · Conf ${(cal.recommendedConfidence * 100).toInt()}% · ${cal.recommendedProcFps} FPS",
                    fontSize = 12.sp,
                    color = Color(0xFF6EE7B7),
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Noise ${"%.1f".format(cal.ambientNoiseRms)} · Observed ${cal.observedTargetsCount} targets · ${cal.learnedZonesCount} zones",
                    fontSize = 11.sp,
                    color = Color(0xFFA7F3D0)
                )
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
                Text("+ Watch Zone", fontSize = 12.sp)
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
                    .background(if (isSelected) Color(0xFF172033) else CardBg)
                    .border(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) AccentCyan else CardBorder,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { viewModel.selectRoi(roi.id) }
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (roi.isMask) "${roi.name} (Mask)" else roi.name,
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
                            color = TextMuted,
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
                    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
                    OutlinedTextField(
                        value = roi.name,
                        onValueChange = { txt -> viewModel.updateRoiConfig(roi.id) { it.copy(name = txt.take(24)) } },
                        label = { Text("Zone Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Sync With Global", fontSize = 12.sp)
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
                    Text("Zone Pace: ${roi.paceFps} FPS", fontSize = 12.sp, color = AccentCyan)
                    Slider(
                        value = roi.paceFps.toFloat(),
                        onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(paceFps = v.toInt()) } },
                        valueRange = 1f..30f
                    )
                    if (!roi.useGlobalConfig) {
                        Text("Zone Sensitivity: ${roi.sensitivity}%", fontSize = 12.sp)
                        Slider(
                            value = roi.sensitivity.toFloat(),
                            onValueChange = { v -> viewModel.updateRoiConfig(roi.id) { it.copy(sensitivity = v.toInt()) } },
                            valueRange = 1f..100f
                        )
                        Text("Zone Confidence: ${(roi.confidenceThreshold * 100).toInt()}%", fontSize = 12.sp, color = AccentCyan)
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TargetMiniToggle("P", roi.detectPerson, AccentEmerald) {
                                viewModel.updateRoiConfig(roi.id) { it.copy(detectPerson = !it.detectPerson) }
                            }
                            TargetMiniToggle("C", roi.detectCar, AccentCyan) {
                                viewModel.updateRoiConfig(roi.id) { it.copy(detectCar = !it.detectCar) }
                            }
                            TargetMiniToggle("A", roi.detectAnimal, AccentAmber) {
                                viewModel.updateRoiConfig(roi.id) { it.copy(detectAnimal = !it.detectAnimal) }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Dwell: ${roi.dwellSeconds}s · Cooldown: ${roi.cooldownSec}s", fontSize = 12.sp)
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Engine & Benchmarks", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            TextButton(onClick = { viewModel.resetDetectionCounters() }) {
                Text("Reset Counts", fontSize = 12.sp, color = Color(0xFFF87171))
            }
        }

        // 2x2 Hardware KPI Grid
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile(
                title = "AI Latency",
                value = "${"%.1f".format(state.inferenceMs)} ms",
                sub = "${chip?.activeDelegate?.label ?: "CPU"} Active",
                accent = AccentCyan,
                modifier = Modifier.weight(1f)
            )
            KpiTile(
                title = "Feed / AI FPS",
                value = "${state.fps.toInt()} / ${state.processingFps.toInt()}",
                sub = "Target ${profile.cameraTargetFps}fps",
                accent = AccentEmerald,
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiTile(
                title = "CPU / GPU",
                value = "${tel.cpuUsagePct}% / ${tel.gpuUsagePct}%",
                sub = "${tel.cpuFreqMhz} MHz · ${tel.gpuSource}",
                accent = Color(0xFFA78BFA),
                modifier = Modifier.weight(1f)
            )
            KpiTile(
                title = "Thermal / Batt",
                value = "${"%.1f".format(tel.batteryTempC)}°C",
                sub = "${tel.batteryPct}% · ${tel.ramUsedMb}/${tel.ramTotalMb}MB",
                accent = AccentAmber,
                modifier = Modifier.weight(1f)
            )
        }

        // Compute Backend Benchmark Card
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
                    Text("Backend Speed Test", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    if (chip != null) {
                        Text("${chip.deviceModel} · ${chip.socName}", fontSize = 11.sp, color = TextMuted)
                    }
                }
                TextButton(onClick = { viewModel.runComputeBenchmark() }) {
                    Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(15.dp), tint = AccentCyan)
                    Spacer(Modifier.width(4.dp))
                    Text("Test All", fontSize = 11.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                }
            }

            Text("AI Model Profile", fontSize = 11.sp, color = TextMuted)
            SegmentedTrack(
                options = AiModelMode.values().toList(),
                selected = state.aiModelMode,
                labelFor = { it.label },
                accent = AccentEmerald,
                onSelect = { viewModel.setAiModelMode(it) }
            )
            Text("Compute Delegate", fontSize = 11.sp, color = TextMuted)
            SegmentedTrack(
                options = AcceleratorMode.values().toList(),
                selected = state.requestedAccelerator,
                labelFor = { it.label },
                accent = AccentCyan,
                onSelect = { viewModel.setAcceleratorMode(it) }
            )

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
                            .background(if (res.isSelected) Color(0xFF0A2018) else SegmentTrack)
                            .border(1.dp, if (res.isSelected) AccentEmerald.copy(alpha = 0.55f) else Hairline, RoundedCornerShape(10.dp))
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
                                text = if (res.supported) "${"%.1f".format(res.avgMs)} ms (${res.maxFps} FPS)" else "Unavailable",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = if (res.supported) AccentCyan else Color(0xFF64748B)
                            )
                        }
                        LinearProgressIndicator(
                            progress = { barFraction },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = barColor,
                            trackColor = StudioBg
                        )
                        Text(res.note, fontSize = 10.sp, color = TextMuted)
                    }
                }
            }
            Text(
                text = "20–35ms per Stage-2 pass is normal for quantized INT8 on Snapdragon 732G. Rust Stage-1 skips empty frames in ~2ms.",
                fontSize = 10.sp,
                color = TextMuted
            )
        }

        // Precision & Motion Gate Card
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
                    Text("Motion Gate (Empty Room Filter)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("Requires real pixel change inside predicted boxes", fontSize = 11.sp, color = TextMuted)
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Ignore Stationary / Parked Cars", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("Locks parked vehicles and ignores nearby passersby glints", fontSize = 11.sp, color = TextMuted)
                }
                Switch(
                    checked = profile.ignoreStationaryCars,
                    onCheckedChange = { v -> viewModel.updateActiveProfile { it.copy(ignoreStationaryCars = v) } }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Confidence Cutoff (${(profile.confidenceThreshold * 100).toInt()}%)", fontSize = 13.sp, color = AccentCyan, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { viewModel.syncGlobalToAllWatchRois() }) {
                    Text("Sync Zones", fontSize = 11.sp, color = AccentEmerald)
                }
            }
            Slider(
                value = profile.confidenceThreshold,
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(confidenceThreshold = v, calibratedFrom = "Manual") } },
                valueRange = 0.25f..0.90f
            )
            Text("Min Box (${"%.1f".format(profile.minBoxSizePct)}%) · Max (${profile.maxBoxSizePct.toInt()}%)", fontSize = 12.sp)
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
            Text("NMS IoU (${(profile.nmsIouThreshold * 100).toInt()}%) · Rust Stride (${profile.strideStep})", fontSize = 12.sp)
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
            val (curNightGain, curNightRelax) = XnappiViewModel.computeNightAdaptation(profile, state.avgSceneLuma)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto Night Vision (Luma ${state.avgSceneLuma.toInt()})", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    val note = if (curNightGain > 1.05f) {
                        "Active: ${"%.1f".format(curNightGain)}x stretch · -${(curNightRelax * 100).toInt()}% night cutoff"
                    } else {
                        "Auto-engages contrast stretch & shadow lift in darkness"
                    }
                    Text(note, fontSize = 10.sp, color = if (curNightGain > 1.05f) AccentEmerald else TextMuted)
                }
                Switch(
                    checked = profile.autoNightBoost,
                    onCheckedChange = { v -> viewModel.updateActiveProfile { it.copy(autoNightBoost = v) } }
                )
            }
            if (!profile.autoNightBoost) {
                Text("Manual Night Gain (${"%.1f".format(profile.nightBoostGain)}x)", fontSize = 12.sp, color = AccentCyan)
                Slider(
                    value = profile.nightBoostGain,
                    onValueChange = { v -> viewModel.updateActiveProfile { it.copy(nightBoostGain = v) } },
                    valueRange = 1.0f..2.5f
                )
            }
            Text("Dwell Time (${profile.dwellSeconds}s)", fontSize = 12.sp)
            Slider(
                value = profile.dwellSeconds.toFloat(),
                onValueChange = { v -> viewModel.updateActiveProfile { it.copy(dwellSeconds = v.toInt()) } },
                valueRange = 0f..10f
            )
        }

        // Camera FPS & Optics Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Camera Target FPS (${profile.cameraTargetFps}fps)", fontSize = 12.sp, color = AccentCyan, fontWeight = FontWeight.SemiBold)
            SegmentedTrack(
                options = listOf(15, 24, 30, 60),
                selected = profile.cameraTargetFps,
                labelFor = { "${it}fps" },
                accent = AccentCyan,
                onSelect = { viewModel.setCameraTargetFps(it) }
            )
            Text("AI Processing Cap (${profile.processingTargetFps} FPS)", fontSize = 12.sp, color = AccentEmerald)
            Slider(
                value = profile.processingTargetFps.toFloat(),
                onValueChange = { viewModel.setProcessingTargetFps(it.toInt()) },
                valueRange = 1f..30f
            )
            Text("Analysis Resolution", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            SegmentedTrack(
                options = AnalysisResolution.values().toList(),
                selected = profile.analysisResolution,
                labelFor = { it.label },
                accent = AccentCyan,
                onSelect = { viewModel.setAnalysisResolution(it) }
            )
            Text("Zoom (${"%.1f".format(state.digitalZoomRatio)}x) · EV (${profile.exposureEv})", fontSize = 12.sp)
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
private fun KpiTile(
    title: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(title, fontSize = 10.sp, color = TextMuted, maxLines = 1)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = accent, maxLines = 1)
        Text(sub, fontSize = 10.sp, color = Color(0xFFCBD5E1), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Alerts & Storage", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Button(
                onClick = { viewModel.sendTestPushAlert() },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
            ) {
                Icon(Icons.Default.Send, contentDescription = null, tint = Color.Black, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text("Test Push", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Save Location", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Choose where snapshots and MP4 videos go", fontSize = 11.sp, color = TextMuted)
                }
                TextButton(onClick = onPickCustomFolder) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp), tint = AccentCyan)
                    Spacer(Modifier.width(4.dp))
                    Text("Pick Folder", fontSize = 11.sp, color = AccentCyan, fontWeight = FontWeight.Bold)
                }
            }
            SaveLocationMode.values().forEach { mode ->
                val selected = ps.saveLocationMode == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Color(0xFF0A2018) else SegmentTrack)
                        .border(
                            1.dp,
                            if (selected) AccentEmerald.copy(alpha = 0.6f) else Hairline,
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
                            color = TextMuted
                        )
                    }
                    if (selected) {
                        Icon(Icons.Default.Check, contentDescription = "Selected", tint = AccentEmerald, modifier = Modifier.size(16.dp))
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
                Text("Instant Heads-Up Notifications", fontSize = 14.sp)
                Switch(checked = ps.localNotificationsEnabled, onCheckedChange = { v -> viewModel.updatePushSettings { it.copy(localNotificationsEnabled = v) } })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Audio Deterrent Beep", fontSize = 14.sp)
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

        Text("Alert Cooldown (${ps.cooldownSec}s)", fontSize = 12.sp, color = TextMuted)
        Slider(
            value = ps.cooldownSec.toFloat(),
            onValueChange = { v -> viewModel.updatePushSettings { it.copy(cooldownSec = v.toInt()) } },
            valueRange = 2f..60f
        )
        Text("MP4 Duration (${ps.clipDurationSec}s) · JPEG Quality (${ps.jpegQuality}%)", fontSize = 12.sp, color = TextMuted)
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
    val fmt = remember { SimpleDateFormat("HH:mm · MMM d", Locale.US) }
    var filter by remember { mutableStateOf(MediaFilter.ALL) }
    val filtered = remember(state.events, filter) {
        when (filter) {
            MediaFilter.ALL -> state.events
            MediaFilter.PHOTOS -> state.events.filter { it.imageUri != null }
            MediaFilter.VIDEOS -> state.events.filter { it.videoUri != null }
        }
    }
    val rows = remember(filtered) { filtered.chunked(2) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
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

        SegmentedTrack(
            options = MediaFilter.values().toList(),
            selected = filter,
            labelFor = {
                when (it) {
                    MediaFilter.ALL -> "All (${state.events.size})"
                    MediaFilter.PHOTOS -> "Photos"
                    MediaFilter.VIDEOS -> "Videos"
                }
            },
            accent = AccentCyan,
            onSelect = { filter = it }
        )

        if (filtered.isEmpty()) {
            Text(
                "No captured photos or videos yet. Tap the white Shutter button or arm motion capture to record.",
                color = TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(vertical = 28.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(380.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(rows, key = { pair -> pair.joinToString("-") { it.id.toString() } }) { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { ev ->
                            MediaGridCard(
                                event = ev,
                                timestampText = fmt.format(Date(ev.timestampMs)),
                                viewModel = viewModel,
                                onOpen = { onInspectEvent(ev) },
                                onDelete = { viewModel.deleteEvent(ev.id) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@Composable
private fun MediaGridCard(
    event: DetectionEvent,
    timestampText: String,
    viewModel: XnappiViewModel,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val thumbBmp by produceState<Bitmap?>(initialValue = null, event.imageUri, event.videoUri) {
        value = withContext(Dispatchers.IO) {
            when {
                event.imageUri != null -> viewModel.loadEventThumbnail(event.imageUri, isVideo = false)
                event.videoUri != null -> viewModel.loadEventThumbnail(event.videoUri, isVideo = true)
                else -> null
            }
        }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            if (thumbBmp != null && !thumbBmp!!.isRecycled) {
                Image(
                    bitmap = thumbBmp!!.asImageBitmap(),
                    contentDescription = event.rawLabel,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = if (event.videoUri != null) Icons.Default.Videocam else Icons.Default.PhotoLibrary,
                    contentDescription = null,
                    tint = Color(0xFF475569),
                    modifier = Modifier.size(28.dp)
                )
            }
            if (event.videoUri != null) {
                Icon(
                    imageVector = Icons.Default.PlayCircleFilled,
                    contentDescription = "Video",
                    tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.size(30.dp)
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(0x99000000))
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, contentDescription = "Delete", tint = Color.White, modifier = Modifier.size(13.dp))
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xC8000000))
                        )
                    )
            )
        }
        Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
            Text(
                text = "${event.category.label} · ${(event.confidence * 100).toInt()}%",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${event.roiName} · $timestampText",
                color = TextMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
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
                .background(StudioBg)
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
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            if (event.imageUri != null && event.videoUri != null) {
                SegmentedTrack(
                    options = listOf(false, true),
                    selected = showVideoTab,
                    labelFor = { if (it) "Captured Video" else "Captured Photo" },
                    accent = AccentCyan,
                    onSelect = { showVideoTab = it }
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black)
                    .border(1.dp, CardBorder, RoundedCornerShape(14.dp)),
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
                            color = TextMuted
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
