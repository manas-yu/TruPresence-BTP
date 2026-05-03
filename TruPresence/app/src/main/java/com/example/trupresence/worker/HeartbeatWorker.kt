package com.example.trupresence.worker

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.trupresence.data.local.TokenStore
import com.example.trupresence.data.remote.HeartbeatRequest
import com.example.trupresence.data.remote.RetrofitClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

// =============================================================================
// worker/HeartbeatWorker.kt — Periodic Attendance Heartbeat
// =============================================================================
// Runs every 15 minutes (WorkManager minimum) while the employee is checked in.
// Sends the device's last-known location to POST /api/heartbeat so the backend
// can detect geofence anomalies (e.g. someone leaving the building mid-shift).
//
// Uses suspendCancellableCoroutine to bridge the GMS callback API into a
// coroutine-friendly form without any extra library.
//
// Retry policy: WorkManager retries automatically on network failure via the
// Constraints.setRequiredNetworkType(CONNECTED) set in HeartbeatScheduler.
// =============================================================================

class HeartbeatWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val TAG = "HeartbeatWorker"

    override suspend fun doWork(): Result {
        val ctx = applicationContext

        // ── 1. Read active check-in data ──────────────────────────────────────
        val checkIn = TokenStore.getActiveCheckIn(ctx)
        if (checkIn == null) {
            Log.i(TAG, "No active check-in — heartbeat skipped, stopping worker")
            // Stop the worker if there's nothing to ping for.
            com.example.trupresence.service.HeartbeatScheduler.stop(ctx)
            return Result.success()
        }

        // ── 2. Read session token ─────────────────────────────────────────────
        val session = TokenStore.sessionFlow(ctx).first()
        if (session == null || !session.isLoggedIn) {
            Log.w(TAG, "No active session — heartbeat skipped")
            return Result.failure()
        }

        // ── 3. Get last known location (cached, battery-friendly) ─────────────
        val location = getLastKnownLocation(ctx)
        if (location == null) {
            Log.w(TAG, "Could not get location — retrying next interval")
            return Result.retry()
        }

        // ── 4. POST /api/heartbeat ─────────────────────────────────────────────
        return try {
            val response = RetrofitClient.apiService.sendHeartbeat(
                bearer = "Bearer ${session.token}",
                body = HeartbeatRequest(
                    userId     = session.userId!!,
                    geofenceId = checkIn.geofenceId,
                    latitude   = location.latitude,
                    longitude  = location.longitude
                )
            )

            if (response.isSuccessful) {
                val body = response.body()
                Log.i(TAG, "💓 Heartbeat OK — inside: ${body?.isInside}")
                Result.success()
            } else {
                Log.w(TAG, "Heartbeat rejected: ${response.code()}")
                Result.retry()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Heartbeat network error", e)
            Result.retry()
        }
    }

    // ── Coroutine bridge for FusedLocationClient.lastLocation ────────────────
    private suspend fun getLastKnownLocation(
        ctx: Context
    ): android.location.Location? = suspendCancellableCoroutine { cont ->
        try {
            val client = LocationServices.getFusedLocationProviderClient(ctx)
            client.getLastLocation()
                .addOnSuccessListener { loc -> cont.resume(loc) }
                .addOnFailureListener { cont.resume(null) }
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission missing in worker")
            cont.resume(null)
        }
    }
}
