package com.example.trupresence.data.remote

import com.example.trupresence.BuildConfig
import com.google.gson.annotations.SerializedName
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

// =============================================================================
// data/remote/ApiService.kt — Retrofit Interface + DTOs
// =============================================================================
// Defines every HTTP endpoint and its request/response data classes.
// Mirrors the backend route map exactly.
// =============================================================================

// ── Request DTOs ─────────────────────────────────────────────────────────────

data class LoginRequest(
    val email: String,
    val password: String
)

data class BindDeviceRequest(
    @SerializedName("user_id") val userId: String,
    @SerializedName("device_public_key") val devicePublicKey: String
)

data class CheckInRequest(
    val token: String,
    @SerializedName("live_image") val liveImage: String? = null
)

data class CheckOutRequest(
    @SerializedName("user_id") val userId: String,
    @SerializedName("log_id") val logId: String,
    @SerializedName("exit_timestamp") val exitTimestamp: Long
)

data class HeartbeatRequest(
    @SerializedName("user_id") val userId: String,
    @SerializedName("geofence_id") val geofenceId: String,
    val latitude: Double,
    val longitude: Double
)

// ── Response DTOs ─────────────────────────────────────────────────────────────

data class LoginResponse(
    val success: Boolean,
    val message: String,
    val token: String?,
    val user: UserDto?
)

data class UserDto(
    @SerializedName("user_id") val userId: String,
    val name: String,
    val role: String
)

data class BindDeviceResponse(
    val success: Boolean,
    val message: String,
    @SerializedName("user_id") val userId: String?,
    @SerializedName("key_preview") val keyPreview: String?
)

data class CheckInResponse(
    val success: Boolean,
    val status: String?,
    val message: String,
    @SerializedName("log_id") val logId: String?,
    @SerializedName("verified_time") val verifiedTime: String?,
    @SerializedName("geofence_name") val geofenceName: String?,
    @SerializedName("location_method") val locationMethod: String?,
    @SerializedName("gates_passed") val gatesPassed: GatesPassedDto?,
    val detail: String?
)

data class GatesPassedDto(
    val cryptographic: Boolean,
    @SerializedName("device_binding") val deviceBinding: Boolean,
    val temporal: Boolean,
    val biometric: Boolean,
    val spatial: Boolean
)

data class CheckOutResponse(
    val success: Boolean,
    val message: String,
    @SerializedName("log_id") val logId: String?,
    @SerializedName("check_in_time") val checkInTime: String?,
    @SerializedName("check_out_time") val checkOutTime: String?,
    @SerializedName("duration_minutes") val durationMinutes: String?
)

data class HeartbeatResponse(
    val success: Boolean,
    @SerializedName("track_id") val trackId: String?,
    @SerializedName("is_inside") val isInside: Boolean,
    val message: String
)

data class AttendanceLog(
    @SerializedName("log_id") val logId: String,
    @SerializedName("user_name") val userName: String?,
    @SerializedName("geofence_name") val geofenceName: String?,
    val status: String,
    @SerializedName("verified_time") val verifiedTime: String,
    @SerializedName("check_out_time") val checkOutTime: String?,
    @SerializedName("duration_minutes") val durationMinutes: String?,
    @SerializedName("rejection_reason") val rejectionReason: String?
)

data class LogsResponse(
    val success: Boolean,
    val count: Int,
    val logs: List<AttendanceLog>
)

// ── Geofence list (GET /api/geofences) ────────────────────────────────────────

data class GeofenceDto(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    @SerializedName("radius_meters") val radiusMeters: Int,
    @SerializedName("is_active") val isActive: Boolean
)

data class GeofenceListResponse(
    val success: Boolean,
    val count: Int,
    val geofences: List<GeofenceDto>
)

// ── Retrofit Interface ─────────────────────────────────────────────────────────

interface ApiService {

    @POST("auth/login")
    suspend fun login(@Body body: LoginRequest): Response<LoginResponse>

    @POST("auth/bind-device")
    suspend fun bindDevice(
        @Header("Authorization") bearer: String,
        @Body body: BindDeviceRequest
    ): Response<BindDeviceResponse>

    @POST("check-in")
    suspend fun checkIn(
        @Header("Authorization") bearer: String,
        @Body body: CheckInRequest
    ): Response<CheckInResponse>

    @POST("check-out")
    suspend fun checkOut(
        @Header("Authorization") bearer: String,
        @Body body: CheckOutRequest
    ): Response<CheckOutResponse>

    @POST("heartbeat")
    suspend fun heartbeat(
        @Header("Authorization") bearer: String,
        @Body body: HeartbeatRequest
    ): Response<HeartbeatResponse>

    @GET("logs")
    suspend fun getLogs(
        @Header("Authorization") bearer: String,
        @Query("user_id") userId: String,
        @Query("limit") limit: Int = 10
    ): Response<LogsResponse>

    /** Alias used by HeartbeatWorker — same endpoint as heartbeat(). */
    @POST("heartbeat")
    suspend fun sendHeartbeat(
        @Header("Authorization") bearer: String,
        @Body body: HeartbeatRequest
    ): Response<HeartbeatResponse>

    @GET("geofences")
    suspend fun listGeofences(
        @Header("Authorization") bearer: String,
        @Query("active_only") activeOnly: Boolean = true
    ): Response<GeofenceListResponse>
}

// ── Singleton Retrofit Instance ───────────────────────────────────────────────

object RetrofitClient {

    /**
     * HttpLoggingInterceptor — logs full request/response bodies.
     *
     * IMPORTANT: BODY level logging prints Authorization headers and JSON
     * payloads to Logcat. Scoped to DEBUG builds only so sensitive tokens
     * are never visible in production logs.
     *
     * Debug  → Level.BODY   (full headers + body)
     * Release → Level.NONE  (completely silent)
     */
    private val loggingInterceptor = HttpLoggingInterceptor(
        // Custom logger tags output as [HTTP] for easy filtering in Logcat.
        HttpLoggingInterceptor.Logger { message ->
            android.util.Log.d("[HTTP]", message)
        }
    ).apply {
        level = if (BuildConfig.DEBUG)
            HttpLoggingInterceptor.Level.BODY
        else
            HttpLoggingInterceptor.Level.NONE
    }

    private val authInterceptor = okhttp3.Interceptor { chain ->
        val request = chain.request()
        val response = chain.proceed(request)
        if (response.code == 401) {
            com.example.trupresence.data.local.TokenStore.emitSessionExpired()
        }
        response
    }

    private val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(loggingInterceptor)
        .addInterceptor(authInterceptor)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    val apiService: ApiService by lazy {
        Retrofit.Builder()
            .baseUrl(BuildConfig.BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ApiService::class.java)
    }
}
