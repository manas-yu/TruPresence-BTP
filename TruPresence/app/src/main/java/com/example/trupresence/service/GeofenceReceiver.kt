package com.example.trupresence.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.trupresence.data.local.TokenStore
import com.example.trupresence.data.remote.CheckOutRequest
import com.example.trupresence.data.remote.RetrofitClient
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.Geofence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.firstOrNull

// =============================================================================
// service/GeofenceReceiver.kt — Auto Check-Out on Geofence EXIT
// =============================================================================
// Registered in AndroidManifest.xml as a BroadcastReceiver.
// The Android OS fires this when the user's device crosses the EXIT boundary
// of a registered geofence — even if the app is fully killed.
//
// On EXIT:
//   1. Read active log_id and session token from DataStore.
//   2. POST /api/check-out to the backend.
//   3. Stop the HeartbeatWorker.
//   4. Clear active check-in data and unregister the geofence.
//
// Uses goAsync() to keep the receiver alive during the async API call.
// =============================================================================

class GeofenceReceiver : BroadcastReceiver() {

    private val TAG = "GeofenceReceiver"

    // Supervisor scope so a single failure doesn't cancel other coroutines.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        val geofencingEvent = GeofencingEvent.fromIntent(intent) ?: return

        if (geofencingEvent.hasError()) {
            Log.e(TAG, "Geofencing error code: ${geofencingEvent.errorCode}")
            return
        }

        // Only react to EXIT transitions.
        if (geofencingEvent.geofenceTransition != Geofence.GEOFENCE_TRANSITION_EXIT) return

        val triggeringIds = geofencingEvent.triggeringGeofences
            ?.mapNotNull { it.requestId } ?: return

        Log.i(TAG, "EXIT event for geofences: $triggeringIds")

        // Keep receiver alive during async work.
        val pendingResult = goAsync()

        scope.launch {
            try {
                handleExit(context, triggeringIds)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleExit(context: Context, logIds: List<String>) {
        val session  = TokenStore.sessionFlow(context).firstOrNull()
        val checkIn  = TokenStore.getActiveCheckIn(context)

        if (session == null || !session.isLoggedIn || checkIn == null) {
            Log.w(TAG, "No active session or check-in — skipping auto checkout")
            return
        }

        // Verify the triggering geofence matches our active log.
        if (checkIn.logId !in logIds) {
            Log.w(TAG, "Geofence exit for unknown log — ignoring")
            return
        }

        Log.i(TAG, "Auto check-out triggered for log ${checkIn.logId}")

        try {
            val response = RetrofitClient.apiService.checkOut(
                bearer = "Bearer ${session.token}",
                body = CheckOutRequest(
                    userId         = session.userId!!,
                    logId          = checkIn.logId,
                    exitTimestamp  = System.currentTimeMillis()
                )
            )

            if (response.isSuccessful) {
                Log.i(TAG, "✅ Auto check-out successful: ${response.body()?.durationMinutes}min")
            } else {
                Log.w(TAG, "Auto check-out rejected: ${response.code()} ${response.message()}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Auto check-out network error", e)
        } finally {
            // Always clean up regardless of API success.
            TokenStore.clearActiveCheckIn(context)
            HeartbeatScheduler.stop(context)
            GeofenceManager.unregisterAll(context)
        }
    }
}
