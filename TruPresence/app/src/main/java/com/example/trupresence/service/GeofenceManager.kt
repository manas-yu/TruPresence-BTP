package com.example.trupresence.service

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.trupresence.data.local.ActiveCheckInData
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices

// =============================================================================
// service/GeofenceManager.kt — Android Geofencing API Registration
// =============================================================================
// After a successful check-in, this registers a circular EXIT geofence with
// the Android OS. When the user physically walks out of the boundary, the OS
// fires GeofenceReceiver which triggers an automatic check-out API call.
//
// Why use the Android Geofence API instead of polling?
//   • OS-managed → battery efficient (uses low-power cell/Wi-Fi positioning)
//   • Works even when the app is completely killed in the background
//   • Survives device restarts (re-register on boot if needed)
//
// Permissions required:
//   ACCESS_FINE_LOCATION (foreground, already granted for check-in)
//   ACCESS_BACKGROUND_LOCATION (API 29+, for exit events while app is backgrounded)
// =============================================================================

object GeofenceManager {

    private const val TAG              = "GeofenceManager"
    private const val GEOFENCE_EXPIRY  = 12 * 60 * 60 * 1000L  // 12 hours in ms
    private const val REQUEST_CODE     = 1001

    // ── Register EXIT geofence ────────────────────────────────────────────────

    /**
     * Registers a single EXIT-trigger geofence centred on the check-in location.
     * The GeofenceReceiver fires when the user leaves this circle.
     *
     * @param data  Active check-in data (log_id, geofence centre, radius).
     */
    fun registerExitGeofence(context: Context, data: ActiveCheckInData) {
        if (!hasLocationPermission(context)) {
            Log.w(TAG, "Missing location permission — geofence not registered")
            return
        }

        val client = LocationServices.getGeofencingClient(context)

        val geofence = Geofence.Builder()
            .setRequestId(data.logId)                              // Unique per check-in log
            .setCircularRegion(
                data.geofenceLat,
                data.geofenceLon,
                data.geofenceRadiusMeters.toFloat()
            )
            .setExpirationDuration(GEOFENCE_EXPIRY)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT) // Only EXIT events
            .setLoiteringDelay(60_000)                             // Dwell 60s before EXIT fires
            .build()

        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_DWELL) // Don't fire if already outside
            .addGeofence(geofence)
            .build()

        client.addGeofences(request, buildPendingIntent(context))
            .addOnSuccessListener {
                Log.i(TAG, "EXIT geofence registered for log ${data.logId} " +
                        "(radius: ${data.geofenceRadiusMeters}m)")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to register geofence: ${e.message}")
            }
    }

    // ── Unregister (called on manual check-out or after auto check-out) ───────

    /**
     * Removes all registered geofences for this app.
     * Called after checkout to prevent stale exit events.
     */
    fun unregisterAll(context: Context) {
        LocationServices.getGeofencingClient(context)
            .removeGeofences(buildPendingIntent(context))
            .addOnSuccessListener { Log.i(TAG, "All geofences removed") }
            .addOnFailureListener { Log.w(TAG, "Failed to remove geofences: ${it.message}") }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun buildPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, GeofenceReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    private fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
}
