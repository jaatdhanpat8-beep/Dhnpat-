package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class PairDeckRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun validateId(id: String, label: String) {
        require(id.isNotBlank() && id.length <= 128 && ID_REGEX.matches(id)) {
            "Invalid $label format."
        }
    }

    suspend fun upsertUserAccount(
        displayName: String,
        email: String,
        photoUrl: String?
    ): Result<Unit> {
        var docPath = "users/unauthenticated"
        return try {
            val uid = requireUserId()
            validateId(uid, "userId")
            val docRef = db.collection("users").document(uid)
            docPath = docRef.path

            val safeName = displayName.trim().ifBlank { "PairDeck User" }.take(120)
            val safeEmail = email.trim().ifBlank { "user@gmail.com" }.take(254)
            val safePhoto = photoUrl?.trim()?.take(1024)?.ifBlank { null }

            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val updateMap = buildMap<String, Any> {
                    put("displayName", safeName)
                    put("email", safeEmail)
                    if (safePhoto != null) put("photoUrl", safePhoto)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updateMap).await()
            } else {
                val createMap = buildMap<String, Any> {
                    put("userId", uid)
                    put("displayName", safeName)
                    put("email", safeEmail)
                    if (safePhoto != null) put("photoUrl", safePhoto)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(createMap).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun upsertPairedDevice(
        deviceId: String,
        deviceName: String,
        model: String,
        role: DeviceRole,
        online: Boolean,
        accessibilityEnabled: Boolean,
        cameraPermissionGranted: Boolean,
        audioPermissionGranted: Boolean,
        activeSessionId: String
    ): Result<Unit> {
        var docPath = "users/unauthenticated/devices/$deviceId"
        return try {
            val uid = requireUserId()
            validateId(uid, "userId")
            validateId(deviceId, "deviceId")
            if (activeSessionId.isNotEmpty()) validateId(activeSessionId, "activeSessionId")

            val docRef = db.collection("users").document(uid).collection("devices").document(deviceId)
            docPath = docRef.path

            val safeName = deviceName.trim().ifBlank { "Android Device" }.take(80)
            val safeModel = model.trim().ifBlank { "Android" }.take(80)
            val snapshot = docRef.get().await()

            if (snapshot.exists()) {
                val updatePayload = mapOf(
                    "deviceName" to safeName,
                    "model" to safeModel,
                    "role" to role.name,
                    "online" to online,
                    "accessibilityEnabled" to accessibilityEnabled,
                    "cameraPermissionGranted" to cameraPermissionGranted,
                    "audioPermissionGranted" to audioPermissionGranted,
                    "activeSessionId" to activeSessionId,
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "lastSeenAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updatePayload).await()
            } else {
                val createPayload = mapOf(
                    "userId" to uid,
                    "deviceName" to safeName,
                    "model" to safeModel,
                    "role" to role.name,
                    "online" to online,
                    "accessibilityEnabled" to accessibilityEnabled,
                    "cameraPermissionGranted" to cameraPermissionGranted,
                    "audioPermissionGranted" to audioPermissionGranted,
                    "activeSessionId" to activeSessionId,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "lastSeenAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markDeviceOffline(deviceId: String): Result<Unit> {
        var docPath = "users/unauthenticated/devices/$deviceId"
        return try {
            val uid = requireUserId()
            validateId(deviceId, "deviceId")
            val docRef = db.collection("users").document(uid).collection("devices").document(deviceId)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                docRef.update(
                    mapOf(
                        "role" to DeviceRole.IDLE.name,
                        "online" to false,
                        "activeSessionId" to "",
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "lastSeenAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    fun observePairedDevices(userId: String): Flow<List<PairedDevice>> = flow {
        val path = "users/$userId/devices"
        emitAll(
            db.collection("users").document(userId).collection("devices")
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        PairedDevice::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.lastSeenAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeSessions(userId: String): Flow<List<RemoteSession>> = flow {
        val path = "users/$userId/sessions"
        emitAll(
            db.collection("users").document(userId).collection("sessions")
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        RemoteSession::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeSession(userId: String, sessionId: String): Flow<RemoteSession?> = flow {
        val path = "users/$userId/sessions/$sessionId"
        emitAll(
            db.collection("users").document(userId).collection("sessions").document(sessionId)
                .snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            RemoteSession::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(ex, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createSession(
        sharerDeviceId: String,
        sharerDeviceName: String,
        audioEnabled: Boolean,
        remoteTouchEnabled: Boolean
    ): Result<String> {
        var docPath = "users/unauthenticated/sessions"
        return try {
            val uid = requireUserId()
            validateId(sharerDeviceId, "sharerDeviceId")
            val docRef = db.collection("users").document(uid).collection("sessions").document()
            docPath = docRef.path

            val payload = mapOf(
                "userId" to uid,
                "sharerDeviceId" to sharerDeviceId,
                "sharerDeviceName" to sharerDeviceName.trim().ifBlank { "Screen Sharer" }.take(80),
                "controllerDeviceId" to "",
                "controllerDeviceName" to "",
                "status" to SessionStatus.WAITING.name,
                "videoSource" to VideoSource.SCREEN.name,
                "audioEnabled" to audioEnabled,
                "remoteTouchEnabled" to remoteTouchEnabled,
                "offerSdp" to "",
                "answerSdp" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun publishOffer(sessionId: String, offerSdp: String): Result<Unit> {
        var docPath = "users/unauthenticated/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            validateId(sessionId, "sessionId")
            require(offerSdp.length <= 32000) { "Offer SDP exceeds maximum allowed length." }
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "offerSdp" to offerSdp,
                    "status" to SessionStatus.OFFERING.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun publishAnswer(
        sessionId: String,
        controllerDeviceId: String,
        controllerDeviceName: String,
        answerSdp: String
    ): Result<Unit> {
        var docPath = "users/unauthenticated/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            validateId(sessionId, "sessionId")
            validateId(controllerDeviceId, "controllerDeviceId")
            require(answerSdp.length <= 32000) { "Answer SDP exceeds maximum allowed length." }
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "controllerDeviceId" to controllerDeviceId,
                    "controllerDeviceName" to controllerDeviceName.trim().ifBlank { "Controller" }.take(80),
                    "answerSdp" to answerSdp,
                    "status" to SessionStatus.CONNECTED.name,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateSessionControls(
        sessionId: String,
        videoSource: VideoSource,
        audioEnabled: Boolean,
        remoteTouchEnabled: Boolean
    ): Result<Unit> {
        var docPath = "users/unauthenticated/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            validateId(sessionId, "sessionId")
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "videoSource" to videoSource.name,
                    "audioEnabled" to audioEnabled,
                    "remoteTouchEnabled" to remoteTouchEnabled,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun endSession(sessionId: String): Result<Unit> {
        var docPath = "users/unauthenticated/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            validateId(sessionId, "sessionId")
            val docRef = db.collection("users").document(uid).collection("sessions").document(sessionId)
            docPath = docRef.path
            val snap = docRef.get().await()
            if (snap.exists() && snap.getString("status") != SessionStatus.ENDED.name) {
                docRef.update(
                    mapOf(
                        "status" to SessionStatus.ENDED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun addIceCandidate(
        sessionId: String,
        senderDeviceId: String,
        senderRole: IceSenderRole,
        sdpMid: String,
        sdpMLineIndex: Int,
        candidate: String
    ): Result<Unit> {
        var docPath = "users/unauthenticated/sessions/$sessionId/candidates"
        return try {
            val uid = requireUserId()
            validateId(sessionId, "sessionId")
            validateId(senderDeviceId, "senderDeviceId")
            val safeCandidate = candidate.trim().take(2048)
            require(safeCandidate.isNotEmpty()) { "ICE candidate cannot be empty." }
            val docRef = db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .collection("candidates").document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "senderDeviceId" to senderDeviceId,
                    "senderRole" to senderRole.name,
                    "sdpMid" to sdpMid.take(64),
                    "sdpMLineIndex" to sdpMLineIndex.coerceIn(0, 16).toLong(),
                    "candidate" to safeCandidate,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    fun observeIceCandidates(userId: String, sessionId: String): Flow<List<IceCandidateDoc>> = flow {
        val path = "users/$userId/sessions/$sessionId/candidates"
        emitAll(
            db.collection("users").document(userId)
                .collection("sessions").document(sessionId)
                .collection("candidates")
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        IceCandidateDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun sendRemoteCommand(
        sessionId: String,
        targetDeviceId: String,
        senderDeviceId: String,
        type: CommandType,
        x: Double = 0.0,
        y: Double = 0.0,
        endX: Double = 0.0,
        endY: Double = 0.0,
        durationMs: Long = 0L,
        payload: String = ""
    ): Result<Unit> {
        var docPath = "users/unauthenticated/sessions/$sessionId/commands"
        return try {
            val uid = requireUserId()
            validateId(sessionId, "sessionId")
            validateId(targetDeviceId, "targetDeviceId")
            validateId(senderDeviceId, "senderDeviceId")
            val docRef = db.collection("users").document(uid)
                .collection("sessions").document(sessionId)
                .collection("commands").document()
            docPath = docRef.path
            docRef.set(
                mapOf(
                    "userId" to uid,
                    "targetDeviceId" to targetDeviceId,
                    "senderDeviceId" to senderDeviceId,
                    "type" to type.name,
                    "x" to x.coerceIn(0.0, 1.0),
                    "y" to y.coerceIn(0.0, 1.0),
                    "endX" to endX.coerceIn(0.0, 1.0),
                    "endY" to endY.coerceIn(0.0, 1.0),
                    "durationMs" to durationMs.coerceIn(0L, 5000L),
                    "payload" to payload.take(128),
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    fun observeRemoteCommands(userId: String, sessionId: String): Flow<List<RemoteControlCommand>> = flow {
        val path = "users/$userId/sessions/$sessionId/commands"
        emitAll(
            db.collection("users").document(userId)
                .collection("sessions").document(sessionId)
                .collection("commands")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snap ->
                    snap.toObjects(
                        RemoteControlCommand::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    private companion object {
        val ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
    }
}
