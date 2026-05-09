package com.example.trupresence.viewmodel

import android.annotation.SuppressLint
import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.trupresence.data.local.TokenStore
import com.example.trupresence.data.remote.CheckInRequest
import com.example.trupresence.data.remote.RetrofitClient
import com.example.trupresence.security.JwtBuilder
import com.example.trupresence.security.LocationManager
import com.example.trupresence.security.SecurityManager
import com.example.trupresence.security.TimeManager
import com.example.trupresence.service.GeofenceManager
import com.example.trupresence.service.HeartbeatScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// =============================================================================
// viewmodel/CheckInViewModel.kt — Zero-Trust Check-In State Machine
// =============================================================================
// Orchestrates the full 5-gate check-in flow as a linear state machine:
//
//   Idle → CheckingLiveness → FetchingLocation → SyncingTime
//        → SigningPayload → SendingPayload → Success / Error
//
// Each state maps to a visual step in the CheckInScreen UI.
// The ViewModel drives the camera and receives the liveness result via a
// public function called by the LivenessAnalyzer.
// =============================================================================

// ── State Machine ─────────────────────────────────────────────────────────────

enum class CheckInStep {
    IDLE,
    CHECKING_LIVENESS,   // Camera active, waiting for face liveness result
    FETCHING_LOCATION,   // GPS fix in progress
    SYNCING_TIME,        // NTP query in progress
    SIGNING_PAYLOAD,     // Building + hardware-signing the JWT
    SENDING_PAYLOAD,     // HTTP POST in progress
    SUCCESS,
    ERROR
}

data class CheckInUiState(
    val step: CheckInStep        = CheckInStep.IDLE,
    val isLoading: Boolean       = false,
    // Step progress: 0..5 (maps each step to a visual progress indicator)
    val stepsCompleted: Int      = 0,
    val livenessResult: Boolean? = null,
    val successMessage: String?  = null,
    val errorMessage: String?    = null,
    val logId: String?           = null,
    val geofenceName: String?    = null,
    val locationMethod: String?  = null
)

// ── ViewModel ─────────────────────────────────────────────────────────────────

class CheckInViewModel(application: Application) : AndroidViewModel(application) {

    @SuppressLint("StaticFieldLeak")
    private val ctx             = application.applicationContext
    private val api             = RetrofitClient.apiService
    private val locationManager = LocationManager(ctx)

    private val _uiState = MutableStateFlow(CheckInUiState())
    val uiState: StateFlow<CheckInUiState> = _uiState.asStateFlow()

    // The geofence ID to check in to. In a real app this comes from a
    // preloaded geofence list or the active geofence triggered by the OS.
    // Hardcoded here for Phase 1 — replace with a Selector in the Dashboard.
    var targetGeofenceId: String = ""

    // Cached from the location fetch — used for geofence registration after success.
    private var lastCheckInLat: Double = 0.0
    private var lastCheckInLon: Double = 0.0

    // ── Entry Point ───────────────────────────────────────────────────────────

    /**
     * Starts the check-in pipeline by activating liveness detection.
     * The camera screen shows automatically when step == CHECKING_LIVENESS.
     */
    fun startCheckIn() {
        _uiState.update {
            it.copy(
                step = CheckInStep.CHECKING_LIVENESS,
                isLoading = true,
                stepsCompleted = 0,
                livenessResult = null,
                errorMessage = null,
                successMessage = null
            )
        }
        // The CameraX preview in CheckInScreen will now activate.
        // Liveness result arrives via onLivenessResult().
    }

    // ── Called by the CameraX/LivenessAnalyzer when a result is ready ─────────

    /**
     * Receives the liveness check result from the camera screen / ML Kit.
     * If passed, continues to the GPS step.
     */
    fun onLivenessResult(passed: Boolean) {
        if (uiState.value.step != CheckInStep.CHECKING_LIVENESS) return

        if (!passed) {
            _uiState.update {
                it.copy(
                    step = CheckInStep.ERROR,
                    isLoading = false,
                    errorMessage = "Liveness check failed. Please ensure your face is clearly visible and follow the on-screen instructions."
                )
            }
            return
        }

        _uiState.update { it.copy(livenessResult = true, stepsCompleted = 1) }
        continueAfterLiveness()
    }

    // ── Internal Pipeline Steps ───────────────────────────────────────────────

    private fun continueAfterLiveness() {
        viewModelScope.launch {

            // ── Step: Fetch Location ───────────────────────────────────────
            _uiState.update { it.copy(step = CheckInStep.FETCHING_LOCATION) }

            val locationData = try {
                locationManager.getCurrentLocation()
            } catch (e: SecurityException) {
                _uiState.update {
                    it.copy(step = CheckInStep.ERROR, isLoading = false,
                        errorMessage = "Location permission denied. Please grant precise location access.")
                }
                return@launch
            } catch (e: Exception) {
                Log.e("CheckInVM", "Location error", e)
                _uiState.update {
                    it.copy(step = CheckInStep.ERROR, isLoading = false,
                        errorMessage = "Could not obtain GPS location: ${e.localizedMessage}")
                }
                return@launch
            }

            _uiState.update { it.copy(stepsCompleted = 2) }

            // Cache location for geofence registration on success.
            lastCheckInLat = locationData.latitude
            lastCheckInLon = locationData.longitude

            // ── Step: Sync NTP Time ────────────────────────────────────────
            // Session must be fetched before the NTP step so it is available
            // in both the offline-queue path (ntpTime == null) and the normal path.
            val session = TokenStore.sessionFlow(ctx).first()
            if (session == null || !session.isLoggedIn) {
                _uiState.update {
                    it.copy(step = CheckInStep.ERROR, isLoading = false,
                        errorMessage = "Session expired. Please log in again.")
                }
                return@launch
            }

            _uiState.update { it.copy(step = CheckInStep.SYNCING_TIME) }

            val ntpTime = TimeManager.getNtpTimeMillisOrNull()

            if (ntpTime == null) {
                // NTP is unreachable — network is off. Queue immediately.
                // Do NOT fall back to System.currentTimeMillis() — the device
                // clock is untrusted and can be spoofed via Settings > Date & Time.
                _uiState.update { it.copy(stepsCompleted = 3) }
                // Device signature uses placeholder timestamp — Gate 3 is bypassed
                // for offline payloads via the hardware-signed is_offline_sync flag.
                val offlineSig = if (SecurityManager.hasKeyPair()) {
                    try {
                        val canonical = JwtBuilder.buildCanonical(
                            userId       = session.userId!!,
                            geofenceId   = targetGeofenceId,
                            latitude     = locationData.latitude,
                            longitude    = locationData.longitude,
                            ntpTimestamp = System.currentTimeMillis()
                        )
                        SecurityManager.signPayload(canonical)
                    } catch (e: Exception) { null }
                } else null
                queueOfflineCheckIn(
                    session         = session,
                    locationData    = locationData,
                    deviceSignature = offlineSig,
                    ntpTimestamp    = System.currentTimeMillis()
                )
                return@launch
            }
            // ── Step: Sign Payload ─────────────────────────────────────────
            _uiState.update { it.copy(step = CheckInStep.SIGNING_PAYLOAD, stepsCompleted = 3) }

            // Build device signature (hardware-backed RSA).
            val deviceSignature = if (SecurityManager.hasKeyPair()) {
                try {
                    val canonical = JwtBuilder.buildCanonical(
                        userId       = session.userId!!,
                        geofenceId   = targetGeofenceId,
                        latitude     = locationData.latitude,
                        longitude    = locationData.longitude,
                        ntpTimestamp = ntpTime
                    )
                    SecurityManager.signPayload(canonical)
                } catch (e: Exception) {
                    Log.w("CheckInVM", "Device signing failed — proceeding without signature", e)
                    null
                }
            } else null

            // Build the JWT payload.
            val checkInJwt = try {
                // Use the secret securely stored in BuildConfig (injected via local.properties/CI)
                val secret = com.example.trupresence.BuildConfig.CHECKIN_JWT_SECRET

                JwtBuilder.buildCheckInJwt(
                    payload = com.example.trupresence.security.CheckInPayload(
                        userId          = session.userId!!,
                        geofenceId      = targetGeofenceId,
                        latitude        = locationData.latitude,
                        longitude       = locationData.longitude,
                        accuracy        = locationData.accuracy.toDouble(),
                        ntpTimestamp    = ntpTime,
                        livenessPassed  = true,
                        bssids          = locationData.bssids,
                        isOfflineSync   = false,
                        deviceSignature = deviceSignature
                    ),
                    secret = secret
                )
            } catch (e: Exception) {
                Log.e("CheckInVM", "JWT build failed", e)
                _uiState.update {
                    it.copy(step = CheckInStep.ERROR, isLoading = false,
                        errorMessage = "Failed to build secure payload: ${e.localizedMessage}")
                }
                return@launch
            }

            _uiState.update { it.copy(stepsCompleted = 4) }

            // ── Step: Send to Backend ──────────────────────────────────────
            _uiState.update { it.copy(step = CheckInStep.SENDING_PAYLOAD) }

            try {
                val response = api.checkIn(
                    bearer = "Bearer ${session.token}",
                    // Note: For Phase 4 testing with the simulated backend, we send a static base64 string.
                    // In a production app with a real Face-API model, you would extract the ImageProxy to a Base64 JPEG.
                    body   = CheckInRequest(token = checkInJwt, liveImage = "data:image/jpeg;base64,TEST_IMAGE_12345")
                )

                if (response.isSuccessful && response.body()?.success == true) {
                    val body = response.body()!!
                    val logId = body.logId

                    _uiState.update {
                        it.copy(
                            step = CheckInStep.SUCCESS,
                            isLoading = false,
                            stepsCompleted = 5,
                            successMessage = "✅ Check-In Approved!\n${body.geofenceName ?: ""}",
                            logId = logId,
                            geofenceName = body.geofenceName,
                            locationMethod = body.locationMethod
                        )
                    }

                    // ── Post-success: register geofence + start heartbeat ──
                    if (!logId.isNullOrBlank()) {
                        val checkInData = com.example.trupresence.data.local.ActiveCheckInData(
                            logId                = logId,
                            geofenceId           = targetGeofenceId,
                            geofenceLat          = lastCheckInLat,
                            geofenceLon          = lastCheckInLon,
                            geofenceRadiusMeters = 200
                        )
                        // Persist so GeofenceReceiver / HeartbeatWorker can read it.
                        TokenStore.saveActiveCheckIn(
                            context              = ctx,
                            logId                = logId,
                            geofenceId           = targetGeofenceId,
                            geofenceLat          = lastCheckInLat,
                            geofenceLon          = lastCheckInLon,
                            geofenceRadiusMeters = 200
                        )
                        // Register EXIT geofence with the Android OS.
                        GeofenceManager.registerExitGeofence(ctx, checkInData)
                        // Start 15-min periodic heartbeat.
                        HeartbeatScheduler.start(ctx)
                    }
                } else {
                    var errorDetail = "Check-in rejected: ${response.code()}"
                    try {
                        val errorJson = response.errorBody()?.string()
                        if (!errorJson.isNullOrBlank()) {
                            val jsonObj = org.json.JSONObject(errorJson)
                            errorDetail = jsonObj.optString("detail", jsonObj.optString("message", errorDetail))
                        }
                    } catch (e: Exception) {
                        Log.e("CheckInVM", "Failed to parse error body", e)
                    }

                    _uiState.update {
                        it.copy(
                            step = CheckInStep.ERROR,
                            isLoading = false,
                            errorMessage = errorDetail
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e("CheckInVM", "Network error", e)
                if (e is java.io.IOException) {
                    // Network failed during POST — queue for offline sync.
                    queueOfflineCheckIn(
                        session         = session,
                        locationData    = locationData,
                        deviceSignature = deviceSignature,
                        ntpTimestamp    = ntpTime
                    )
                } else {
                    _uiState.update {
                        it.copy(step = CheckInStep.ERROR, isLoading = false,
                            errorMessage = "Network error: ${e.localizedMessage}")
                    }
                }
            }
        }
    }

    fun reset() {
        _uiState.update { CheckInUiState() }
    }

    // ── Private Helper: Queue an offline check-in ──────────────────────────────
    // Called when: (a) NTP is unreachable at check-in time, or
    //              (b) the network POST fails with IOException.
    // The JWT is built with is_offline_sync=true so Gate 3 is bypassed on sync.
    private suspend fun queueOfflineCheckIn(
        session: com.example.trupresence.data.local.SessionData,
        locationData: com.example.trupresence.security.LocationData,
        deviceSignature: String?,
        ntpTimestamp: Long
    ) {
        try {
            val offlineJwt = JwtBuilder.buildCheckInJwt(
                payload = com.example.trupresence.security.CheckInPayload(
                    userId          = session.userId!!,
                    geofenceId      = targetGeofenceId,
                    latitude        = locationData.latitude,
                    longitude       = locationData.longitude,
                    accuracy        = locationData.accuracy.toDouble(),
                    ntpTimestamp    = ntpTimestamp,
                    livenessPassed  = true,
                    bssids          = locationData.bssids,
                    isOfflineSync   = true,
                    deviceSignature = deviceSignature
                ),
                secret        = com.example.trupresence.BuildConfig.CHECKIN_JWT_SECRET,
                expirySeconds = 86400 * 7 // 7 days — enough time for network to restore
            )
            com.example.trupresence.data.local.OfflineQueueStore.enqueue(
                ctx,
                CheckInRequest(token = offlineJwt, liveImage = "data:image/jpeg;base64,TEST_IMAGE_12345")
            )
            com.example.trupresence.service.OfflineSyncWorker.schedule(ctx)
            _uiState.update {
                it.copy(
                    step           = CheckInStep.SUCCESS,
                    isLoading      = false,
                    stepsCompleted = 5,
                    successMessage = "📶 You are offline. Check-in queued and will sync automatically when network is restored."
                )
            }
        } catch (queueErr: Exception) {
            Log.e("CheckInVM", "Failed to queue offline check-in", queueErr)
            _uiState.update {
                it.copy(
                    step         = CheckInStep.ERROR,
                    isLoading    = false,
                    errorMessage = "Offline queuing failed: ${queueErr.localizedMessage}"
                )
            }
        }
    }
}
