package com.example.trupresence.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionStatus
import com.google.accompanist.permissions.rememberPermissionState

// =============================================================================
// ui/screens/BackgroundLocationScreen.kt
// =============================================================================
// Shown after the user has granted foreground Camera + Location permissions but
// BEFORE check-in starts. Explains WHY background location is needed
// (geofence EXIT auto check-out) and guides the user to Settings.
//
// Android 10 (API 29+): ACCESS_BACKGROUND_LOCATION is a separate permission
// that cannot be requested in a normal dialog on Android 11+. The system
// forces the user to grant it from Settings → App → Location → "Allow all the time".
//
// This screen:
//   1. Shows a clear, honest explanation (not a dark pattern).
//   2. Has a primary "Go to Settings" CTA.
//   3. Has a "Skip for now" — the app still works, but auto check-out won't
//      fire in the background (user must manually check out).
//   4. Disappears automatically once the permission is granted (permission
//      state is re-checked when the app resumes from Settings).
// =============================================================================

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun BackgroundLocationGate(
    /** Called when the permission is already granted OR the user taps Skip. */
    onProceed: () -> Unit,
    content: @Composable () -> Unit
) {
    // Only gate on API 29+. On earlier APIs background location is automatic.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        content()
        return
    }

    val bgLocationPermission = rememberPermissionState(
        Manifest.permission.ACCESS_BACKGROUND_LOCATION
    )

    when (bgLocationPermission.status) {
        // ── Already granted → show the actual screen ────────────────────────
        PermissionStatus.Granted -> content()

        // ── Not granted → show rationale ───────────────────────────────────
        is PermissionStatus.Denied -> {
            BackgroundLocationRationaleScreen(
                onGoToSettings = onProceed,   // parent will navigate to settings
                onSkip = onProceed
            )
        }
    }
}

/**
 * Standalone composable — can also be shown inline anywhere in the app as a
 * card (e.g. on the Dashboard as a persistent nudge).
 */
@Composable
fun BackgroundLocationRationaleScreen(
    onGoToSettings: () -> Unit,
    onSkip: () -> Unit
) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(false) }

    // Small delay so the screen animates in after navigation transition.
    LaunchedEffect(Unit) { visible = true }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F0C29)),
        contentAlignment = Alignment.Center
    ) {
        AnimatedVisibility(
            visible = visible,
            enter   = fadeIn() + slideInVertically(initialOffsetY = { it / 3 })
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                horizontalAlignment  = Alignment.CenterHorizontally,
                verticalArrangement  = Arrangement.spacedBy(20.dp)
            ) {

                // ── Icon cluster ─────────────────────────────────────────────
                Box(
                    modifier        = Modifier.size(96.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(Color(0xFF7C83FD).copy(0.25f), Color.Transparent)
                                )
                            )
                    )
                    Icon(
                        Icons.Default.MyLocation, null,
                        modifier = Modifier.size(48.dp),
                        tint     = Color(0xFF7C83FD)
                    )
                }

                // ── Headline ─────────────────────────────────────────────────
                Text(
                    "Enable Background Location",
                    color      = Color.White,
                    fontSize   = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign  = TextAlign.Center
                )

                Text(
                    "TruPresence uses background location to automatically check you out when you leave the office.",
                    color     = Color.White.copy(0.65f),
                    fontSize  = 14.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp
                )

                // ── Feature cards ────────────────────────────────────────────
                FeatureCard(
                    icon  = Icons.Default.LocationOn,
                    title = "Automatic Check-Out",
                    desc  = "When your device crosses the office boundary, attendance is logged instantly — no need to remember to tap check-out."
                )
                FeatureCard(
                    icon  = Icons.Default.Shield,
                    title = "No background tracking",
                    desc  = "Location is only read when you physically exit the geofence. We do not record your location at any other time."
                )

                Spacer(Modifier.height(8.dp))

                // ── Steps hint ───────────────────────────────────────────────
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape    = RoundedCornerShape(14.dp),
                    colors   = CardDefaults.cardColors(
                        containerColor = Color(0xFF7C83FD).copy(0.1f)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            "How to grant this permission:",
                            color      = Color(0xFF7C83FD),
                            fontWeight = FontWeight.SemiBold,
                            fontSize   = 13.sp
                        )
                        Text(
                            "Settings → Apps → TruPresence → Permissions → Location → Allow all the time",
                            color    = Color.White.copy(0.7f),
                            fontSize = 12.sp,
                            lineHeight = 18.sp
                        )
                    }
                }

                // ── CTAs ─────────────────────────────────────────────────────
                Button(
                    onClick = {
                        // Open app-specific Settings page — user can then tap
                        // Location → "Allow all the time".
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                        // onGoToSettings signals to the parent that the gate was
                        // acknowledged (parent may navigate forward).
                        onGoToSettings()
                    },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape    = RoundedCornerShape(14.dp),
                    colors   = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C83FD))
                ) {
                    Icon(Icons.Default.LocationOn, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Open Settings", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }

                TextButton(onClick = onSkip) {
                    Text(
                        "Skip for now — I'll check out manually",
                        color    = Color.White.copy(0.45f),
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun FeatureCard(
    icon:  androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    desc:  String
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape    = RoundedCornerShape(14.dp),
        colors   = CardDefaults.cardColors(containerColor = Color(0xFF1A1A2E))
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment     = Alignment.Top
        ) {
            Box(
                modifier        = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF7C83FD).copy(0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = Color(0xFF7C83FD), modifier = Modifier.size(18.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(desc, color = Color.White.copy(0.55f), fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }
}
