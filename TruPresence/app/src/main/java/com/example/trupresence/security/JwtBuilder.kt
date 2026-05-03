package com.example.trupresence.security

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// =============================================================================
// security/JwtBuilder.kt — Client-Side JWT Signer (HS256)
// =============================================================================
// Builds and signs the check-in payload JWT that the backend expects in
// POST /api/check-in as the `token` field.
//
// The JWT is HMAC-SHA256 signed using the CHECKIN_JWT_SECRET shared with the
// backend. This is the Gate 1 (Cryptographic) envelope.
//
// Inside the JWT, `device_signature` is the RSA signature (Gate 2) produced
// by SecurityManager.signPayload() using the hardware-backed private key.
//
// NOTE: In a production app the CHECKIN_JWT_SECRET must be kept off the device.
//       Consider using a certificate-pinned mutual-TLS channel instead of a
//       shared secret. For Phase 1 this shared-secret approach is acceptable.
// =============================================================================

data class CheckInPayload(
    @SerializedName("user_id")         val userId: String,
    @SerializedName("geofence_id")     val geofenceId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double,
    @SerializedName("ntp_timestamp")   val ntpTimestamp: Long,
    @SerializedName("liveness_passed") val livenessPassed: Boolean,
    val bssids: List<String>,
    @SerializedName("is_offline_sync") val isOfflineSync: Boolean,
    @SerializedName("device_signature") val deviceSignature: String?
)

object JwtBuilder {

    private val gson = Gson()

    /**
     * Builds a signed HS256 JWT from the given check-in payload.
     *
     * @param payload   The check-in data model.
     * @param secret    The CHECKIN_JWT_SECRET (must match the backend).
     * @param expirySeconds  Token validity window. Default: 30 seconds.
     * @return          A compact JWT string: "header.payload.signature"
     */
    fun buildCheckInJwt(
        payload: CheckInPayload,
        secret: String,
        expirySeconds: Int = 30
    ): String {
        val nowSec = System.currentTimeMillis() / 1000L

        // Build the full payload map including standard JWT claims.
        val fullPayload = mapOf(
            "user_id"          to payload.userId,
            "geofence_id"      to payload.geofenceId,
            "latitude"         to payload.latitude,
            "longitude"        to payload.longitude,
            "accuracy"         to payload.accuracy,
            "ntp_timestamp"    to payload.ntpTimestamp,
            "liveness_passed"  to payload.livenessPassed,
            "bssids"           to payload.bssids,
            "is_offline_sync"  to payload.isOfflineSync,
            "device_signature" to payload.deviceSignature,
            "iat"              to nowSec,
            "exp"              to (nowSec + expirySeconds)
        )

        val header  = base64Url(gson.toJson(mapOf("alg" to "HS256", "typ" to "JWT")))
        val body    = base64Url(gson.toJson(fullPayload))
        val signingInput = "$header.$body"
        val signature = hmacSha256(signingInput, secret)

        return "$signingInput.$signature"
    }

    /**
     * Builds the canonical string the device signs with its hardware key.
     * MUST match the backend's `buildCanonicalString()` function exactly.
     *
     * Format: "{user_id}|{geofence_id}|{latitude}|{longitude}|{ntp_timestamp}"
     */
    fun buildCanonical(
        userId: String,
        geofenceId: String,
        latitude: Double,
        longitude: Double,
        ntpTimestamp: Long
    ): String = "$userId|$geofenceId|$latitude|$longitude|$ntpTimestamp"

    // ── Private Helpers ────────────────────────────────────────────────────

    private fun base64Url(input: String): String =
        Base64.encodeToString(input.toByteArray(Charsets.UTF_8), Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)

    private fun hmacSha256(data: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val hash = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(hash, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    }
}
