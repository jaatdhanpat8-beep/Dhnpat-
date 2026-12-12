package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.viewmodel.PermissionSnapshot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchitectureSheet(
    userEmail: String,
    deviceId: String,
    permissions: PermissionSnapshot,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "PairDeck System Architecture",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Live runtime layers & security isolation",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_architecture_sheet_button")
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }

            ArchitectureLayerCard(
                icon = Icons.Filled.Security,
                title = "1. Google Auth & Same-Gmail Isolation",
                detail = "Jetpack Credential Manager -> Firebase Auth UID. All devices logged into $userEmail share /users/{uid}/devices and cannot be accessed by any other account.",
                healthy = true,
                statusLabel = "UID ACTIVE"
            )

            ArchitectureLayerCard(
                icon = Icons.Filled.CloudDone,
                title = "2. Firestore Auto-Pairing & Signaling",
                detail = "Device ID: $deviceId\nReal-time snapshots() sync paired devices, SDP Offer/Answer exchange, trickle ICE candidates, and fallback commands under zero-trust security rules.",
                healthy = true,
                statusLabel = "SYNCED"
            )

            ArchitectureLayerCard(
                icon = Icons.Filled.SettingsInputAntenna,
                title = "3. WebRTC Media & DataChannel Engine",
                detail = "Unified Plan PeerConnection + MediaProjection ScreenCapturerAndroid + Camera2 front/back multiplexer + AudioTrack + ordered 'pairdeck-control' DataChannel.",
                healthy = permissions.cameraGranted && permissions.audioGranted,
                statusLabel = if (permissions.cameraGranted && permissions.audioGranted) "MEDIA READY" else "PARTIAL PERMS"
            )

            ArchitectureLayerCard(
                icon = Icons.Filled.TouchApp,
                title = "4. Accessibility Gesture Dispatcher",
                detail = "RemoteControlAccessibilityService maps normalized (0..1) tap, long-press, and swipe vectors to live screen pixels via dispatchGesture() + Back/Home/Recents.",
                healthy = permissions.accessibilityEnabled,
                statusLabel = if (permissions.accessibilityEnabled) "ENABLED" else "NOT ENABLED"
            )

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ArchitectureLayerCard(
    icon: ImageVector,
    title: String,
    detail: String,
    healthy: Boolean,
    statusLabel: String
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (healthy) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (healthy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (healthy) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = if (healthy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (healthy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
