package com.example.trupresence.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.firstOrNull
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// =============================================================================
// ui/screens/DashboardScreen.kt
// =============================================================================
// Welcome screen showing:
//   • User greeting card with avatar initials
//   • Today's status card
//   • Attendance history list (mocked for Phase 1)
//   • Prominent Start Check-In FAB
// =============================================================================

fun formatDateTime(isoString: String?): Pair<String, String> {
    if (isoString == null) return Pair("--", "--")
    try {
        val instant = java.time.Instant.parse(isoString)
        val zone = java.time.ZoneId.systemDefault()
        val zdt = instant.atZone(zone)
        val dateFormatter = java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM")
        val timeFormatter = java.time.format.DateTimeFormatter.ofPattern("hh:mm a")
        return Pair(zdt.format(dateFormatter), zdt.format(timeFormatter))
    } catch(e: Exception) {
        return Pair("Unknown", "Unknown")
    }
}

@Composable
fun DashboardScreen(
    userName: String,
    onStartCheckIn: (String) -> Unit,
    onLogout: () -> Unit
) {
    val initial = userName.firstOrNull()?.uppercaseChar() ?: 'U'
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    
    var showGeofencePicker by remember { mutableStateOf(false) }
    var geofences by remember { mutableStateOf<List<com.example.trupresence.data.remote.GeofenceDto>>(emptyList()) }
    var isLoadingGeofences by remember { mutableStateOf(false) }
    
    val activeCheckIn by com.example.trupresence.data.local.TokenStore.activeCheckInFlow(context)
        .collectAsStateWithLifecycle(initialValue = null)

    var history by remember { mutableStateOf<List<com.example.trupresence.data.remote.AttendanceLog>>(emptyList()) }
    var isLoadingHistory by remember { mutableStateOf(true) }

    LaunchedEffect(activeCheckIn) {
        isLoadingHistory = true
        try {
            val session = com.example.trupresence.data.local.TokenStore.sessionFlow(context).firstOrNull()
            if (session != null) {
                val res = com.example.trupresence.data.remote.RetrofitClient.apiService.getLogs(
                    bearer = "Bearer ${session.token}",
                    userId = session.userId!!,
                    limit = 10
                )
                if (res.isSuccessful) {
                    history = res.body()?.logs ?: emptyList()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("Dashboard", "Error fetching history", e)
        } finally {
            isLoadingHistory = false
        }
    }

    Scaffold(
        containerColor = Color(0xFF0F0C29),
        floatingActionButton = {
            if (activeCheckIn != null) {
                ExtendedFloatingActionButton(
                    onClick = {
                        coroutineScope.launch {
                            val session = com.example.trupresence.data.local.TokenStore.sessionFlow(context).firstOrNull()
                            if (session != null) {
                                try {
                                    val req = com.example.trupresence.data.remote.CheckOutRequest(
                                        userId = session.userId!!,
                                        logId = activeCheckIn!!.logId,
                                        exitTimestamp = System.currentTimeMillis()
                                    )
                                    val res = com.example.trupresence.data.remote.RetrofitClient.apiService.checkOut("Bearer ${session.token}", req)
                                    if (res.isSuccessful) {
                                        android.widget.Toast.makeText(context, "Checked out successfully", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                } catch(e: Exception) {
                                    android.util.Log.e("Dashboard", "Check-out failed", e)
                                } finally {
                                    com.example.trupresence.data.local.TokenStore.clearActiveCheckIn(context)
                                    com.example.trupresence.service.GeofenceManager.unregisterAll(context)
                                    com.example.trupresence.service.HeartbeatScheduler.stop(context)
                                }
                            }
                        }
                    },
                    icon = { Icon(Icons.Default.Logout, contentDescription = "Check Out") },
                    text = { Text("Manual Check-Out", fontWeight = FontWeight.Bold) },
                    containerColor = Color(0xFFE53935),
                    contentColor = Color.White,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            } else {
                ExtendedFloatingActionButton(
                    onClick = {
                    coroutineScope.launch {
                        showGeofencePicker = true
                        isLoadingGeofences = true
                        try {
                            val session = com.example.trupresence.data.local.TokenStore.sessionFlow(context).firstOrNull()
                            if (session != null) {
                                val res = com.example.trupresence.data.remote.RetrofitClient.apiService.listGeofences("Bearer ${session.token}")
                                if (res.isSuccessful) {
                                    geofences = res.body()?.geofences ?: emptyList()
                                }
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("Dashboard", "Error fetching geofences", e)
                        } finally {
                            isLoadingGeofences = false
                        }
                    }
                },
                icon = {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = "Check In")
                },
                text = {
                    Text("Start Check-In", fontWeight = FontWeight.Bold)
                },
                containerColor = Color(0xFF7C83FD),
                contentColor = Color.White,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(vertical = 24.dp)
        ) {
            // ── Header ─────────────────────────────────────────────────────
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "Good Morning,",
                            color = Color.White.copy(alpha = 0.6f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            userName,
                            color = Color.White,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Avatar circle
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF7C83FD)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                initial.toString(),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                        }
                        // Logout button
                        IconButton(onClick = onLogout) {
                            Icon(Icons.Default.Logout, "Logout", tint = Color.White.copy(0.7f))
                        }
                    }
                }
            }

            // ── Today's Status Card ────────────────────────────────────────
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.Transparent)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color(0xFF7C83FD), Color(0xFF5E60CE))
                                )
                            )
                            .padding(20.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Today's Status", color = Color.White.copy(0.7f),
                                style = MaterialTheme.typography.labelMedium)
                            if (activeCheckIn != null) {
                                Text("Checked In", color = Color.White,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text("You are currently checked in.",
                                    color = Color.White.copy(0.8f),
                                    style = MaterialTheme.typography.bodySmall)
                            } else {
                                Text("Not Checked In", color = Color.White,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text("Tap 'Start Check-In' to begin your Zero-Trust verification",
                                    color = Color.White.copy(0.8f),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            // ── Security Badges ────────────────────────────────────────────
            item {
                Text("Security Layers Active",
                    color = Color.White.copy(0.6f),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 4.dp))
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SecurityBadge("GPS", Color(0xFF4CAF50), Modifier.weight(1f))
                    SecurityBadge("Liveness", Color(0xFF2196F3), Modifier.weight(1f))
                    SecurityBadge("NTP", Color(0xFFFF9800), Modifier.weight(1f))
                    SecurityBadge("Device", Color(0xFF9C27B0), Modifier.weight(1f))
                }
            }

            // ── History Section ────────────────────────────────────────────
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent Attendance",
                        color = Color.White.copy(0.6f),
                        style = MaterialTheme.typography.labelLarge)
                        
                    IconButton(
                        onClick = {
                            coroutineScope.launch {
                                isLoadingHistory = true
                                try {
                                    val session = com.example.trupresence.data.local.TokenStore.sessionFlow(context).firstOrNull()
                                    if (session != null) {
                                        val res = com.example.trupresence.data.remote.RetrofitClient.apiService.getLogs(
                                            bearer = "Bearer ${session.token}",
                                            userId = session.userId!!,
                                            limit = 10
                                        )
                                        if (res.isSuccessful) {
                                            history = res.body()?.logs ?: emptyList()
                                        }
                                    }
                                } catch (e: Exception) {
                                    android.util.Log.e("Dashboard", "Error refreshing history", e)
                                } finally {
                                    isLoadingHistory = false
                                }
                            }
                        },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(Icons.Default.Refresh, "Refresh", tint = Color.White.copy(0.6f))
                    }
                }
            }

            if (isLoadingHistory) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = Color(0xFF7C83FD))
                    }
                }
            } else if (history.isEmpty()) {
                item {
                    Text("No attendance logs found.", color = Color.White.copy(0.5f), modifier = Modifier.padding(16.dp))
                }
            } else {
                items(history) { item ->
                    AttendanceHistoryCard(item)
                }
            }

            // Bottom spacer for FAB clearance
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (showGeofencePicker) {
        AlertDialog(
            onDismissRequest = { showGeofencePicker = false },
            title = { Text("Select Location") },
            text = {
                if (isLoadingGeofences) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (geofences.isEmpty()) {
                    Text("No active geofences found.")
                } else {
                    LazyColumn {
                        items(geofences) { gf ->
                            TextButton(
                                onClick = {
                                    showGeofencePicker = false
                                    onStartCheckIn(gf.id)
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            ) {
                                Text(gf.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGeofencePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SecurityBadge(label: String, color: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.15f))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.height(4.dp))
            Text(label, color = color, style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun AttendanceHistoryCard(item: com.example.trupresence.data.remote.AttendanceLog) {
    val (statusColor, statusIcon) = when {
        item.status.startsWith("APPROVED") -> Pair(Color(0xFF4CAF50), Icons.Default.CheckCircle)
        item.status == "REJECTED_TEMPORAL"  -> Pair(Color(0xFFFF9800), Icons.Default.Warning)
        else                                -> Pair(Color(0xFFF44336), Icons.Default.Error)
    }

    val statusLabel = when (item.status) {
        "APPROVED"              -> "Approved"
        "APPROVED_WIFI_FALLBACK"-> "Approved (Wi-Fi)"
        "APPROVED_OFFLINE"      -> "Approved (Offline)"
        "REJECTED_SPATIAL"      -> "Rejected — GPS"
        "REJECTED_TEMPORAL"     -> "Rejected — Clock"
        "REJECTED_BIOMETRIC"    -> "Rejected — Face"
        else                    -> item.status
    }
    
    val (date, timeIn) = formatDateTime(item.verifiedTime)
    val (_, timeOut) = formatDateTime(item.checkOutTime)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.06f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(statusIcon, null, tint = statusColor, modifier = Modifier.size(28.dp))
                Column {
                    Text(date, color = Color.White,
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(item.geofenceName ?: "Unknown Location", color = Color.White.copy(0.5f),
                        style = MaterialTheme.typography.bodySmall)
                    Text(statusLabel, color = statusColor,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(timeIn, color = Color.White,
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                Text(timeOut, color = Color.White.copy(0.5f),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
