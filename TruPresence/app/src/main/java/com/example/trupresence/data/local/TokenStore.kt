package com.example.trupresence.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map

// =============================================================================
// data/local/TokenStore.kt — Session + Active Check-In Persistence
// =============================================================================
// Persists two groups of data:
//
//  A) Session (JWT, user id, name, role)
//     Written on login, cleared on logout.
//
//  B) Active Check-In
//     Written on successful check-in, cleared on check-out.
//     Needed by GeofenceReceiver and HeartbeatWorker which run OUTSIDE
//     the ViewModel context (i.e. after the app is backgrounded).
// =============================================================================

private val Context.dataStore: DataStore<Preferences>
        by preferencesDataStore(name = "trupresence_prefs")

object TokenStore {

    // ── A) Session keys ───────────────────────────────────────────────────────
    private val KEY_TOKEN   = stringPreferencesKey("session_token")
    private val KEY_USER_ID = stringPreferencesKey("user_id")
    private val KEY_NAME    = stringPreferencesKey("user_name")
    private val KEY_ROLE    = stringPreferencesKey("user_role")

    // ── B) Active check-in keys ────────────────────────────────────────────────
    // Stored so GeofenceReceiver / HeartbeatWorker can read them from DataStore
    // without a ViewModel.
    private val KEY_LOG_ID            = stringPreferencesKey("active_log_id")
    private val KEY_GEOFENCE_ID       = stringPreferencesKey("active_geofence_id")
    private val KEY_GEOFENCE_LAT      = doublePreferencesKey("active_geofence_lat")
    private val KEY_GEOFENCE_LON      = doublePreferencesKey("active_geofence_lon")
    private val KEY_GEOFENCE_RADIUS   = intPreferencesKey("active_geofence_radius_m")

    // ════════════════════════════════════════════════════════════════════════════
    // A) Session
    // ════════════════════════════════════════════════════════════════════════════

    suspend fun saveSession(
        context: Context,
        token: String,
        userId: String,
        name: String,
        role: String
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_TOKEN]   = token
            prefs[KEY_USER_ID] = userId
            prefs[KEY_NAME]    = name
            prefs[KEY_ROLE]    = role
        }
    }

    suspend fun clearSession(context: Context) {
        context.dataStore.edit { it.clear() }
    }

    fun tokenFlow(context: Context): Flow<String?> =
        context.dataStore.data.map { it[KEY_TOKEN] }

    fun userIdFlow(context: Context): Flow<String?> =
        context.dataStore.data.map { it[KEY_USER_ID] }

    fun sessionFlow(context: Context): Flow<SessionData> =
        context.dataStore.data.map { prefs ->
            SessionData(
                token  = prefs[KEY_TOKEN],
                userId = prefs[KEY_USER_ID],
                name   = prefs[KEY_NAME],
                role   = prefs[KEY_ROLE]
            )
        }

    // ════════════════════════════════════════════════════════════════════════════
    // B) Active Check-In
    // ════════════════════════════════════════════════════════════════════════════

    /**
     * Persists the result of a successful check-in.
     * [geofenceLat] / [geofenceLon] / [geofenceRadiusMeters] are the centre
     * and radius of the registered Android Geofence for auto check-out.
     */
    suspend fun saveActiveCheckIn(
        context: Context,
        logId: String,
        geofenceId: String,
        geofenceLat: Double,
        geofenceLon: Double,
        geofenceRadiusMeters: Int = 200
    ) {
        context.dataStore.edit { prefs ->
            prefs[KEY_LOG_ID]          = logId
            prefs[KEY_GEOFENCE_ID]     = geofenceId
            prefs[KEY_GEOFENCE_LAT]    = geofenceLat
            prefs[KEY_GEOFENCE_LON]    = geofenceLon
            prefs[KEY_GEOFENCE_RADIUS] = geofenceRadiusMeters
        }
    }

    /** Clears active check-in data — call on check-out. */
    suspend fun clearActiveCheckIn(context: Context) {
        context.dataStore.edit { prefs ->
            prefs.remove(KEY_LOG_ID)
            prefs.remove(KEY_GEOFENCE_ID)
            prefs.remove(KEY_GEOFENCE_LAT)
            prefs.remove(KEY_GEOFENCE_LON)
            prefs.remove(KEY_GEOFENCE_RADIUS)
        }
    }

    /** Returns the persisted active check-in data, or null if none. */
    suspend fun getActiveCheckIn(context: Context): ActiveCheckInData? {
        val prefs = context.dataStore.data.firstOrNull() ?: return null
        val logId = prefs[KEY_LOG_ID] ?: return null
        return ActiveCheckInData(
            logId              = logId,
            geofenceId         = prefs[KEY_GEOFENCE_ID] ?: return null,
            geofenceLat        = prefs[KEY_GEOFENCE_LAT] ?: return null,
            geofenceLon        = prefs[KEY_GEOFENCE_LON] ?: return null,
            geofenceRadiusMeters = prefs[KEY_GEOFENCE_RADIUS] ?: 200
        )
    }

    fun activeCheckInFlow(context: Context): Flow<ActiveCheckInData?> =
        context.dataStore.data.map { prefs ->
            val logId = prefs[KEY_LOG_ID] ?: return@map null
            ActiveCheckInData(
                logId              = logId,
                geofenceId         = prefs[KEY_GEOFENCE_ID] ?: return@map null,
                geofenceLat        = prefs[KEY_GEOFENCE_LAT] ?: return@map null,
                geofenceLon        = prefs[KEY_GEOFENCE_LON] ?: return@map null,
                geofenceRadiusMeters = prefs[KEY_GEOFENCE_RADIUS] ?: 200
            )
        }

    // ════════════════════════════════════════════════════════════════════════════
    // C) Session Expiration Event Bus
    // ════════════════════════════════════════════════════════════════════════════
    private val _sessionExpiredEvent = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionExpiredEvent: kotlinx.coroutines.flow.SharedFlow<Unit> = _sessionExpiredEvent

    fun emitSessionExpired() {
        _sessionExpiredEvent.tryEmit(Unit)
    }
}

// ── Data models ───────────────────────────────────────────────────────────────

data class SessionData(
    val token: String?,
    val userId: String?,
    val name: String?,
    val role: String?
) {
    val isLoggedIn: Boolean get() = !token.isNullOrBlank() && !userId.isNullOrBlank()
}

data class ActiveCheckInData(
    val logId: String,
    val geofenceId: String,
    val geofenceLat: Double,
    val geofenceLon: Double,
    val geofenceRadiusMeters: Int
)
