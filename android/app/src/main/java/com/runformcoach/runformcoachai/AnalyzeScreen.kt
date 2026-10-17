package com.runformcoach.runformcoachai

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import java.io.IOException

private data class VideoMode(
    val key: String,
    val labelRes: Int,
    val descriptionRes: Int,
)

private val videoModes =
    listOf(
        VideoMode("side", R.string.mode_side, R.string.mode_side_desc),
        VideoMode("rear", R.string.mode_rear, R.string.mode_rear_desc),
        VideoMode("front", R.string.mode_front, R.string.mode_front_desc),
    )

@Composable
fun analyzeScreen(vm: AppViewModel) {
    val context = LocalContext.current

    val pickVideoLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent(),
        ) { uri: Uri? ->
            uri?.let {
                vm.selectedVideoUri = it
                vm.analysisState = AnalysisState.Idle
            }
        }

    val captureVideoLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CaptureVideo(),
        ) { saved: Boolean ->
            if (saved) {
                vm.captureVideoUri?.let {
                    vm.selectedVideoUri = it
                    vm.analysisState = AnalysisState.Idle
                }
            } else {
                vm.captureVideoUri?.let { uri ->
                    runCatching { context.contentResolver.delete(uri, null, null) }
                }
            }
            vm.captureVideoUri = null
        }

    fun launchVideoCapture() {
        var file: File? = null
        try {
            file = File.createTempFile("recording_", ".mp4", context.cacheDir)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            vm.captureVideoUri = uri
            captureVideoLauncher.launch(uri)
        } catch (exception: ActivityNotFoundException) {
            file?.delete()
            vm.captureVideoUri = null
            vm.analysisState = AnalysisState.Error(context.getString(R.string.recording_camera_unavailable))
        } catch (exception: SecurityException) {
            file?.delete()
            vm.captureVideoUri = null
            vm.analysisState = AnalysisState.Error(context.getString(R.string.recording_camera_permission_required))
        } catch (exception: IOException) {
            file?.delete()
            vm.captureVideoUri = null
            vm.analysisState = AnalysisState.Error(context.getString(R.string.recording_camera_unavailable))
        } catch (exception: IllegalArgumentException) {
            file?.delete()
            vm.captureVideoUri = null
            vm.analysisState = AnalysisState.Error(context.getString(R.string.recording_camera_unavailable))
        }
    }

    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                launchVideoCapture()
            } else {
                vm.analysisState = AnalysisState.Error(context.getString(R.string.recording_camera_permission_required))
            }
        }

    fun startVideoCapture() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchVideoCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Hero header
        item {
            Column {
                Text(
                    text = stringResource(R.string.analyze_title),
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.analyze_subtitle),
                    color = AppColors.TextSecondary,
                    fontSize = 14.sp,
                )
            }
        }

        // Video Mode selector
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    sectionTitle(stringResource(R.string.camera_angle))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        videoModes.forEach { mode ->
                            FilterChip(
                                selected = vm.selectedMode == mode.key,
                                onClick = { vm.selectedMode = mode.key },
                                label = { Text(stringResource(mode.labelRes), fontSize = 12.sp) },
                                modifier = Modifier.weight(1f),
                                colors =
                                    FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = AppColors.Mint.copy(alpha = 0.25f),
                                        selectedLabelColor = AppColors.Mint,
                                        containerColor = AppColors.Card,
                                        labelColor = AppColors.TextSecondary,
                                    ),
                                border =
                                    FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = vm.selectedMode == mode.key,
                                        selectedBorderColor = AppColors.Mint.copy(alpha = 0.6f),
                                        borderColor = AppColors.Border,
                                    ),
                            )
                        }
                    }
                    // Mode description
                    videoModes.find { it.key == vm.selectedMode }?.let { mode ->
                        Text(
                            text = stringResource(mode.descriptionRes),
                            color = AppColors.TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        // Video area
        item {
            val hasVideo = vm.selectedVideoUri != null
            if (hasVideo) {
                selectedVideoPlayer(
                    uri = checkNotNull(vm.selectedVideoUri),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f),
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(AppColors.Ink)
                            .border(0.5.dp, AppColors.Border, RoundedCornerShape(16.dp))
                            .clickable { pickVideoLauncher.launch("video/*") }
                            .testTag("analysis_video_picker"),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = AppColors.TextMuted,
                            modifier = Modifier.size(48.dp),
                        )
                        Text(stringResource(R.string.tap_to_pick_video), color = AppColors.TextMuted, fontSize = 14.sp)
                    }
                }
            }
        }

        // Pick / Record buttons
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = { pickVideoLauncher.launch("video/*") },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Cyan),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AppColors.Cyan.copy(alpha = 0.5f)),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.pick_video))
                }
                OutlinedButton(
                    onClick = { startVideoCapture() },
                    modifier = Modifier.weight(1f).testTag("analysis_record_video"),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Violet),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AppColors.Violet.copy(alpha = 0.5f)),
                ) {
                    Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.record))
                }
            }
        }

        // ── RF-206: Video Compression ──────────────────────────────────────
        if (vm.selectedVideoUri != null) {
            item {
                glassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.compress_video),
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Switch(
                                checked = vm.shouldCompress,
                                onCheckedChange = { vm.shouldCompress = it },
                                colors =
                                    SwitchDefaults.colors(
                                        checkedThumbColor = AppColors.Mint,
                                        checkedTrackColor = AppColors.Mint.copy(alpha = 0.4f),
                                        uncheckedThumbColor = AppColors.TextMuted,
                                        uncheckedTrackColor = AppColors.Border,
                                    ),
                            )
                        }

                        if (vm.isCompressing) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.compressing_video),
                                        color = AppColors.Cyan,
                                        fontSize = 13.sp,
                                    )
                                    Text(
                                        text = "${(vm.compressionProgress * 100).toInt()}%",
                                        color = AppColors.Mint,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { vm.compressionProgress },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                    color = AppColors.Mint,
                                    trackColor = AppColors.Border,
                                )
                            }
                        } else if (vm.compressionMessage.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = AppColors.Mint,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = vm.compressionMessage,
                                    color = AppColors.Mint,
                                    fontSize = 12.sp,
                                )
                            }
                        } else if (vm.shouldCompress) {
                            Text(
                                text = stringResource(R.string.compress_video),
                                color = AppColors.TextMuted,
                                fontSize = 12.sp,
                            )
                        }

                        if (!vm.isCompressing && vm.shouldCompress) {
                            OutlinedButton(
                                onClick = { vm.compressAndAnalyze() },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = vm.selectedVideoUri != null,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Cyan),
                                border = androidx.compose.foundation.BorderStroke(1.dp, AppColors.Cyan.copy(alpha = 0.4f)),
                            ) {
                                Text(stringResource(R.string.compress_video), fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // Analyze button
        item {
            val canAnalyze = vm.selectedVideoUri != null && vm.analysisState !is AnalysisState.Loading
            Button(
                onClick = { vm.analyzeVideo() },
                enabled = canAnalyze,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = AppColors.Mint,
                        contentColor = Color.Black,
                        disabledContainerColor = AppColors.Mint.copy(alpha = 0.3f),
                        disabledContentColor = Color.Black.copy(alpha = 0.5f),
                    ),
            ) {
                if (vm.analysisState is AnalysisState.Loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.Black,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.analyzing), fontWeight = FontWeight.Bold)
                } else {
                    Text(stringResource(R.string.analyze_running_form), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }

        // Error state
        if (vm.analysisState is AnalysisState.Error) {
            item {
                val msg = (vm.analysisState as AnalysisState.Error).message
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(AppColors.Red.copy(alpha = 0.15f))
                            .border(1.dp, AppColors.Red.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(16.dp)
                            .testTag("analysis_error"),
                ) {
                    Text(stringResource(R.string.error_prefix, msg), color = AppColors.Red, fontSize = 14.sp)
                }
            }
        }

        // Tips card
        item {
            glassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sectionTitle(stringResource(R.string.recording_tips))
                    val tips =
                        listOf(
                            R.string.tip_treadmill,
                            R.string.tip_lighting,
                            R.string.tip_framing,
                            R.string.tip_side_view,
                        )
                    tips.forEach { tipRes ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(5.dp)
                                        .background(AppColors.Mint, CircleShape),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(tipRes), color = AppColors.TextSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Result
        if (vm.analysisState is AnalysisState.Success) {
            item {
                val result = (vm.analysisState as AnalysisState.Success).result
                analysisResultScreen(
                    result = result,
                    onDismiss = { vm.resetAnalysis() },
                )
            }
        }
    }
}

@Composable
private fun selectedVideoPlayer(
    uri: Uri,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var videoView by remember(uri) { mutableStateOf<VideoView?>(null) }

    DisposableEffect(lifecycleOwner, uri) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> videoView?.pause()
                    Lifecycle.Event.ON_DESTROY -> videoView?.stopPlayback()
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            videoView?.stopPlayback()
            videoView = null
        }
    }

    AndroidView(
        modifier =
            modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black)
                .border(1.5.dp, AppColors.Mint.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                .testTag("analysis_video_player"),
        factory = { context ->
            VideoView(context).apply {
                val controller = MediaController(context)
                controller.setAnchorView(this)
                setMediaController(controller)
                setVideoURI(uri)
                setOnPreparedListener {
                    seekTo(1)
                    controller.show()
                }
                videoView = this
            }
        },
        update = { view ->
            if (view.tag != uri) {
                view.tag = uri
                view.setVideoURI(uri)
            }
            videoView = view
        },
    )
}
