package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.signOutUser
import com.example.data.DeviceIdentityStore
import com.example.data.PairDeckRepository
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.RemoteControllerScreen
import com.example.ui.screens.ScreenSharerScreen
import com.example.ui.theme.PairDeckTheme
import com.example.viewmodel.AppScreen
import com.example.viewmodel.PairDeckViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PairDeckTheme {
                PairDeckAppRoot()
            }
        }
    }
}

@Composable
private fun PairDeckAppRoot() {
    var currentUser by remember { mutableStateOf<FirebaseUser?>(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = { currentUser = Firebase.auth.currentUser }
        )
    } else {
        key(user.uid) {
            AuthenticatedPairDeckFlow(user = user)
        }
    }
}

@Composable
private fun AuthenticatedPairDeckFlow(user: FirebaseUser) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: PairDeckViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                PairDeckViewModel(
                    repository = PairDeckRepository(db),
                    identityStore = DeviceIdentityStore(app.applicationContext),
                    appContext = app.applicationContext,
                    currentUserId = user.uid,
                    userEmail = user.email.orEmpty(),
                    userDisplayName = user.displayName ?: user.email?.substringBefore("@") ?: "PairDeck User",
                    userPhotoUrl = user.photoUrl?.toString()
                )
            }
        }
    )

    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val localDeviceId by viewModel.localDeviceId.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val devicesState by viewModel.pairedDevicesState.collectAsStateWithLifecycle()
    val sessionsState by viewModel.sessionsState.collectAsStateWithLifecycle()
    val controlState by viewModel.controlState.collectAsStateWithLifecycle()
    val remoteVideoTrack by viewModel.remoteVideoTrack.collectAsStateWithLifecycle()
    val accessibilityLive by viewModel.accessibilityLiveConnected.collectAsStateWithLifecycle()

    when (currentScreen) {
        AppScreen.DASHBOARD -> {
            DashboardScreen(
                userEmail = viewModel.userEmail,
                userDisplayName = viewModel.userDisplayName,
                userPhotoUrl = viewModel.userPhotoUrl,
                localDeviceId = localDeviceId,
                permissions = permissions,
                devicesState = devicesState,
                sessionsState = sessionsState,
                onOpenSharer = { viewModel.navigateTo(AppScreen.SCREEN_SHARER) },
                onOpenController = { viewModel.navigateTo(AppScreen.REMOTE_CONTROLLER) },
                onJoinSession = { session -> viewModel.joinSessionAsController(session) },
                onSignOut = {
                    signOutUser(
                        credentialManager = credentialManager,
                        scope = scope,
                        beforeSignOut = { viewModel.prepareForSignOut() }
                    )
                }
            )
        }

        AppScreen.SCREEN_SHARER -> {
            ScreenSharerScreen(
                permissions = permissions,
                controlState = controlState,
                accessibilityLive = accessibilityLive,
                onRefreshPermissions = { viewModel.refreshPermissions() },
                onStartSharing = { intent -> viewModel.startScreenSharing(intent) },
                onStopSharing = { viewModel.stopActiveSession() },
                onSwitchSource = { source -> viewModel.switchLocalVideoSource(source) },
                onToggleAudio = { enabled -> viewModel.setLocalAudioEnabled(enabled) },
                onToggleRemoteTouch = { enabled -> viewModel.setRemoteTouchEnabled(enabled) },
                onDismissError = { viewModel.clearError() },
                onBack = { viewModel.navigateBackToDashboard() }
            )
        }

        AppScreen.REMOTE_CONTROLLER -> {
            RemoteControllerScreen(
                localDeviceId = localDeviceId,
                sessionsState = sessionsState,
                controlState = controlState,
                remoteVideoTrack = remoteVideoTrack,
                eglBaseContext = viewModel.getEglBaseContext(),
                onJoinSession = { session -> viewModel.joinSessionAsController(session) },
                onSendCommand = { packet -> viewModel.sendControllerCommand(packet) },
                onToggleSpeaker = { viewModel.toggleControllerSpeakerphone() },
                onDisconnect = { viewModel.stopActiveSession() },
                onBack = { viewModel.navigateBackToDashboard() }
            )
        }
    }
}
