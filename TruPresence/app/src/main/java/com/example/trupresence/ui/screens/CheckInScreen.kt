package com.example.trupresence.ui.screens

import android.Manifest
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.trupresence.security.LivenessAnalyzer
import com.example.trupresence.security.LivenessState
import com.example.trupresence.viewmodel.CheckInStep
import com.example.trupresence.viewmodel.CheckInViewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import java.util.concurrent.Executors

// =============================================================================
// ui/screens/CheckInScreen.kt — Zero-Trust Check-In UI (ML Kit integrated)
// =============================================================================

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun CheckInScreen(
    geofenceId: String,
    onDismiss: () -> Unit,
    viewModel: CheckInViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(geofenceId) {
        viewModel.targetGeofenceId = geofenceId
    }

    // ── Permission Gate ────────────────────────────────────────────────────
    val permissions = rememberMultiplePermissionsState(
        listOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION)
    )
    LaunchedEffect(Unit) {
        if (!permissions.allPermissionsGranted) permissions.launchMultiplePermissionRequest()
    }
    if (!permissions.allPermissionsGranted) {
        PermissionRationaleScreen(
            onRequest = { permissions.launchMultiplePermissionRequest() },
            onDismiss = onDismiss
        )
        return
    }

    // ── LivenessAnalyzer lifecycle ─────────────────────────────────────────
    // Created once, released when the composable leaves the composition.
    val analyzer = remember {
        LivenessAnalyzer { passed ->
            viewModel.onLivenessResult(passed)
        }
    }
    DisposableEffect(Unit) {
        onDispose { analyzer.release() }
    }

    // Reset the liveness analyzer whenever the check-in step goes back to IDLE
    // (i.e., after a retry/reset) so it doesn't carry over stale face detection state.
    val step = uiState.step
    LaunchedEffect(step) {
        if (step == CheckInStep.IDLE) {
            analyzer.reset()
        }
    }

    val livenessState by analyzer.uiState.collectAsStateWithLifecycle()
    val showCamera = uiState.step == CheckInStep.CHECKING_LIVENESS

    // ── Main Layout ────────────────────────────────────────────────────────
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0F0C29))
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            // ── Camera / Placeholder area (top 50%) ────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.50f)
            ) {
                AnimatedContent(
                    targetState = showCamera,
                    label = "camera_toggle"
                ) { active ->
                    if (active) {
                        // ── Live CameraX + ML Kit analysis ─────────────────
                        CameraWithLiveness(
                            modifier  = Modifier.fillMaxSize(),
                            analyzer  = analyzer
                        )
                    } else {
                        // ── Static placeholder ─────────────────────────────
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF1A1A2E)),
                            contentAlignment = Alignment.Center
                        ) {
                            val icon = when (uiState.step) {
                                CheckInStep.SUCCESS -> Icons.Default.CheckCircle
                                CheckInStep.ERROR   -> Icons.Default.ErrorOutline
                                else                -> Icons.Default.Verified
                            }
                            val tint = when (uiState.step) {
                                CheckInStep.SUCCESS -> Color(0xFF4CAF50)
                                CheckInStep.ERROR   -> MaterialTheme.colorScheme.error
                                else                -> Color(0xFF7C83FD).copy(alpha = 0.25f)
                            }
                            Icon(icon, null, modifier = Modifier.size(80.dp), tint = tint)
                        }
                    }
                }

                // Liveness overlay — shown only while camera is active.
                if (showCamera) {
                    FaceGuideOverlay()
                    LivenessInstructionBanner(
                        instruction = livenessState.instruction,
                        modifier    = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 16.dp)
                    )
                    // Progress pill at the bottom of the camera area.
                    LivenessProgressPill(
                        progress = livenessState.progress,
                        state    = livenessState.state,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
                    )
                }
            }

            // ── Bottom Panel ───────────────────────────────────────────────
            Card(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                shape    = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                colors   = CardDefaults.cardColors(containerColor = Color(0xFF1A1A2E))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        "Zero-Trust Verification",
                        color      = Color.White,
                        style      = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )

                    ZeroTrustChecklist(
                        currentStep = uiState.step,
                        completed   = uiState.stepsCompleted
                    )

                    Spacer(Modifier.weight(1f))

                    // ── Action area (changes per step) ─────────────────────
                    when (uiState.step) {

                        CheckInStep.IDLE -> {
                            Button(
                                onClick  = { viewModel.startCheckIn() },
                                modifier = Modifier.fillMaxWidth().height(54.dp),
                                shape    = RoundedCornerShape(14.dp),
                                colors   = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF7C83FD)
                                )
                            ) {
                                Text("Begin Verification",
                                    fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                        }

                        CheckInStep.CHECKING_LIVENESS -> {
                            // Instruction echoed from the analyzer.
                            Text(
                                livenessState.instruction,
                                color  = Color.White.copy(0.65f),
                                style  = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                                modifier  = Modifier.fillMaxWidth()
                            )
                            // Progress bar driven by ML Kit state.
                            LinearProgressIndicator(
                                progress     = { livenessState.progress },
                                modifier     = Modifier.fillMaxWidth().height(6.dp)
                                    .clip(RoundedCornerShape(50)),
                                color        = Color(0xFF7C83FD),
                                trackColor   = Color.White.copy(0.1f)
                            )
                        }

                        CheckInStep.ERROR -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors   = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        uiState.errorMessage ?: "An error occurred.",
                                        modifier  = Modifier.padding(14.dp),
                                        color     = MaterialTheme.colorScheme.onErrorContainer,
                                        style     = MaterialTheme.typography.bodySmall,
                                        textAlign = TextAlign.Center
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(
                                        onClick  = { viewModel.reset(); onDismiss() },
                                        modifier = Modifier.weight(1f).height(50.dp),
                                        shape    = RoundedCornerShape(12.dp)
                                    ) { Text("Cancel") }
                                    Button(
                                        onClick  = {
                                            // Full reset FIRST — clears errorMessage, stepsCompleted,
                                            // livenessResult, and step back to IDLE.
                                            // The LaunchedEffect above will then call analyzer.reset()
                                            // so the face detection starts fresh on the new session.
                                            viewModel.reset()
                                            viewModel.startCheckIn()
                                        },
                                        modifier = Modifier.weight(1f).height(50.dp),
                                        shape    = RoundedCornerShape(12.dp),
                                        colors   = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF7C83FD)
                                        )
                                    ) { Text("Retry") }
                                }
                            }
                        }

                        CheckInStep.SUCCESS -> {
                            SuccessResultCard(
                                geofenceName   = uiState.geofenceName,
                                locationMethod = uiState.locationMethod,
                                onDone         = { viewModel.reset(); onDismiss() }
                            )
                        }

                        else -> {
                            // GPS / NTP / Sign / Send steps.
                            Row(
                                modifier               = Modifier.fillMaxWidth(),
                                horizontalArrangement  = Arrangement.Center,
                                verticalAlignment      = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    color       = Color(0xFF7C83FD),
                                    strokeWidth = 3.dp
                                )
                                Spacer(Modifier.width(14.dp))
                                Text(
                                    stepToMessage(uiState.step),
                                    color = Color.White.copy(0.8f),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── CameraWithLiveness ────────────────────────────────────────────────────────
// Binds BOTH the Preview (display) and ImageAnalysis (ML Kit frames) use cases
// to the same CameraX lifecycle. Both run concurrently from the front camera.

@Composable
private fun CameraWithLiveness(
    modifier: Modifier = Modifier,
    analyzer: LivenessAnalyzer
) {
    val context        = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView    = remember { PreviewView(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier,
        update = {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                val provider = future.get()

                // Use case 1: camera preview on screen.
                val preview = Preview.Builder().build().also { p ->
                    p.surfaceProvider = previewView.surfaceProvider
                }

                // Use case 2: ML Kit frame-by-frame analysis.
                val imageAnalysis = ImageAnalysis.Builder()
                    // STRATEGY_KEEP_ONLY_LATEST drops frames that arrive faster than
                    // the analyzer can process — prevents queue buildup at 30+ fps.
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .also { ia -> ia.setAnalyzer(analysisExecutor, analyzer) }

                try {
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        preview,
                        imageAnalysis   // Both use cases bound simultaneously.
                    )
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }, ContextCompat.getMainExecutor(context))
        }
    )
}

// ── Overlays ──────────────────────────────────────────────────────────────────

@Composable
private fun FaceGuideOverlay() {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.45f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
        label = "oval_alpha"
    )
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(200.dp, 260.dp)
                .alpha(pulse)
                .border(
                    width = 3.dp,
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF7C83FD), Color(0xFF5E60CE))
                    ),
                    shape = RoundedCornerShape(50)
                )
        )
    }
}

/** Instruction banner driven by the live ML Kit state, not a timer. */
@Composable
private fun LivenessInstructionBanner(
    instruction: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape  = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.Black.copy(alpha = 0.65f))
    ) {
        Text(
            text       = instruction,
            modifier   = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            color      = Color.White,
            fontWeight = FontWeight.Medium,
            fontSize   = 14.sp
        )
    }
}

/** Small pill showing ML Kit analysis progress below the camera frame. */
@Composable
private fun LivenessProgressPill(
    progress: Float,
    state: LivenessState,
    modifier: Modifier = Modifier
) {
    val color = when (state) {
        LivenessState.PASSED  -> Color(0xFF4CAF50)
        LivenessState.FAILED  -> MaterialTheme.colorScheme.error
        else                  -> Color(0xFF7C83FD)
    }
    Card(
        modifier = modifier,
        shape  = RoundedCornerShape(50),
        colors = CardDefaults.cardColors(containerColor = Color.Black.copy(0.65f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LinearProgressIndicator(
                progress     = { progress },
                modifier     = Modifier.width(100.dp).height(5.dp).clip(RoundedCornerShape(50)),
                color        = color,
                trackColor   = Color.White.copy(0.15f)
            )
            Text(
                "${(progress * 100).toInt()}%",
                color = Color.White.copy(0.8f),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

// ── Checklist ─────────────────────────────────────────────────────────────────

@Composable
private fun ZeroTrustChecklist(currentStep: CheckInStep, completed: Int) {
    data class StepItem(val label: String, val desc: String, val icon: ImageVector, val position: Int)

    val steps = listOf(
        StepItem("Biometric Liveness", "Face matched locally via ML Kit", Icons.Default.Face, 1),
        StepItem("GPS Location", "Coordinates verified against geofence", Icons.Default.LocationOn, 2),
        StepItem("NTP Time Sync", "Preventing time-travel/replay attacks", Icons.Default.AccessTime, 3),
        StepItem("Signing Payload", "Cryptographic proof of origin", Icons.Default.Key, 4),
        StepItem("Server Verification", "Final Zero-Trust policy check", Icons.Default.CloudDone, 5),
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        steps.forEach { step ->
            val isDone   = completed >= step.position
            val isActive = !isDone
                && currentStep != CheckInStep.IDLE
                && currentStep != CheckInStep.SUCCESS
                && currentStep != CheckInStep.ERROR
                && step.position == completed + 1

            val tint by animateColorAsState(
                when {
                    isDone   -> Color(0xFF4CAF50)
                    isActive -> Color(0xFF7C83FD)
                    else     -> Color.White.copy(0.2f)
                }, label = "step_color"
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(tint.copy(0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isDone -> Icon(Icons.Default.Check, null,
                            tint = Color(0xFF4CAF50), modifier = Modifier.size(18.dp))
                        isActive -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp, color = Color(0xFF7C83FD))
                        else -> Icon(step.icon, null,
                            tint = tint, modifier = Modifier.size(16.dp))
                    }
                }
                Column {
                    Text(
                        step.label,
                        color      = if (isDone || isActive) Color.White else Color.White.copy(0.3f),
                        style      = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
                    )
                    Text(
                        step.desc,
                        color      = if (isDone || isActive) Color.White.copy(0.6f) else Color.White.copy(0.2f),
                        style      = MaterialTheme.typography.bodySmall,
                        fontSize   = 11.sp
                    )
                }
            }
        }
    }
}

// ── Result Cards ──────────────────────────────────────────────────────────────

@Composable
private fun SuccessResultCard(
    geofenceName: String?,
    locationMethod: String?,
    onDone: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(Icons.Default.CheckCircle, null,
            tint = Color(0xFF4CAF50), modifier = Modifier.size(56.dp))
        Text("Check-In Approved!", color = Color.White,
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (!geofenceName.isNullOrBlank()) {
            Text("📍 $geofenceName", color = Color.White.copy(0.7f),
                style = MaterialTheme.typography.bodySmall)
        }
        if (!locationMethod.isNullOrBlank()) {
            val badge = if (locationMethod.equals("GPS", true))
                "✅ GPS Verified" else "📶 Wi-Fi Fingerprint Verified"
            Text(badge, color = Color(0xFF7C83FD),
                style = MaterialTheme.typography.labelMedium)
        }
        Button(
            onClick  = onDone,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape    = RoundedCornerShape(14.dp),
            colors   = ButtonDefaults.buttonColors(containerColor = Color(0xFF4CAF50))
        ) { Text("Done", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
    }
}

@Composable
private fun PermissionRationaleScreen(onRequest: () -> Unit, onDismiss: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0F0C29)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(Icons.Default.SecurityUpdate, null,
                tint = Color(0xFF7C83FD), modifier = Modifier.size(64.dp))
            Text("Permissions Required", color = Color.White,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center)
            Text(
                "TruPresence needs Camera (liveness) and Precise Location (GPS check-in) to work.",
                color = Color.White.copy(0.7f), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium
            )
            Button(
                onClick  = onRequest,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape    = RoundedCornerShape(14.dp),
                colors   = ButtonDefaults.buttonColors(containerColor = Color(0xFF7C83FD))
            ) { Text("Grant Permissions") }
            TextButton(onClick = onDismiss) {
                Text("Not Now", color = Color.White.copy(0.5f))
            }
        }
    }
}

private fun stepToMessage(step: CheckInStep): String = when (step) {
    CheckInStep.FETCHING_LOCATION -> "Acquiring GPS location…"
    CheckInStep.SYNCING_TIME      -> "Syncing with NTP server…"
    CheckInStep.SIGNING_PAYLOAD   -> "Signing with device key…"
    CheckInStep.SENDING_PAYLOAD   -> "Verifying with server…"
    else                          -> "Processing…"
}
