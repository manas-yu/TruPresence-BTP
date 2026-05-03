package com.example.trupresence.security

import android.content.Context
import android.location.Location
import android.net.wifi.WifiManager
import android.os.Looper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// =============================================================================
// security/LocationManager.kt — GPS + Wi-Fi BSSID Provider
// =============================================================================
// Provides a single-shot location fix (for check-in) and a BSSID scan of
// nearby Wi-Fi access points (for indoor fallback per Phase 2 requirements).
//
// Uses FusedLocationProviderClient for best accuracy with power efficiency.
// =============================================================================

data class LocationData(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float,           // Horizontal accuracy in metres
    val bssids: List<String>       // Visible Wi-Fi MAC addresses
)

class LocationManager(private val context: Context) {

    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)

    /**
     * Requests a single high-accuracy location fix.
     * Suspends until the first valid location arrives (or throws on error).
     *
     * Must be called only after ACCESS_FINE_LOCATION permission is granted.
     */
    @Throws(SecurityException::class)
    suspend fun getCurrentLocation(): LocationData =
        suspendCancellableCoroutine { continuation ->
            val locationRequest = LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY,
                /* intervalMillis = */ 1_000L
            )
                .setMaxUpdates(1)
                .setWaitForAccurateLocation(true)
                .build()

            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    fusedClient.removeLocationUpdates(this)
                    val location: Location = result.lastLocation
                        ?: run {
                            continuation.resumeWithException(
                                IllegalStateException("Location result was null.")
                            )
                            return
                        }

                    val bssids = scanBssids()
                    continuation.resume(
                        LocationData(
                            latitude  = location.latitude,
                            longitude = location.longitude,
                            accuracy  = location.accuracy,
                            bssids    = bssids
                        )
                    )
                }
            }

            fusedClient.requestLocationUpdates(
                locationRequest,
                callback,
                Looper.getMainLooper()
            ).addOnFailureListener { e ->
                continuation.resumeWithException(e)
            }

            continuation.invokeOnCancellation {
                fusedClient.removeLocationUpdates(callback)
            }
        }

    /**
     * Scans and returns a list of BSSID (MAC address) strings from all
     * Wi-Fi access points currently visible to the device.
     *
     * Returns an empty list if Wi-Fi is off or scanning is not available.
     */
    @Suppress("DEPRECATION")   // WifiManager.scanResults is the standard API here
    fun scanBssids(): List<String> {
        return try {
            val wifiManager = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager

            if (!wifiManager.isWifiEnabled) return emptyList()

            // startScan() is deprecated in API 28 but remains functional.
            // Android 9+ throttles scan results — existing cached results are fine for our use.
            wifiManager.scanResults.mapNotNull { it.BSSID?.uppercase() }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
