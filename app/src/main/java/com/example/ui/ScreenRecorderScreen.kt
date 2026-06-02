package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.RecordingEntity
import com.example.ui.theme.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScreenRecorderScreen(
    viewModel: RecordingViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val elapsedSeconds by viewModel.recordingDuration.collectAsStateWithLifecycle()
    val countdownRemaining by viewModel.countdownRemaining.collectAsStateWithLifecycle()
    
    val recordAudio by viewModel.recordAudio.collectAsStateWithLifecycle()
    val audioMode by viewModel.audioMode.collectAsStateWithLifecycle()
    val selectedQuality by viewModel.selectedQuality.collectAsStateWithLifecycle()
    val countdownSeconds by viewModel.countdownSeconds.collectAsStateWithLifecycle()
    
    var activeVideoPreviewPath by remember { mutableStateOf<String?>(null) }
    var recordingToDelete by remember { mutableStateOf<RecordingEntity?>(null) }

    // MediaProjection Result Launcher
    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val metrics = android.util.DisplayMetrics()
            val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
            if (windowManager != null) {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    try {
                        context.display?.getRealMetrics(metrics)
                    } catch (e: Exception) {
                        try {
                            @Suppress("DEPRECATION")
                            windowManager.defaultDisplay.getRealMetrics(metrics)
                        } catch (ex: Exception) {
                            val dm = context.resources.displayMetrics
                            metrics.widthPixels = dm.widthPixels
                            metrics.heightPixels = dm.heightPixels
                            metrics.densityDpi = dm.densityDpi
                        }
                    }
                } else {
                    try {
                        @Suppress("DEPRECATION")
                        windowManager.defaultDisplay.getRealMetrics(metrics)
                    } catch (e: Exception) {
                        val dm = context.resources.displayMetrics
                        metrics.widthPixels = dm.widthPixels
                        metrics.heightPixels = dm.heightPixels
                        metrics.densityDpi = dm.densityDpi
                    }
                }
            } else {
                val dm = context.resources.displayMetrics
                metrics.widthPixels = dm.widthPixels
                metrics.heightPixels = dm.heightPixels
                metrics.densityDpi = dm.densityDpi
            }

            viewModel.startService(
                resultCode = result.resultCode,
                resultData = result.data!!,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                screenDpi = metrics.densityDpi
            )
        } else {
            Toast.makeText(context, "Screen recording permission was denied", Toast.LENGTH_SHORT).show()
            viewModel.cancelCountdown()
        }
    }

    val triggerCountdownThenCapture = {
        viewModel.startRecordingCountdown {
            val projectionManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(projectionManager.createScreenCaptureIntent())
        }
    }

    // Permission Launchers
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            viewModel.setAudioMode("NONE")
            Toast.makeText(context, "Audio permission denied. Starting video-only recording.", Toast.LENGTH_SHORT).show()
        }
        triggerCountdownThenCapture()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    // Request Notification permission on Android 13+
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Listen to ViewModel system feedback events
    LaunchedEffect(viewModel.uiEvent) {
        viewModel.uiEvent.collectLatest { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val startRecordingFlow = {
        val hasMicPermission = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        val needsAudioPermission = audioMode != "NONE"

        if (needsAudioPermission && !hasMicPermission) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            triggerCountdownThenCapture()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(SophisticatedBg),
        containerColor = SophisticatedBg
    ) { innerPadding ->
        val pagerState = rememberPagerState(
            initialPage = 0,
            pageCount = { 2 }
        )
        val coroutineScope = rememberCoroutineScope()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp)
            ) {
                // Spacious top margin to offset the status bar and start beautifully
                Spacer(modifier = Modifier.height(24.dp))

                // Segmented Custom Tabs Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SophisticatedContainer, RoundedCornerShape(16.dp))
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("Recorder", "Saved Recordings").forEachIndexed { index, title ->
                        val selected = pagerState.currentPage == index
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) SophisticatedDeepAccent else Color.Transparent)
                                .clickable {
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(index)
                                    }
                                }
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = title,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) SophisticatedPurple else SophisticatedMutedText
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f),
                    userScrollEnabled = !isRecording
                ) { page ->
                    if (page == 0) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Top
                        ) {

                // Core Main Content: Viewfinder Status Orb with orbit pulse ring
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (countdownRemaining != null) {
                        // Outstanding Big Countdown Text Number
                        Text(
                            text = countdownRemaining.toString(),
                            fontSize = 80.sp,
                            fontWeight = FontWeight.Black,
                            color = SophisticatedPurple,
                            fontFamily = FontFamily.SansSerif
                        )
                    } else {
                        // Elegant Orbiting Pulse Ring dashed outline rotation animation is created here natively
                        val infiniteTransition = rememberInfiniteTransition(label = "viewfinder_orbit")
                        val dashPhase by infiniteTransition.animateFloat(
                            initialValue = 0f,
                            targetValue = 60f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(2200, easing = LinearEasing),
                                repeatMode = RepeatMode.Restart
                            ),
                            label = "dashed_rotation"
                        )
                        
                        val activeScale = rememberInfiniteTransition(label = "").animateFloat(
                            initialValue = 1.0f,
                            targetValue = if (isRecording) 1.05f else 1.0f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(1200, easing = LinearEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "pulsing_scale"
                        )

                        Box(
                            modifier = Modifier
                                .size(190.dp)
                                .scale(activeScale.value)
                                .drawBehind {
                                    drawCircle(
                                        color = SophisticatedBorder,
                                        style = Stroke(
                                            width = 2.dp.toPx(),
                                            pathEffect = PathEffect.dashPathEffect(
                                                floatArrayOf(24f, 16f),
                                                phase = dashPhase
                                            )
                                        )
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            // Central viewfinder plate (bg-[#2B2930])
                            Box(
                                modifier = Modifier
                                    .size(165.dp)
                                    .clip(CircleShape)
                                    .background(SophisticatedContainer)
                                    .border(1.dp, SophisticatedBorder.copy(alpha = 0.3f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    // Live Timer display or static ready
                                    Text(
                                        text = if (isRecording) {
                                            formatRecordingDuration(elapsedSeconds)
                                        } else {
                                            "00:00"
                                        },
                                        color = SophisticatedPurple,
                                        fontSize = 32.sp,
                                        fontWeight = FontWeight.Light,
                                        fontFamily = FontFamily.Monospace,
                                        letterSpacing = (-1).sp
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (isRecording) "RECORDING ACTIVE" else "READY TO RECORD",
                                        fontSize = 9.sp,
                                        color = SophisticatedMutedText,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.5.sp
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // Preferences Quick Settings Grid (matches HTML design layout structure)
                AnimatedVisibility(
                    visible = !isRecording && countdownRemaining == null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 1. Record Audio Preference Card (Cycles through: NONE, MEDIA, MEDIA_MIC)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(SophisticatedContainer)
                                    .border(1.dp, SophisticatedBorder, RoundedCornerShape(24.dp))
                                    .clickable {
                                        val nextMode = when (audioMode) {
                                            "NONE" -> "MEDIA"
                                            "MEDIA" -> "MEDIA_MIC"
                                            else -> "NONE"
                                        }
                                        viewModel.setAudioMode(nextMode)
                                    }
                                    .padding(14.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = when (audioMode) {
                                                "NONE" -> Icons.Default.MicOff
                                                "MEDIA" -> Icons.Default.VolumeUp
                                                else -> Icons.Default.Mic
                                            },
                                            contentDescription = null,
                                            tint = if (audioMode != "NONE") SophisticatedPurple else SophisticatedMutedText,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        // Indicator bullet badge
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(SophisticatedDeepAccent)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = when (audioMode) {
                                                    "NONE" -> "NONE"
                                                    "MEDIA" -> "MEDIA"
                                                    else -> "MED & MIC"
                                                },
                                                fontSize = 8.sp,
                                                fontWeight = FontWeight.Black,
                                                color = SophisticatedPurple
                                            )
                                        }
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "Record Sound",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = SophisticatedText
                                        )
                                        Text(
                                            text = when (audioMode) {
                                                "NONE" -> "Muted (no audio)"
                                                "MEDIA" -> "Device audio only"
                                                else -> "Mic + device audio"
                                            },
                                            fontSize = 9.sp,
                                            color = SophisticatedMutedText
                                        )
                                    }
                                }
                            }

                            // 2. Performance & Quality cycle selection
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(SophisticatedContainer)
                                    .border(1.dp, SophisticatedBorder, RoundedCornerShape(24.dp))
                                    .clickable {
                                        val nextQuality = when (selectedQuality) {
                                            "LOW" -> "MEDIUM"
                                            "MEDIUM" -> "HIGH"
                                            else -> "LOW"
                                        }
                                        viewModel.selectedQuality.value = nextQuality
                                    }
                                    .padding(14.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Speed,
                                            contentDescription = null,
                                            tint = SophisticatedPurple,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        // Indicator bullet badge
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(SophisticatedDeepAccent)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = selectedQuality,
                                                fontSize = 8.sp,
                                                fontWeight = FontWeight.Black,
                                                color = SophisticatedPurple
                                            )
                                        }
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "Video Resolution",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = SophisticatedText
                                        )
                                        Text(
                                            text = when (selectedQuality) {
                                                "LOW" -> "Lite (480p) mode"
                                                "MEDIUM" -> "Smooth HD 720p"
                                                else -> "Crisp Full HD 1080p"
                                            },
                                            fontSize = 9.sp,
                                            color = SophisticatedMutedText
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // 3. Countdown delay selector card
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(SophisticatedContainer)
                                    .border(1.dp, SophisticatedBorder, RoundedCornerShape(24.dp))
                                    .clickable {
                                        val nextDelay = when (countdownSeconds) {
                                            0 -> 3
                                            3 -> 5
                                            5 -> 10
                                            else -> 0
                                        }
                                        viewModel.countdownSeconds.value = nextDelay
                                    }
                                    .padding(14.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Timer,
                                            contentDescription = null,
                                            tint = SophisticatedPurple,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = if (countdownSeconds == 0) "Immediate" else "${countdownSeconds}s delay",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = SophisticatedText
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "Countdown",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = SophisticatedText
                                        )
                                        Text(
                                            text = "Prep time before capture",
                                            fontSize = 9.sp,
                                            color = SophisticatedMutedText
                                        )
                                    }
                                }
                            }

                            // 4. Approximate Space Counter / Specs status card
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(SophisticatedContainer)
                                    .border(1.dp, SophisticatedBorder, RoundedCornerShape(24.dp))
                                    .clickable {
                                        Toast.makeText(context, "Standard storage partition is mapped", Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(14.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.SdCard,
                                            contentDescription = null,
                                            tint = SophisticatedText,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = "MP4 File",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = SophisticatedMutedText
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = "Device Format",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = SophisticatedText
                                        )
                                        Text(
                                            text = "Storage: H264 high speed",
                                            fontSize = 9.sp,
                                            color = SophisticatedMutedText
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Primary Start/Stop Giant Button in the bottom footer row
                Spacer(modifier = Modifier.height(18.dp))
                
                Button(
                    onClick = {
                        if (isRecording) {
                            viewModel.stopRecording()
                        } else {
                            startRecordingFlow()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("record_toggle_bar"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRecording) Color(0xFFFF5252) else SophisticatedPurple,
                        contentColor = if (isRecording) Color.White else SophisticatedDeepAccent
                    ),
                    shape = RoundedCornerShape(28.dp),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Orb style dynamic icon indicator
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (isRecording) Color.White else SophisticatedDeepAccent)
                        )
                        Text(
                            text = if (isRecording) "STOP ACTIVE CAPTURE" else "START RECORDING SCREEN",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                }

                        }
                    } else {
                        // Page 1: Saved Recordings Screen
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Top
                        ) {
                            Text(
                                text = "Saved Recordings",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = SophisticatedText,
                                fontFamily = FontFamily.SansSerif,
                                modifier = Modifier.padding(top = 16.dp, bottom = 10.dp)
                            )

                            if (recordings.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(24.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.VideoCall,
                                            contentDescription = null,
                                            tint = SophisticatedMutedText,
                                            modifier = Modifier.size(52.dp)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = "No recordings found",
                                            fontSize = 13.sp,
                                            color = SophisticatedText,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "Record your screen and find your saved videos here. Tap the start button above to launch!",
                                            fontSize = 10.sp,
                                            color = SophisticatedMutedText,
                                            textAlign = TextAlign.Center,
                                            lineHeight = 15.sp
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    contentPadding = PaddingValues(bottom = 16.dp)
                                ) {
                                    items(recordings) { item ->
                                        RecordingItem(
                                            entity = item,
                                            onPlay = { activeVideoPreviewPath = item.filePath },
                                            onExport = { viewModel.exportToGallery(item) },
                                            onDelete = { recordingToDelete = item },
                                            onShare = { shareRecordingVideo(context, item) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            
            // Countdown Cancellation Button Overlay
            if (countdownRemaining != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable(enabled = true) {}, 
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(
                        modifier = Modifier.padding(bottom = 60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Get ready to record screen...",
                            color = SophisticatedText,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(bottom = 16.dp)
                        )
                        Button(
                            onClick = { viewModel.cancelCountdown() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252)),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Icon(Icons.Default.Cancel, contentDescription = null, tint = Color.White)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Cancel Countdown", color = Color.White)
                        }
                    }
                }
            }
        }
    }

    // Video Preview Dialog
    activeVideoPreviewPath?.let { path ->
        VideoPlayerDialog(
            videoPath = path,
            onDismissRequest = { activeVideoPreviewPath = null }
        )
    }

    // Confirm Delete Dialog
    recordingToDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { recordingToDelete = null },
            title = { Text("Delete This Walkthrough?") },
            text = { Text("This will permanently delete '${item.title}' and free device memory space.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteRecording(item)
                        recordingToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFFF5252))
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { recordingToDelete = null }) {
                    Text("Cancel", color = SophisticatedText)
                }
            }
        )
    }
}

@Composable
fun RecordingItem(
    entity: RecordingEntity,
    onPlay: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SophisticatedContainer,
        border = BorderStroke(1.dp, SophisticatedBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPlay() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Play Button Thumbnail inside high-contrast gradient housing
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(SophisticatedDeepAccent, Color(0xFF4A1F9C))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Play preview",
                    tint = SophisticatedPurple,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Center: Info Text block
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = entity.title,
                    fontWeight = FontWeight.SemiBold,
                    color = SophisticatedText,
                    fontSize = 14.sp,
                    maxLines = 1
                )
                
                Spacer(modifier = Modifier.height(3.dp))
                
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = formatRecordingDuration(entity.durationMs / 1000),
                        fontSize = 11.sp,
                        color = SophisticatedMutedText
                    )
                    
                    Text(
                        text = "•",
                        fontSize = 11.sp,
                        color = SophisticatedBorder
                    )
                    
                    Text(
                        text = formatRecordFileSize(entity.fileSize),
                        fontSize = 11.sp,
                        color = SophisticatedMutedText
                    )

                    if (entity.isMicRecorded) {
                        Text(
                            text = "•",
                            fontSize = 11.sp,
                            color = SophisticatedBorder
                        )
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = "Audio Captured",
                            tint = SophisticatedPurple,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                
                Spacer(modifier = Modifier.height(2.dp))
                
                Text(
                    text = formatRecordTimestamp(entity.timestamp),
                    fontSize = 10.sp,
                    color = SophisticatedMutedText.copy(alpha = 0.8f)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Right: Three neat, circular icon action buttons with safe spacing
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Share
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(SophisticatedBorder.copy(alpha = 0.4f))
                        .clickable { onShare() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "Share",
                        tint = SophisticatedText,
                        modifier = Modifier.size(14.dp)
                    )
                }

                // Export
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(SophisticatedBorder.copy(alpha = 0.4f))
                        .clickable { onExport() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Save,
                        contentDescription = "Export to gallery",
                        tint = SophisticatedText,
                        modifier = Modifier.size(14.dp)
                    )
                }

                // Delete (highlighted in soft red background)
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF5C1E26))
                        .clickable { onDelete() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete",
                        tint = Color(0xFFFFB4AB),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun VideoPlayerDialog(
    videoPath: String,
    onDismissRequest: () -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .padding(10.dp),
            shape = RoundedCornerShape(24.dp),
            color = SophisticatedContainer,
            border = BorderStroke(1.dp, SophisticatedBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Walkthrough Preview",
                    color = SophisticatedText,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                var isPlaying by remember { mutableStateOf(true) }
                var videoViewRef by remember { mutableStateOf<android.widget.VideoView?>(null) }

                DisposableEffect(Unit) {
                    onDispose {
                        try {
                            videoViewRef?.stopPlayback()
                        } catch (e: Exception) {
                            // Safely swallow playback clean up failures on disposal
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            android.widget.VideoView(ctx).apply {
                                setVideoPath(videoPath)
                                setOnCompletionListener {
                                    seekTo(0)
                                    start()
                                    isPlaying = true
                                }
                                setOnClickListener {
                                    if (isPlaying) {
                                        pause()
                                        isPlaying = false
                                    } else {
                                        start()
                                        isPlaying = true
                                    }
                                }
                                start()
                                videoViewRef = this
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        update = { }
                    )

                    if (!isPlaying) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.5f))
                                .clickable {
                                    videoViewRef?.let {
                                        it.start()
                                        isPlaying = true
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play",
                                tint = Color.White,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Tap on picture frame to Play or Pause preview",
                    fontSize = 10.sp,
                    color = SophisticatedMutedText
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = onDismissRequest,
                    colors = ButtonDefaults.buttonColors(containerColor = SophisticatedBorder),
                    modifier = Modifier.align(Alignment.End),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Close", color = SophisticatedText, fontSize = 12.sp)
                }
            }
        }
    }
}

// Helpers unchanged
fun formatRecordingDuration(seconds: Long): String {
    val sec = seconds % 60
    val min = (seconds / 60) % 60
    val hrs = seconds / 3600
    return if (hrs > 0) {
        String.format(Locale.getDefault(), "%02d:%02d:%02d", hrs, min, sec)
    } else {
        String.format(Locale.getDefault(), "%02d:%02d", min, sec)
    }
}

fun formatRecordFileSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB")
    val digitGroups = (Math.log10(bytes.toDouble()) / Math.log10(1024.0)).toInt()
    return String.format(Locale.getDefault(), "%.1f %s", bytes / Math.pow(1024.0, digitGroups.toDouble()), units[digitGroups])
}

fun formatRecordTimestamp(timestamp: Long): String {
    val sdf = java.text.SimpleDateFormat("MMM dd, yyyy · hh:mm a", Locale.getDefault())
    return sdf.format(java.util.Date(timestamp))
}

fun shareRecordingVideo(context: Context, entity: RecordingEntity) {
    val file = java.io.File(entity.filePath)
    if (!file.exists()) {
        Toast.makeText(context, "Recording file does not exist", Toast.LENGTH_SHORT).show()
        return
    }

    try {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share Screen Recording"))
    } catch (e: Exception) {
        Toast.makeText(context, "Error sharing video: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}
