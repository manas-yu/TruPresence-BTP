package com.example.trupresence.service

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.trupresence.data.local.OfflineQueueStore
import com.example.trupresence.data.local.TokenStore
import kotlinx.coroutines.flow.firstOrNull

class OfflineSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        Log.d("OfflineSyncWorker", "Checking for offline check-ins to sync...")
        val session = TokenStore.sessionFlow(applicationContext).firstOrNull()
        if (session == null || !session.isLoggedIn) {
            return Result.success()
        }

        OfflineQueueStore.syncPending(applicationContext, session.token!!)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val syncRequest = OneTimeWorkRequestBuilder<OfflineSyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "OfflineSyncWork",
                ExistingWorkPolicy.REPLACE,
                syncRequest
            )
        }
    }
}
