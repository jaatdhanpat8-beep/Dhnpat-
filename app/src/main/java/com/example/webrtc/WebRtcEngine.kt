package com.example.webrtc

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.CommandType
import com.example.data.VideoSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CapturerObserver
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

data class ControlPacket(
    val type: CommandType,
    val x: Double = 0.0,
    val y: Double = 0.0,
    val endX: Double = 0.0,
    val endY: Double = 0.0,
    val durationMs: Long = 0L,
    val payload: String = ""
) {
    fun toJsonString(): String = JSONObject().apply {
        put("type", type.name)
        put("x", x.coerceIn(0.0, 1.0))
        put("y", y.coerceIn(0.0, 1.0))
        put("endX", endX.coerceIn(0.0, 1.0))
        put("endY", endY.coerceIn(0.0, 1.0))
        put("durationMs", durationMs.coerceIn(0L, 5000L))
        put("payload", payload.take(128))
    }.toString()

    companion object {
        fun fromJsonString(raw: String): ControlPacket? = try {
            val obj = JSONObject(raw)
            val type = CommandType.safeValueOf(obj.optString("type")) ?: return null
            ControlPacket(
                type = type,
                x = obj.optDouble("x", 0.0).coerceIn(0.0, 1.0),
                y = obj.optDouble("y", 0.0).coerceIn(0.0, 1.0),
                endX = obj.optDouble("endX", 0.0).coerceIn(0.0, 1.0),
                endY = obj.optDouble("endY", 0.0).coerceIn(0.0, 1.0),
                durationMs = obj.optLong("durationMs", 0L).coerceIn(0L, 5000L),
                payload = obj.optString("payload", "").take(128)
            )
        } catch (e: Exception) {
            Log.w("WebRtcEngine", "Malformed control packet: ${e.message}")
            null
        }
    }
}

class WebRtcEngine(
    private val appContext: Context,
    private val onLocalIceCandidate: (IceCandidate) -> Unit,
    private val onControlPacketReceived: (ControlPacket) -> Unit,
    private val onProjectionStoppedBySystem: () -> Unit = {}
) {
    val eglBase: EglBase = EglBase.create()

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var controlChannel: DataChannel? = null

    private var localVideoSource: org.webrtc.VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    private var screenCapturer: ScreenCapturerAndroid? = null
    private var screenTextureHelper: SurfaceTextureHelper? = null
    private var cameraCapturer: VideoCapturer? = null
    private var cameraTextureHelper: SurfaceTextureHelper? = null

    @Volatile
    private var activeVideoSource: VideoSource = VideoSource.SCREEN

    private val _iceState = MutableStateFlow("IDLE")
    val iceState: StateFlow<String> = _iceState.asStateFlow()

    private val _dataChannelOpen = MutableStateFlow(false)
    val dataChannelOpen: StateFlow<Boolean> = _dataChannelOpen.asStateFlow()

    private val _remoteVideoTrack = MutableStateFlow<VideoTrack?>(null)
    val remoteVideoTrack: StateFlow<VideoTrack?> = _remoteVideoTrack.asStateFlow()

    private val _speakerphoneEnabled = MutableStateFlow(true)
    val speakerphoneEnabled: StateFlow<Boolean> = _speakerphoneEnabled.asStateFlow()

    private val iceServers = listOf(
        PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
    )

    private fun ensureFactory(): PeerConnectionFactory {
        peerConnectionFactory?.let { return it }
        synchronized(WebRtcEngine::class.java) {
            if (!factoryInitialized) {
                val initOptions = PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
                PeerConnectionFactory.initialize(initOptions)
                factoryInitialized = true
            }
        }
        val audioDeviceModule = JavaAudioDeviceModule.builder(appContext)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()

        val factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        audioDeviceModule.release()
        peerConnectionFactory = factory
        return factory
    }

    private fun createPeerConnection(): PeerConnection? {
        val factory = ensureFactory()
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val pc = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                _iceState.value = newState?.name ?: "UNKNOWN"
                Log.i(TAG, "ICE state -> ${_iceState.value}")
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}

            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate?.let(onLocalIceCandidate)
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}

            override fun onDataChannel(dc: DataChannel?) {
                dc?.let { attachDataChannel(it) }
            }

            override fun onRenegotiationNeeded() {}

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is VideoTrack) {
                    track.setEnabled(true)
                    _remoteVideoTrack.value = track
                } else if (track is AudioTrack) {
                    track.setEnabled(true)
                }
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (track is VideoTrack) {
                    track.setEnabled(true)
                    _remoteVideoTrack.value = track
                } else if (track is AudioTrack) {
                    track.setEnabled(true)
                }
            }
        })
        peerConnection = pc
        return pc
    }

    private fun attachDataChannel(channel: DataChannel) {
        controlChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                val isOpen = channel.state() == DataChannel.State.OPEN
                _dataChannelOpen.value = isOpen
                Log.i(TAG, "DataChannel '${channel.label()}' state -> ${channel.state()}")
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                val text = String(bytes, StandardCharsets.UTF_8)
                ControlPacket.fromJsonString(text)?.let(onControlPacketReceived)
            }
        })
    }

    fun startAsSharer(
        mediaProjectionResultData: Intent,
        audioEnabled: Boolean,
        onOfferCreated: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        try {
            val factory = ensureFactory()
            val pc = createPeerConnection() ?: run {
                onError("Unable to initialize WebRTC PeerConnection")
                return
            }

            // Create local video source + track (multiplexed between screen & cameras without stopping MediaProjection)
            val videoSource = factory.createVideoSource(true)
            localVideoSource = videoSource
            val videoTrack = factory.createVideoTrack("pairdeck_video_0", videoSource)
            videoTrack.setEnabled(true)
            localVideoTrack = videoTrack
            pc.addTrack(videoTrack, listOf("pairdeck_stream"))

            // Start ScreenCapturerAndroid
            activeVideoSource = VideoSource.SCREEN
            val helper = SurfaceTextureHelper.create("PairDeckScreenThread", eglBase.eglBaseContext)
            screenTextureHelper = helper
            val capturer = ScreenCapturerAndroid(
                mediaProjectionResultData,
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        Log.i(TAG, "MediaProjection stopped by system")
                        onProjectionStoppedBySystem()
                    }
                }
            )
            screenCapturer = capturer
            capturer.initialize(helper, appContext, object : CapturerObserver {
                override fun onCapturerStarted(success: Boolean) {
                    if (activeVideoSource == VideoSource.SCREEN) {
                        videoSource.capturerObserver.onCapturerStarted(success)
                    }
                }

                override fun onCapturerStopped() {
                    if (activeVideoSource == VideoSource.SCREEN) {
                        videoSource.capturerObserver.onCapturerStopped()
                    }
                }

                override fun onFrameCaptured(frame: VideoFrame) {
                    if (activeVideoSource == VideoSource.SCREEN) {
                        videoSource.capturerObserver.onFrameCaptured(frame)
                    }
                }
            })
            capturer.startCapture(720, 1280, 24)

            // Optional microphone audio track if permission is granted
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                val audioConstraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
                }
                val audioSource = factory.createAudioSource(audioConstraints)
                localAudioSource = audioSource
                val audioTrack = factory.createAudioTrack("pairdeck_audio_0", audioSource)
                audioTrack.setEnabled(audioEnabled)
                localAudioTrack = audioTrack
                pc.addTrack(audioTrack, listOf("pairdeck_stream"))
            }

            // Create ordered WebRTC DataChannel for low-latency remote touch & media control
            val dcInit = DataChannel.Init().apply { ordered = true }
            val dc = pc.createDataChannel("pairdeck-control", dcInit)
            if (dc != null) attachDataChannel(dc)

            // Create SDP Offer
            val sdpConstraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
            }
            pc.createOffer(object : SimpleSdpObserver() {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    val offer = sdp ?: return
                    pc.setLocalDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            onOfferCreated(offer.description)
                        }
                        override fun onSetFailure(error: String?) {
                            onError(error ?: "Failed to set local offer description")
                        }
                    }, offer)
                }

                override fun onCreateFailure(error: String?) {
                    onError(error ?: "Failed to create WebRTC SDP offer")
                }
            }, sdpConstraints)
        } catch (e: Exception) {
            Log.e(TAG, "Error starting WebRTC sharer", e)
            onError(e.localizedMessage ?: "Failed to start WebRTC Screen Sharer")
        }
    }

    fun applyRemoteAnswer(answerSdp: String, onError: (String) -> Unit = {}) {
        val pc = peerConnection ?: return
        if (pc.remoteDescription != null) return
        val sdp = SessionDescription(SessionDescription.Type.ANSWER, answerSdp)
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetFailure(error: String?) {
                onError(error ?: "Failed to apply remote SDP answer")
            }
        }, sdp)
    }

    fun startAsController(
        offerSdp: String,
        onAnswerCreated: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        try {
            val pc = createPeerConnection() ?: run {
                onError("Unable to initialize WebRTC PeerConnection")
                return
            }

            // Ensure controller audio output routes clearly
            setSpeakerphone(true)

            val offer = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
            pc.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    val answerConstraints = MediaConstraints().apply {
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
                        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    }
                    pc.createAnswer(object : SimpleSdpObserver() {
                        override fun onCreateSuccess(sdp: SessionDescription?) {
                            val answer = sdp ?: return
                            pc.setLocalDescription(object : SimpleSdpObserver() {
                                override fun onSetSuccess() {
                                    onAnswerCreated(answer.description)
                                }

                                override fun onSetFailure(error: String?) {
                                    onError(error ?: "Failed to set local SDP answer")
                                }
                            }, answer)
                        }

                        override fun onCreateFailure(error: String?) {
                            onError(error ?: "Failed to create WebRTC SDP answer")
                        }
                    }, answerConstraints)
                }

                override fun onSetFailure(error: String?) {
                    onError(error ?: "Failed to apply remote SDP offer")
                }
            }, offer)
        } catch (e: Exception) {
            Log.e(TAG, "Error starting WebRTC controller", e)
            onError(e.localizedMessage ?: "Failed to start WebRTC Controller")
        }
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidateSdp: String) {
        val pc = peerConnection ?: return
        try {
            pc.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidateSdp))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to add remote ICE candidate: ${e.message}")
        }
    }

    fun switchVideoSource(newSource: VideoSource): Boolean {
        val videoSource = localVideoSource ?: return false
        if (newSource == VideoSource.SCREEN) {
            stopCameraCapturer()
            activeVideoSource = VideoSource.SCREEN
            return true
        }

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Cannot switch to camera without CAMERA permission")
            return false
        }

        stopCameraCapturer()
        val enumerator = Camera2Enumerator(appContext)
        val wantFront = newSource == VideoSource.CAMERA_FRONT
        val targetName = enumerator.deviceNames.firstOrNull { name ->
            if (wantFront) enumerator.isFrontFacing(name) else enumerator.isBackFacing(name)
        } ?: enumerator.deviceNames.firstOrNull() ?: return false

        val camCapturer = enumerator.createCapturer(targetName, null) ?: return false
        val helper = SurfaceTextureHelper.create("PairDeckCameraThread", eglBase.eglBaseContext)
        cameraCapturer = camCapturer
        cameraTextureHelper = helper
        activeVideoSource = newSource

        camCapturer.initialize(helper, appContext, object : CapturerObserver {
            override fun onCapturerStarted(success: Boolean) {
                if (activeVideoSource == newSource) {
                    videoSource.capturerObserver.onCapturerStarted(success)
                }
            }

            override fun onCapturerStopped() {}

            override fun onFrameCaptured(frame: VideoFrame) {
                if (activeVideoSource == newSource) {
                    videoSource.capturerObserver.onFrameCaptured(frame)
                }
            }
        })
        camCapturer.startCapture(720, 1280, 24)
        return true
    }

    fun setLocalAudioEnabled(enabled: Boolean) {
        localAudioTrack?.setEnabled(enabled)
    }

    fun setSpeakerphone(enabled: Boolean) {
        try {
            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = enabled
            _speakerphoneEnabled.value = enabled
        } catch (e: Exception) {
            Log.w(TAG, "AudioManager speaker toggle failed: ${e.message}")
        }
    }

    fun sendControlPacket(packet: ControlPacket): Boolean {
        val dc = controlChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        return try {
            val bytes = packet.toJsonString().toByteArray(StandardCharsets.UTF_8)
            dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
        } catch (e: Exception) {
            Log.w(TAG, "DataChannel send failed: ${e.message}")
            false
        }
    }

    private fun stopCameraCapturer() {
        try {
            cameraCapturer?.stopCapture()
        } catch (_: Exception) {}
        try {
            cameraCapturer?.dispose()
        } catch (_: Exception) {}
        cameraCapturer = null
        try {
            cameraTextureHelper?.dispose()
        } catch (_: Exception) {}
        cameraTextureHelper = null
    }

    fun dispose() {
        stopCameraCapturer()
        try {
            screenCapturer?.stopCapture()
        } catch (_: Exception) {}
        try {
            screenCapturer?.dispose()
        } catch (_: Exception) {}
        screenCapturer = null
        try {
            screenTextureHelper?.dispose()
        } catch (_: Exception) {}
        screenTextureHelper = null

        try {
            controlChannel?.close()
            controlChannel?.dispose()
        } catch (_: Exception) {}
        controlChannel = null

        try {
            localVideoTrack?.dispose()
            localVideoSource?.dispose()
            localAudioTrack?.dispose()
            localAudioSource?.dispose()
        } catch (_: Exception) {}
        localVideoTrack = null
        localVideoSource = null
        localAudioTrack = null
        localAudioSource = null

        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (_: Exception) {}
        peerConnection = null

        try {
            peerConnectionFactory?.dispose()
        } catch (_: Exception) {}
        peerConnectionFactory = null

        try {
            eglBase.release()
        } catch (_: Exception) {}

        _remoteVideoTrack.value = null
        _dataChannelOpen.value = false
        _iceState.value = "CLOSED"
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

    companion object {
        private const val TAG = "WebRtcEngine"
        @Volatile
        private var factoryInitialized = false
    }
}
