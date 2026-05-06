package com.example.trupresence.data.local

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.trupresence.data.remote.CheckInRequest
import com.example.trupresence.data.remote.RetrofitClient
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map

private val Context.offlineDataStore: DataStore<Preferences> by preferencesDataStore(name = "offline_queue")

object OfflineQueueStore {
    private val QUEUE_KEY = stringPreferencesKey("check_in_queue")
    private val gson = Gson()

    suspend fun enqueue(context: Context, request: CheckInRequest) {
        context.offlineDataStore.edit { prefs ->
            val jsonStr = prefs[QUEUE_KEY] ?: "[]"
            val type = object : TypeToken<MutableList<CheckInRequest>>() {}.type
            val list: MutableList<CheckInRequest> = try {
                gson.fromJson(jsonStr, type)
            } catch (e: Exception) {
                mutableListOf()
            }
            list.add(request)
            prefs[QUEUE_KEY] = gson.toJson(list)
            Log.d("OfflineQueue", "Queued check-in. Total: ${list.size}")
        }
    }

    suspend fun syncPending(context: Context, token: String) {
        val prefs = context.offlineDataStore.data.firstOrNull() ?: return
        val jsonStr = prefs[QUEUE_KEY] ?: return
        if (jsonStr == "[]") return

        val type = object : TypeToken<MutableList<CheckInRequest>>() {}.type
        val list: MutableList<CheckInRequest> = try {
            gson.fromJson(jsonStr, type)
        } catch (e: Exception) {
            return
        }

        val remaining = mutableListOf<CheckInRequest>()
        for (request in list) {
            try {
                // IMPORTANT: The backend expects is_offline_sync to be true in the JWT payload.
                // Since the JWT is already signed with is_offline_sync=true/false at creation,
                // we assume it was created with offline intent, or the backend accepts it.
                val response = RetrofitClient.apiService.checkIn("Bearer $token", request)
                if (response.isSuccessful && response.body()?.success == true) {
                    val logId = response.body()?.logId
                    if (logId != null) {
                        try {
                            val jwtParts = request.token.split(".")
                            if (jwtParts.size == 3) {
                                val payloadJson = String(android.util.Base64.decode(jwtParts[1], android.util.Base64.DEFAULT))
                                val payloadObj = org.json.JSONObject(payloadJson)
                                val geofenceId = payloadObj.optString("geofence_id", "")
                                val lat = payloadObj.optDouble("latitude", 0.0)
                                val lon = payloadObj.optDouble("longitude", 0.0)
                                
                                com.example.trupresence.data.local.TokenStore.saveActiveCheckIn(
                                    context = context,
                                    logId = logId,
                                    geofenceId = geofenceId,
                                    geofenceLat = lat,
                                    geofenceLon = lon,
                                    geofenceRadiusMeters = 200
                                )
                                val checkInData = com.example.trupresence.data.local.ActiveCheckInData(logId, geofenceId, lat, lon, 200)
                                com.example.trupresence.service.GeofenceManager.registerExitGeofence(context, checkInData)
                                com.example.trupresence.service.HeartbeatScheduler.start(context)
                            }
                        } catch (e: Exception) {
                            Log.e("OfflineQueue", "Failed to parse JWT for active check-in", e)
                        }
                    }
                    Log.d("OfflineQueue", "Successfully synced offline check-in")
                } else {
                    Log.e("OfflineQueue", "Server rejected offline sync: ${response.code()}")
                    // If it's a 401 (Session Expired) or a 5xx (Server Error), KEEP it in the queue.
                    // Only discard on 400 or 403 (Permanent payload rejection).
                    if (response.code() == 401 || response.code() >= 500) {
                        remaining.add(request)
                    }
                }
            } catch (e: Exception) {
                Log.e("OfflineQueue", "Sync failed, keeping in queue: ${e.message}")
                remaining.add(request)
            }
        }

        context.offlineDataStore.edit { editPrefs ->
            editPrefs[QUEUE_KEY] = gson.toJson(remaining)
        }
    }
}
