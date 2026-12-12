package com.example.viewmodel

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CommandType
import com.example.data.DeviceIdentityStore
import com.example.data.DeviceRole
import com.example.data.IceSenderRole
import com.example.data.PairDeckRepository
import com.example.data.PairedDevice
import com.example.data.RemoteSession
import com.example.data.SessionStatus
import com.example.data.UiState
import com.example.data.VideoSource
import com.example.service.RemoteControlAccessibilityService
import com.example.service.ScreenShareForegroundService
import com.example.webrtc.ControlPacket
import com.example.webrtc.WebRtcEngine
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.VideoTrack
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AppScreen {
    DASHBOARD,
    SCREEN_SHARER,
    REMOTE_CONTROLLER
}

data class PermissionSnapshot(
    val accessibilityEnabled: Boolean = false,
    val cameraGranted: Boolean = false,
    val audioGranted: Boolean = false,
    val notificationsGranted: Boolean = true
)

data class SessionControlState(
    val activeSessionId: String? = null,
    val activeRole: DeviceRole = DeviceRole.IDLE,
    val activeSession: RemoteSession? = null,
    val videoSource: VideoSource = VideoSource.SCREEN,
    val audioEnabled: Boolean = true,
    val remoteTouchEnabled: Boolean = true,
    val iceState: String = "IDLE",
    val dataChannelOpen: Boolean = false,
    val speakerphoneEnabled: Boolean = true,
    val statusBanner: String? = null,
    val errorMessage: String? = null,
    val commandLogs: List<String> = emptyList()
)

class PairDeckViewModel(
    private val repository: PairDeckRepository,
    private val identityStore: DeviceIdentityStore,
    private val appContext: Context,
    val currentUserId: String,
    val userEmail: String,
    val userDisplayName: String,
    val userPhotoUrl: String?
) : ViewModel() {

    private val _currentScreen = MutableStateFlow(AppScreen.DASHBOARD)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _localDeviceId = MutableStateFlow("")
    val localDeviceId: StateFlow<String> = _localDeviceId.asStateFlow()

    val localDeviceName: String = identityStore.getDeviceDisplayName()
    val localDeviceModel: String = identityStore.getDeviceModelString()

    private val _permissions = MutableStateFlow(readPermissions())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _controlState = MutableStateFlow(SessionControlState())
    val controlState: StateFlow<SessionControlState> = _controlState.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrack: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

    val accessibilityLiveConnected: StateFlow<Boolean> = RemoteControlAccessibilityService.isConnected
    val lastAccessibilityGesture: StateFlow<String?> = RemoteControlAccessibilityService.lastGestureSummary

    private var webRtcEngine: WebRtcEngine? = null
    private var sessionWatchJob: Job? = null
    private var iceWatchJob: Job? = null
    private var commandWatchJob: Job? = null
    private var engineCollectorJob: Job? = null

    private val processedIceIds = mutableSetOf<String>()
    private val processedCommandIds = mutableSetOf<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    val pairedDevicesState: StateFlow<UiState<List<PairedDevice>>> = repository
        .observePairedDevices(currentUserId)
        .map<List<PairedDevice>, UiState<List<PairedDevice>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing paired devices", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load paired devices"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val sessionsState: StateFlow<UiState<List<RemoteSession>>> = repository
        .observeSessions(currentUserId)
        .map<List<RemoteSession>, UiState<List<RemoteSession>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing sessions", rootError)
            emit(UiState.Error(rootError.message ?: "Failed to load live sessions"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    init {
        initializeAccountAndDevice()
        observeForegroundStopRequests()
    }

    fun getEglBaseContext(): EglBase.Context? = webRtcEngine?.eglBase?.eglBaseContext

    fun navigateTo(screen: AppScreen) {
        _currentScreen.value = screen
    }

    fun navigateBackToDashboard() {
        _currentScreen.value = AppScreen.DASHBOARD
    }

    fun clearError() {
        _controlState.update { it.copy(errorMessage = null) }
    }

    fun refreshPermissions() {
        val snap = readPermissions()
        _permissions.value = snap
        val devId = _localDeviceId.value
        if (devId.isNotBlank()) {
            viewModelScope.launch {
                syncDevicePresence(devId, snap)
            }
        }
    }

    private fun readPermissions(): PermissionSnapshot {
        val cam = ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val aud = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true
        val acc = RemoteControlAccessibilityService.isEnabledInSettings(appContext)
        return PermissionSnapshot(
            accessibilityEnabled = acc,
            cameraGranted = cam,
            audioGranted = aud,
            notificationsGranted = notif
        )
    }

    private fun initializeAccountAndDevice() {
        viewModelScope.launch {
            repository.upsertUserAccount(
                displayName = userDisplayName,
                email = userEmail,
                photoUrl = userPhotoUrl
            )
            val devId = identityStore.getOrCreateDeviceId()
            _localDeviceId.value = devId
            val perms = readPermissions()
            _permissions.value = perms
            syncDevicePresence(devId, perms)

            // Keep same-Gmail presence warm while app is open
            while (isActive) {
                delay(25_000L)
                val freshPerms = readPermissions()
                _permissions.value = freshPerms
                syncDevicePresence(devId, freshPerms)
            }
        }
    }

    private fun observeForegroundStopRequests() {
        viewModelScope.launch {
            ScreenShareForegroundService.stopRequested.collect { requested ->
                if (requested) {
                    ScreenShareForegroundService.consumeStopRequest()
                    if (_controlState.value.activeRole == DeviceRole.SHARER) {
                        stopActiveSession()
                    }
                }
            }
        }
    }

    private suspend fun syncDevicePresence(deviceId: String, perms: PermissionSnapshot) {
        val state = _controlState.value
        repository.upsertPairedDevice(
            deviceId = deviceId,
            deviceName = localDeviceName,
            model = localDeviceModel,
            role = state.activeRole,
            online = true,
            accessibilityEnabled = perms.accessibilityEnabled,
            cameraPermissionGranted = perms.cameraGranted,
            audioPermissionGranted = perms.audioGranted,
            activeSessionId = state.activeSessionId.orEmpty()
        )
    }

    // --- SCREEN SHARER FLOW ---

    fun startScreenSharing(mediaProjectionData: Intent) {
        viewModelScope.launch {
            stopActiveSessionInternal(endRemoteSession = true)
            val devId = _localDeviceId.value.ifBlank { identityStore.getOrCreateDeviceId() }
            _localDeviceId.value = devId
            val perms = readPermissions()
            _permissions.value = perms

            val audioWanted = _controlState.value.audioEnabled && perms.audioGranted
            val touchWanted = _controlState.value.remoteTouchEnabled

            ScreenShareForegroundService.start(appContext)
            // Brief yield so Android 14+ foreground service promotes before MediaProjection starts
            delay(250L)

            val sessionResult = repository.createSession(
                sharerDeviceId = devId,
                sharerDeviceName = localDeviceName,
                audioEnabled = audioWanted,
                remoteTouchEnabled = touchWanted
            )

            val sessionId = sessionResult.getOrElse { err ->
                ScreenShareForegroundService.stop(appContext)
                _controlState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Unable to create session")
                }
                return@launch
            }

            _controlState.update {
                it.copy(
                    activeSessionId = sessionId,
                    activeRole = DeviceRole.SHARER,
                    videoSource = VideoSource.SCREEN,
                    audioEnabled = audioWanted,
                    remoteTouchEnabled = touchWanted,
                    iceState = "PREPARING",
                    errorMessage = null,
                    statusBanner = "Creating WebRTC offer…",
                    commandLogs = emptyList()
                )
            }
            syncDevicePresence(devId, perms)

            val engine = WebRtcEngine(
                appContext = appContext,
                onLocalIceCandidate = { candidate ->
                    viewModelScope.launch {
                        repository.addIceCandidate(
                            sessionId = sessionId,
                            senderDeviceId = devId,
                            senderRole = IceSenderRole.SHARER,
                            sdpMid = candidate.sdpMid ?: "0",
                            sdpMLineIndex = candidate.sdpMLineIndex,
                            candidate = candidate.sdp
                        )
                    }
                },
                onControlPacketReceived = { packet ->
                    viewModelScope.launch {
                        handleIncomingControlOnSharer(packet, viaChannel = "WebRTC DataChannel")
                    }
                },
                onProjectionStoppedBySystem = {
                    stopActiveSession()
                }
            )
            webRtcEngine = engine
            bindEngineFlows(engine)

            engine.startAsSharer(
                mediaProjectionResultData = mediaProjectionData,
                audioEnabled = audioWanted,
                onOfferCreated = { offerSdp ->
                    viewModelScope.launch {
                        repository.publishOffer(sessionId, offerSdp)
                        _controlState.update {
                            it.copy(statusBanner = "Offer live — waiting for paired Controller")
                        }
                    }
                },
                onError = { errMsg ->
                    viewModelScope.launch {
                        _controlState.update { it.copy(errorMessage = errMsg) }
                        stopActiveSessionInternal(endRemoteSession = true)
                    }
                }
            )

            watchSessionAsSharer(sessionId)
            watchRemoteIceCandidates(sessionId, acceptRole = IceSenderRole.CONTROLLER)
            watchFallbackCommandsAsSharer(sessionId, devId)
        }
    }

    private fun watchSessionAsSharer(sessionId: String) {
        sessionWatchJob?.cancel()
        sessionWatchJob = viewModelScope.launch {
            repository.observeSession(currentUserId, sessionId)
                .catch { e ->
                    if (e is CancellationException) throw e
                    _controlState.update { it.copy(errorMessage = e.localizedMessage) }
                }
                .collect { session ->
                    if (session == null) return@collect
                    _controlState.update {
                        it.copy(
                            activeSession = session,
                            statusBanner = when (session.parsedStatus) {
                                SessionStatus.WAITING -> "Initializing session…"
                                SessionStatus.OFFERING -> "Ready — join from your paired Controller"
                                SessionStatus.CONNECTED -> "Connected to ${session.controllerDeviceName.ifBlank { "Controller" }}"
                                SessionStatus.ENDED -> "Session ended"
                            }
                        )
                    }

                    if (session.answerSdp.isNotBlank()) {
                        webRtcEngine?.applyRemoteAnswer(session.answerSdp) { err ->
                            _controlState.update { it.copy(errorMessage = err) }
                        }
                    }

                    if (session.parsedStatus == SessionStatus.ENDED) {
                        stopActiveSessionInternal(endRemoteSession = false)
                    }
                }
        }
    }

    private fun watchFallbackCommandsAsSharer(sessionId: String, myDeviceId: String) {
        commandWatchJob?.cancel()
        processedCommandIds.clear()
        commandWatchJob = viewModelScope.launch {
            repository.observeRemoteCommands(currentUserId, sessionId)
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Command fallback listener error: ${e.message}")
                }
                .collect { commands ->
                    for (cmd in commands) {
                        if (cmd.id.isBlank() || !processedCommandIds.add(cmd.id)) continue
                        if (cmd.targetDeviceId != myDeviceId) continue
                        val parsedType = cmd.parsedType ?: continue
                        handleIncomingControlOnSharer(
                            ControlPacket(
                                type = parsedType,
                                x = cmd.x,
                                y = cmd.y,
                                endX = cmd.endX,
                                endY = cmd.endY,
                                durationMs = cmd.durationMs,
                                payload = cmd.payload
                            ),
                            viaChannel = "Firestore Relay"
                        )
                    }
                }
        }
    }

    private suspend fun handleIncomingControlOnSharer(packet: ControlPacket, viaChannel: String) {
        val state = _controlState.value
        val timestamp = timeFmt.format(Date())

        when (packet.type) {
            CommandType.SWITCH_SOURCE -> {
                val targetSource = VideoSource.safeValueOf(packet.payload)
                val switched = webRtcEngine?.switchVideoSource(targetSource) ?: false
                if (switched) {
                    _controlState.update {
                        it.copy(
                            videoSource = targetSource,
                            commandLogs = (listOf("[$timestamp] Video -> ${targetSource.name} ($viaChannel)") + it.commandLogs).take(12)
                        )
                    }
                    state.activeSessionId?.let { sid ->
                        repository.updateSessionControls(
                            sessionId = sid,
                            videoSource = targetSource,
                            audioEnabled = _controlState.value.audioEnabled,
                            remoteTouchEnabled = _controlState.value.remoteTouchEnabled
                        )
                    }
                } else {
                    appendLog("[$timestamp] Camera switch declined (grant CAMERA permission)")
                }
            }
            CommandType.TOGGLE_AUDIO -> {
                val enabled = packet.payload.equals("ON", ignoreCase = true)
                webRtcEngine?.setLocalAudioEnabled(enabled)
                _controlState.update {
                    it.copy(
                        audioEnabled = enabled,
                        commandLogs = (listOf("[$timestamp] Mic -> ${if (enabled) "ON" else "MUTED"} ($viaChannel)") + it.commandLogs).take(12)
                    )
                }
                state.activeSessionId?.let { sid ->
                    repository.updateSessionControls(
                        sessionId = sid,
                        videoSource = _controlState.value.videoSource,
                        audioEnabled = enabled,
                        remoteTouchEnabled = _controlState.value.remoteTouchEnabled
                    )
                }
            }
            else -> {
                if (!state.remoteTouchEnabled) {
                    appendLog("[$timestamp] Blocked ${packet.type.name} (Remote Touch OFF)")
                    return
                }
                val service = RemoteControlAccessibilityService.current()
                if (service == null) {
                    appendLog("[$timestamp] ${packet.type.name} skipped — enable Accessibility Service")
                    return
                }
                service.executeRemoteAction(
                    type = packet.type,
                    x = packet.x.toFloat(),
                    y = packet.y.toFloat(),
                    endX = packet.endX.toFloat(),
                    endY = packet.endY.toFloat(),
                    durationMs = packet.durationMs
                )
                appendLog("[$timestamp] ${packet.type.name} (${(packet.x * 100).toInt()}%, ${(packet.y * 100).toInt()}%) via $viaChannel")
            }
        }
    }

    fun switchLocalVideoSource(newSource: VideoSource) {
        val state = _controlState.value
        if (state.activeRole != DeviceRole.SHARER) return
        val switched = webRtcEngine?.switchVideoSource(newSource) ?: false
        if (!switched) {
            _controlState.update {
                it.copy(errorMessage = "Grant Camera permission first to switch to ${newSource.name}.")
            }
            return
        }
        _controlState.update { it.copy(videoSource = newSource) }
        state.activeSessionId?.let { sid ->
            viewModelScope.launch {
                repository.updateSessionControls(
                    sessionId = sid,
                    videoSource = newSource,
                    audioEnabled = _controlState.value.audioEnabled,
                    remoteTouchEnabled = _controlState.value.remoteTouchEnabled
                )
            }
        }
    }

    fun setLocalAudioEnabled(enabled: Boolean) {
        _controlState.update { it.copy(audioEnabled = enabled) }
        webRtcEngine?.setLocalAudioEnabled(enabled)
        val sid = _controlState.value.activeSessionId
        if (_controlState.value.activeRole == DeviceRole.SHARER && sid != null) {
            viewModelScope.launch {
                repository.updateSessionControls(
                    sessionId = sid,
                    videoSource = _controlState.value.videoSource,
                    audioEnabled = enabled,
                    remoteTouchEnabled = _controlState.value.remoteTouchEnabled
                )
            }
        }
    }

    fun setRemoteTouchEnabled(enabled: Boolean) {
        _controlState.update { it.copy(remoteTouchEnabled = enabled) }
        val sid = _controlState.value.activeSessionId
        if (_controlState.value.activeRole == DeviceRole.SHARER && sid != null) {
            viewModelScope.launch {
                repository.updateSessionControls(
                    sessionId = sid,
                    videoSource = _controlState.value.videoSource,
                    audioEnabled = _controlState.value.audioEnabled,
                    remoteTouchEnabled = enabled
                )
            }
        }
    }

    // --- REMOTE CONTROLLER FLOW ---

    fun joinSessionAsController(session: RemoteSession) {
        if (session.offerSdp.isBlank()) {
            _controlState.update { it.copy(errorMessage = "Waiting for Screen Sharer to publish WebRTC offer…") }
            return
        }
        viewModelScope.launch {
            stopActiveSessionInternal(endRemoteSession = false)
            val devId = _localDeviceId.value.ifBlank { identityStore.getOrCreateDeviceId() }
            _localDeviceId.value = devId

            _currentScreen.value = AppScreen.REMOTE_CONTROLLER
            _controlState.update {
                it.copy(
                    activeSessionId = session.id,
                    activeRole = DeviceRole.CONTROLLER,
                    activeSession = session,
                    videoSource = session.parsedVideoSource,
                    audioEnabled = session.audioEnabled,
                    remoteTouchEnabled = session.remoteTouchEnabled,
                    iceState = "CONNECTING",
                    errorMessage = null,
                    statusBanner = "Connecting to ${session.sharerDeviceName}…"
                )
            }
            syncDevicePresence(devId, readPermissions())

            val engine = WebRtcEngine(
                appContext = appContext,
                onLocalIceCandidate = { candidate ->
                    viewModelScope.launch {
                        repository.addIceCandidate(
                            sessionId = session.id,
                            senderDeviceId = devId,
                            senderRole = IceSenderRole.CONTROLLER,
                            sdpMid = candidate.sdpMid ?: "0",
                            sdpMLineIndex = candidate.sdpMLineIndex,
                            candidate = candidate.sdp
                        )
                    }
                },
                onControlPacketReceived = {}
            )
            webRtcEngine = engine
            bindEngineFlows(engine)

            engine.startAsController(
                offerSdp = session.offerSdp,
                onAnswerCreated = { answerSdp ->
                    viewModelScope.launch {
                        repository.publishAnswer(
                            sessionId = session.id,
                            controllerDeviceId = devId,
                            controllerDeviceName = localDeviceName,
                            answerSdp = answerSdp
                        )
                    }
                },
                onError = { errMsg ->
                    viewModelScope.launch {
                        _controlState.update { it.copy(errorMessage = errMsg) }
                    }
                }
            )

            watchSessionAsController(session.id)
            watchRemoteIceCandidates(session.id, acceptRole = IceSenderRole.SHARER)
        }
    }

    private fun watchSessionAsController(sessionId: String) {
        sessionWatchJob?.cancel()
        sessionWatchJob = viewModelScope.launch {
            repository.observeSession(currentUserId, sessionId)
                .catch { e ->
                    if (e is CancellationException) throw e
                    _controlState.update { it.copy(errorMessage = e.localizedMessage) }
                }
                .collect { session ->
                    if (session == null) return@collect
                    _controlState.update {
                        it.copy(
                            activeSession = session,
                            videoSource = session.parsedVideoSource,
                            audioEnabled = session.audioEnabled,
                            remoteTouchEnabled = session.remoteTouchEnabled,
                            statusBanner = if (session.parsedStatus == SessionStatus.ENDED) {
                                "Sharer ended the session"
                            } else {
                                "Connected to ${session.sharerDeviceName}"
                            }
                        )
                    }
                    if (session.parsedStatus == SessionStatus.ENDED) {
                        stopActiveSessionInternal(endRemoteSession = false)
                    }
                }
        }
    }

    fun sendControllerCommand(packet: ControlPacket) {
        val state = _controlState.value
        val session = state.activeSession ?: return
        val devId = _localDeviceId.value
        if (devId.isBlank()) return

        // Optimistic UI update for media switches
        if (packet.type == CommandType.SWITCH_SOURCE) {
            _controlState.update { it.copy(videoSource = VideoSource.safeValueOf(packet.payload)) }
        } else if (packet.type == CommandType.TOGGLE_AUDIO) {
            _controlState.update { it.copy(audioEnabled = packet.payload.equals("ON", ignoreCase = true)) }
        }

        // Primary: ultra-low-latency WebRTC DataChannel
        val sentViaDataChannel = webRtcEngine?.sendControlPacket(packet) == true

        // Fallback: authenticated Firestore command relay when DataChannel isn't open yet
        if (!sentViaDataChannel) {
            viewModelScope.launch {
                repository.sendRemoteCommand(
                    sessionId = session.id,
                    targetDeviceId = session.sharerDeviceId,
                    senderDeviceId = devId,
                    type = packet.type,
                    x = packet.x,
                    y = packet.y,
                    endX = packet.endX,
                    endY = packet.endY,
                    durationMs = packet.durationMs,
                    payload = packet.payload
                )
            }
        }
    }

    fun toggleControllerSpeakerphone() {
        val next = !_controlState.value.speakerphoneEnabled
        webRtcEngine?.setSpeakerphone(next)
        _controlState.update { it.copy(speakerphoneEnabled = next) }
    }

    // --- SHARED WEBRTC / CLEANUP ---

    private fun watchRemoteIceCandidates(sessionId: String, acceptRole: IceSenderRole) {
        iceWatchJob?.cancel()
        processedIceIds.clear()
        iceWatchJob = viewModelScope.launch {
            repository.observeIceCandidates(currentUserId, sessionId)
                .catch { e ->
                    if (e is CancellationException) throw e
                    Log.w(TAG, "ICE candidate stream error: ${e.message}")
                }
                .collect { candidates ->
                    for (cand in candidates) {
                        if (cand.id.isBlank() || !processedIceIds.add(cand.id)) continue
                        if (cand.parsedSenderRole != acceptRole) continue
                        webRtcEngine?.addRemoteIceCandidate(
                            sdpMid = cand.sdpMid,
                            sdpMLineIndex = cand.sdpMLineIndex.toInt(),
                            candidateSdp = cand.candidate
                        )
                    }
                }
        }
    }

    private fun bindEngineFlows(engine: WebRtcEngine) {
        engineCollectorJob?.cancel()
        engineCollectorJob = viewModelScope.launch {
            launch {
                engine.iceState.collect { st ->
                    _controlState.update { it.copy(iceState = st) }
                }
            }
            launch {
                engine.dataChannelOpen.collect { open ->
                    _controlState.update { it.copy(dataChannelOpen = open) }
                }
            }
            launch {
                engine.remoteVideoTrack.collect { track ->
                    _remoteVideoTrack.value = track
                }
            }
            launch {
                engine.speakerphoneEnabled.collect { spk ->
                    _controlState.update { it.copy(speakerphoneEnabled = spk) }
                }
            }
        }
    }

    private fun appendLog(entry: String) {
        _controlState.update {
            it.copy(commandLogs = (listOf(entry) + it.commandLogs).take(12))
        }
    }

    fun stopActiveSession() {
        viewModelScope.launch {
            stopActiveSessionInternal(endRemoteSession = _controlState.value.activeRole == DeviceRole.SHARER)
        }
    }

    suspend fun prepareForSignOut() {
        stopActiveSessionInternal(endRemoteSession = _controlState.value.activeRole == DeviceRole.SHARER)
        val devId = _localDeviceId.value
        if (devId.isNotBlank()) {
            repository.markDeviceOffline(devId)
        }
    }

    private suspend fun stopActiveSessionInternal(endRemoteSession: Boolean) {
        val prevSessionId = _controlState.value.activeSessionId
        sessionWatchJob?.cancel()
        sessionWatchJob = null
        iceWatchJob?.cancel()
        iceWatchJob = null
        commandWatchJob?.cancel()
        commandWatchJob = null
        engineCollectorJob?.cancel()
        engineCollectorJob = null

        webRtcEngine?.dispose()
        webRtcEngine = null
        _remoteVideoTrack.value = null
        ScreenShareForegroundService.stop(appContext)

        if (endRemoteSession && !prevSessionId.isNullOrBlank()) {
            repository.endSession(prevSessionId)
        }

        _controlState.update {
            SessionControlState(
                audioEnabled = it.audioEnabled,
                remoteTouchEnabled = it.remoteTouchEnabled
            )
        }

        val devId = _localDeviceId.value
        if (devId.isNotBlank()) {
            syncDevicePresence(devId, readPermissions())
        }
    }

    override fun onCleared() {
        sessionWatchJob?.cancel()
        iceWatchJob?.cancel()
        commandWatchJob?.cancel()
        engineCollectorJob?.cancel()
        webRtcEngine?.dispose()
        webRtcEngine = null
        ScreenShareForegroundService.stop(appContext)
        super.onCleared()
    }

    private companion object {
        const val TAG = "PairDeckVM"
    }
}
