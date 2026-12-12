package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CameraFront
import androidx.compose.material.icons.filled.CameraRear
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.CommandType
import com.example.data.DeviceRole
import com.example.data.RemoteSession
import com.example.data.SessionStatus
import com.example.data.UiState
import com.example.data.VideoSource
import com.example.viewmodel.SessionControlState
import com.example.webrtc.ControlPacket
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

@Composable
fun RemoteControllerScreen(
    localDeviceId: String,
    sessionsState: UiState<List<RemoteSession>>,
    controlState: SessionControlState,
    remoteVideoTrack: VideoTrack?,
    eglBaseContext: EglBase.Context?,
    onJoinSession: (RemoteSession) -> Unit,
    onSendCommand: (ControlPacket) -> Unit,
    onToggleSpeaker: () -> Unit,
    onDisconnect: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler {
        if (controlState.activeRole == DeviceRole.CONTROLLER && controlState.activeSessionId != null) {
            onDisconnect()
        }
        onBack()
    }

    val isConnectedMode = controlState.activeRole == DeviceRole.CONTROLLER && controlState.activeSessionId != null

    if (isConnectedMode) {
        ActiveRemoteControlView(
            controlState = controlState,
            remoteVideoTrack = remoteVideoTrack,
            eglBaseContext = eglBaseContext,
            onSendCommand = onSendCommand,
            onToggleSpeaker = onToggleSpeaker,
            onDisconnect = onDisconnect
        )
    } else {
        SessionPickerView(
            localDeviceId = localDeviceId,
            sessionsState = sessionsState,
            onJoinSession = onJoinSession,
            onBack = onBack
        )
    }
}

@Composable
private fun SessionPickerView(
    localDeviceId: String,
    sessionsState: UiState<List<RemoteSession>>,
    onJoinSession: (RemoteSession) -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("controller_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back)
                            )
                        }
                        Text(
                            text = stringResource(R.string.controller_screen_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                }

                item {
                    Text(
                        text = stringResource(R.string.controller_select_device),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                when (sessionsState) {
                    is UiState.Loading -> {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                    is UiState.Error -> {
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = sessionsState.message,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }
                    is UiState.Success -> {
                        val available = sessionsState.data.filter {
                            it.parsedStatus != SessionStatus.ENDED &&
                                it.sharerDeviceId != localDeviceId &&
                                it.offerSdp.isNotBlank()
                        }

                        if (available.isEmpty()) {
                            item {
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = RoundedCornerShape(22.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.CastConnected,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(44.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.controller_no_active_sessions),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = stringResource(R.string.controller_no_active_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        } else {
                            items(available, key = { it.id }) { session ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = RoundedCornerShape(18.dp),
                                    border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = session.sharerDeviceName,
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                            Text(
                                                text = "${session.videoSource} • Audio ${if (session.audioEnabled) "ON" else "OFF"} • Touch ${if (session.remoteTouchEnabled) "ON" else "OFF"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                        Button(
                                            onClick = { onJoinSession(session) },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.secondary,
                                                contentColor = MaterialTheme.colorScheme.onSecondary
                                            ),
                                            modifier = Modifier.testTag("controller_join_${session.id}")
                                        ) {
                                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(stringResource(R.string.dashboard_join_session))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveRemoteControlView(
    controlState: SessionControlState,
    remoteVideoTrack: VideoTrack?,
    eglBaseContext: EglBase.Context?,
    onSendCommand: (ControlPacket) -> Unit,
    onToggleSpeaker: () -> Unit,
    onDisconnect: () -> Unit
) {
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTouchPoint by remember { mutableStateOf<Offset?>(null) }
    var dragStartPoint by remember { mutableStateOf<Offset?>(null) }
    var dragCurrentPoint by remember { mutableStateOf<Offset?>(null) }
    var dragStartTimeMs by remember { mutableStateOf(0L) }

    LaunchedEffect(lastTouchPoint) {
        if (lastTouchPoint != null) {
            delay(420L)
            lastTouchPoint = null
        }
    }

    val cyanGlow = MaterialTheme.colorScheme.secondary
    val mintGlow = MaterialTheme.colorScheme.primary

    Scaffold(
        containerColor = Color.Black,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Telemetry HUD
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (controlState.iceState == "CONNECTED" || controlState.iceState == "COMPLETED") {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.tertiary
                                }
                            )
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = controlState.activeSession?.sharerDeviceName ?: "Remote Device",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "ICE: ${controlState.iceState} • ${if (controlState.dataChannelOpen) "P2P FAST TOUCH" else "RELAY MODE"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    IconButton(
                        onClick = onToggleSpeaker,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("controller_speaker_button")
                    ) {
                        Icon(
                            imageVector = if (controlState.speakerphoneEnabled) Icons.AutoMirrored.Filled.VolumeUp
                            else Icons.AutoMirrored.Filled.VolumeOff,
                            contentDescription = stringResource(R.string.controller_speaker),
                            tint = if (controlState.speakerphoneEnabled) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = onDisconnect,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("controller_disconnect_button")
                    ) {
                        Icon(Icons.Filled.CallEnd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.controller_disconnect),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Interactive WebRTC Video Surface + Touch Gesture Capture Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(controlState.activeSessionId) {
                        detectTapGestures(
                            onTap = { offset ->
                                if (viewportSize.width > 0 && viewportSize.height > 0) {
                                    val nx = (offset.x / viewportSize.width).toDouble().coerceIn(0.0, 1.0)
                                    val ny = (offset.y / viewportSize.height).toDouble().coerceIn(0.0, 1.0)
                                    lastTouchPoint = offset
                                    onSendCommand(
                                        ControlPacket(
                                            type = CommandType.TAP,
                                            x = nx,
                                            y = ny,
                                            endX = nx,
                                            endY = ny,
                                            durationMs = 80L
                                        )
                                    )
                                }
                            },
                            onLongPress = { offset ->
                                if (viewportSize.width > 0 && viewportSize.height > 0) {
                                    val nx = (offset.x / viewportSize.width).toDouble().coerceIn(0.0, 1.0)
                                    val ny = (offset.y / viewportSize.height).toDouble().coerceIn(0.0, 1.0)
                                    lastTouchPoint = offset
                                    onSendCommand(
                                        ControlPacket(
                                            type = CommandType.LONG_PRESS,
                                            x = nx,
                                            y = ny,
                                            endX = nx,
                                            endY = ny,
                                            durationMs = 650L
                                        )
                                    )
                                }
                            }
                        )
                    }
                    .pointerInput(controlState.activeSessionId) {
                        detectDragGestures(
                            onDragStart = { start ->
                                dragStartPoint = start
                                dragCurrentPoint = start
                                dragStartTimeMs = System.currentTimeMillis()
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                dragCurrentPoint = change.position
                            },
                            onDragEnd = {
                                val s = dragStartPoint
                                val e = dragCurrentPoint
                                if (s != null && e != null && viewportSize.width > 0 && viewportSize.height > 0) {
                                    val duration = (System.currentTimeMillis() - dragStartTimeMs).coerceIn(120L, 1200L)
                                    onSendCommand(
                                        ControlPacket(
                                            type = CommandType.SWIPE,
                                            x = (s.x / viewportSize.width).toDouble().coerceIn(0.0, 1.0),
                                            y = (s.y / viewportSize.height).toDouble().coerceIn(0.0, 1.0),
                                            endX = (e.x / viewportSize.width).toDouble().coerceIn(0.0, 1.0),
                                            endY = (e.y / viewportSize.height).toDouble().coerceIn(0.0, 1.0),
                                            durationMs = duration
                                        )
                                    )
                                }
                                dragStartPoint = null
                                dragCurrentPoint = null
                            },
                            onDragCancel = {
                                dragStartPoint = null
                                dragCurrentPoint = null
                            }
                        )
                    }
                    .testTag("remote_video_touch_surface"),
                contentAlignment = Alignment.Center
            ) {
                if (remoteVideoTrack != null && eglBaseContext != null) {
                    WebRtcVideoRenderer(
                        videoTrack = remoteVideoTrack,
                        eglBaseContext = eglBaseContext,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
                        Text(
                            text = stringResource(R.string.controller_waiting_video),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.controller_touch_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Touch ripple & swipe vector overlay
                Canvas(modifier = Modifier.fillMaxSize()) {
                    lastTouchPoint?.let { pt ->
                        drawCircle(
                            color = cyanGlow.copy(alpha = 0.28f),
                            radius = 38f,
                            center = pt
                        )
                        drawCircle(
                            color = cyanGlow,
                            radius = 22f,
                            center = pt,
                            style = Stroke(width = 4f)
                        )
                    }
                    val start = dragStartPoint
                    val curr = dragCurrentPoint
                    if (start != null && curr != null) {
                        drawLine(
                            color = mintGlow,
                            start = start,
                            end = curr,
                            strokeWidth = 6f,
                            cap = StrokeCap.Round
                        )
                        drawCircle(color = mintGlow, radius = 14f, center = curr)
                    }
                }
            }

            // Bottom Remote Control Deck (Camera / Screen / Audio + System Back / Home / Recents)
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Row 1: Remote Video Source & Remote Mic
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ControllerMediaChip(
                            label = stringResource(R.string.controller_source_screen),
                            icon = Icons.Filled.ScreenShare,
                            selected = controlState.videoSource == VideoSource.SCREEN,
                            tag = "ctrl_source_screen",
                            onClick = {
                                onSendCommand(
                                    ControlPacket(type = CommandType.SWITCH_SOURCE, payload = VideoSource.SCREEN.name)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        ControllerMediaChip(
                            label = stringResource(R.string.controller_source_front),
                            icon = Icons.Filled.CameraFront,
                            selected = controlState.videoSource == VideoSource.CAMERA_FRONT,
                            tag = "ctrl_source_front",
                            onClick = {
                                onSendCommand(
                                    ControlPacket(type = CommandType.SWITCH_SOURCE, payload = VideoSource.CAMERA_FRONT.name)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        ControllerMediaChip(
                            label = stringResource(R.string.controller_source_back),
                            icon = Icons.Filled.CameraRear,
                            selected = controlState.videoSource == VideoSource.CAMERA_BACK,
                            tag = "ctrl_source_back",
                            onClick = {
                                onSendCommand(
                                    ControlPacket(type = CommandType.SWITCH_SOURCE, payload = VideoSource.CAMERA_BACK.name)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val next = !controlState.audioEnabled
                                onSendCommand(
                                    ControlPacket(
                                        type = CommandType.TOGGLE_AUDIO,
                                        payload = if (next) "ON" else "OFF"
                                    )
                                )
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (controlState.audioEnabled) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .testTag("ctrl_remote_mic_toggle")
                        ) {
                            Icon(
                                imageVector = if (controlState.audioEnabled) Icons.Filled.Mic else Icons.Filled.MicOff,
                                contentDescription = stringResource(R.string.controller_remote_mic),
                                tint = if (controlState.audioEnabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Row 2: Android Remote System Navigation (Back / Home / Recents)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SystemNavButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            label = stringResource(R.string.controller_nav_back),
                            tag = "remote_nav_back",
                            onClick = { onSendCommand(ControlPacket(type = CommandType.BACK)) }
                        )
                        SystemNavButton(
                            icon = Icons.Filled.Home,
                            label = stringResource(R.string.controller_nav_home),
                            tag = "remote_nav_home",
                            onClick = { onSendCommand(ControlPacket(type = CommandType.HOME)) }
                        )
                        SystemNavButton(
                            icon = Icons.Filled.CropSquare,
                            label = stringResource(R.string.controller_nav_recents),
                            tag = "remote_nav_recents",
                            onClick = { onSendCommand(ControlPacket(type = CommandType.RECENTS)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ControllerMediaChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )
        },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp)
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.secondary,
            selectedLeadingIconColor = MaterialTheme.colorScheme.secondary
        ),
        modifier = modifier.testTag(tag)
    )
}

@Composable
private fun SystemNavButton(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .height(48.dp)
            .widthIn(min = 96.dp)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun WebRtcVideoRenderer(
    videoTrack: VideoTrack,
    eglBaseContext: EglBase.Context,
    modifier: Modifier = Modifier
) {
    var rendererRef by remember { mutableStateOf<SurfaceViewRenderer?>(null) }

    DisposableEffect(videoTrack, rendererRef) {
        val renderer = rendererRef
        if (renderer != null) {
            videoTrack.addSink(renderer)
        }
        onDispose {
            if (renderer != null) {
                try {
                    videoTrack.removeSink(renderer)
                } catch (_: Exception) {}
            }
        }
    }

    AndroidView(
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                rendererRef = this
            }
        },
        onRelease = { renderer ->
            try {
                videoTrack.removeSink(renderer)
            } catch (_: Exception) {}
            try {
                renderer.release()
            } catch (_: Exception) {}
            rendererRef = null
        },
        modifier = modifier
    )
}
