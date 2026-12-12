package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class DeviceRole {
    IDLE,
    SHARER,
    CONTROLLER;

    companion object {
        fun safeValueOf(raw: String): DeviceRole =
            entries.firstOrNull { it.name == raw } ?: IDLE
    }
}

enum class SessionStatus {
    WAITING,
    OFFERING,
    CONNECTED,
    ENDED;

    companion object {
        fun safeValueOf(raw: String): SessionStatus =
            entries.firstOrNull { it.name == raw } ?: ENDED
    }
}

enum class VideoSource {
    SCREEN,
    CAMERA_FRONT,
    CAMERA_BACK;

    companion object {
        fun safeValueOf(raw: String): VideoSource =
            entries.firstOrNull { it.name == raw } ?: SCREEN
    }
}

enum class IceSenderRole {
    SHARER,
    CONTROLLER;

    companion object {
        fun safeValueOf(raw: String): IceSenderRole =
            entries.firstOrNull { it.name == raw } ?: SHARER
    }
}

enum class CommandType {
    TAP,
    SWIPE,
    LONG_PRESS,
    BACK,
    HOME,
    RECENTS,
    SWITCH_SOURCE,
    TOGGLE_AUDIO;

    companion object {
        fun safeValueOf(raw: String): CommandType? =
            entries.firstOrNull { it.name == raw }
    }
}

@Keep
@IgnoreExtraProperties
data class UserAccount(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PairedDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val model: String = "",
    val role: String = DeviceRole.IDLE.name,
    val online: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val cameraPermissionGranted: Boolean = false,
    val audioPermissionGranted: Boolean = false,
    val activeSessionId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
    @ServerTimestamp val lastSeenAt: Timestamp? = null
) {
    val parsedRole: DeviceRole get() = DeviceRole.safeValueOf(role)
}

@Keep
@IgnoreExtraProperties
data class RemoteSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sharerDeviceId: String = "",
    val sharerDeviceName: String = "",
    val controllerDeviceId: String = "",
    val controllerDeviceName: String = "",
    val status: String = SessionStatus.WAITING.name,
    val videoSource: String = VideoSource.SCREEN.name,
    val audioEnabled: Boolean = true,
    val remoteTouchEnabled: Boolean = true,
    val offerSdp: String = "",
    val answerSdp: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedStatus: SessionStatus get() = SessionStatus.safeValueOf(status)
    val parsedVideoSource: VideoSource get() = VideoSource.safeValueOf(videoSource)
}

@Keep
@IgnoreExtraProperties
data class IceCandidateDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val senderDeviceId: String = "",
    val senderRole: String = IceSenderRole.SHARER.name,
    val sdpMid: String = "",
    val sdpMLineIndex: Long = 0L,
    val candidate: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val parsedSenderRole: IceSenderRole get() = IceSenderRole.safeValueOf(senderRole)
}

@Keep
@IgnoreExtraProperties
data class RemoteControlCommand(
    @DocumentId val id: String = "",
    val userId: String = "",
    val targetDeviceId: String = "",
    val senderDeviceId: String = "",
    val type: String = CommandType.TAP.name,
    val x: Double = 0.0,
    val y: Double = 0.0,
    val endX: Double = 0.0,
    val endY: Double = 0.0,
    val durationMs: Long = 0L,
    val payload: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val parsedType: CommandType? get() = CommandType.safeValueOf(type)
}
