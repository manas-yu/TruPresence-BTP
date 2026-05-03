package com.example.trupresence.service

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.trupresence.worker.HeartbeatWorker
import java.util.concurrent.TimeUnit

// =============================================================================
// service/HeartbeatScheduler.kt — WorkManager Heartbeat Lifecycle
// =============================================================================
// Starts / stops the periodic HeartbeatWorker. Called from CheckInViewModel
// after a successful check-in (start) and from GeofenceReceiver or a manual
// check-out (stop).
//
// WorkManager minimum periodic interval is 15 minutes (OS enforced).
// =============================================================================

object HeartbeatScheduler {

    private const val TAG         = "HeartbeatScheduler"
    private const val WORK_NAME   = "TruPresence_Heartbeat"
    private const val INTERVAL_MIN = 15L   // Minimum WorkManager periodic interval

    /**
     * Enqueues a unique periodic heartbeat task that survives app restarts.
     * Uses KEEP policy — does nothing if already running.
     *
     * Constraints: requires network connectivity so the worker doesn't run
     * needlessly when offline.
     */
    fun start(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<HeartbeatWorker>(
            INTERVAL_MIN, TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,   // Don't restart if already scheduled
            request
        )

        Log.i(TAG, "Heartbeat worker started (every ${INTERVAL_MIN}min)")
    }

    /**
     * Cancels the periodic heartbeat task.
     * Safe to call even if the worker isn't running.
     */
    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        Log.i(TAG, "Heartbeat worker stopped")
    }
}
