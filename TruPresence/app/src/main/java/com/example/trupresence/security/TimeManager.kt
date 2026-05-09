package com.example.trupresence.security

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer

// =============================================================================
// security/TimeManager.kt — NTP Secure Time Source
// =============================================================================
// Fetches the current time from a pool of NTP servers to prevent Time-Travel
// attacks where the device clock is manually set to a future/past time.
//
// The backend's Gate 3 (Temporal Validation) compares the returned timestamp
// against its own server time — any deviation > 10s is rejected.
//
// Falls back to System.currentTimeMillis() if the NTP fetch fails (e.g. offline).
// In offline mode (is_offline_sync = true) the device_signature proves integrity.
// =============================================================================

object TimeManager {

    private val NTP_SERVERS = listOf(
        "pool.ntp.org",
        "time.google.com",
        "time.cloudflare.com"
    )

    private const val NTP_PORT           = 123
    private const val NTP_PACKET_SIZE    = 48
    private const val TIMEOUT_MS         = 3_000
    // Offset between Unix epoch (1970) and NTP epoch (1900) in seconds.
    private const val NTP_EPOCH_OFFSET   = 2_208_988_800L

    /**
     * Fetches the current UTC time from the first reachable NTP server.
     * Returns Unix time in milliseconds.
     *
     * IMPORTANT: Does NOT fall back to System.currentTimeMillis().
     * If all NTP servers are unreachable, throws [NtpException].
     * The caller must catch this and decide what to do:
     *   - Live check-in: queue as offline with is_offline_sync=true.
     *   - Offline sync worker: the JWT already has a valid NTP timestamp from
     *     the time the check-in was originally performed.
     *
     * This design prevents the attack:
     *   1. Attacker cuts network (NTP unreachable).
     *   2. Changes system clock to fake a shift window.
     *   3. Checks in offline — JWT embeds the spoofed system time.
     *   4. Restores network — offline sync bypasses Gate 3 (is_offline_sync=true).
     * Without a fallback to System.currentTimeMillis(), step 3 fails with NtpException.
     */
    suspend fun getNtpTimeMillis(): Long = withContext(Dispatchers.IO) {
        for (server in NTP_SERVERS) {
            try {
                return@withContext queryNtp(server)
            } catch (_: Exception) {
                // Try the next server.
            }
        }
        // All NTP servers failed — DO NOT fall back to the device clock.
        // The device clock is untrusted (can be spoofed via Settings > Date & Time).
        throw NtpException("All NTP servers unreachable. Cannot verify timestamp integrity.")
    }

    /**
     * Same as [getNtpTimeMillis] but returns null instead of throwing.
     * Use this where you want to explicitly handle the "no network" case
     * without a try/catch (e.g., to decide between online and offline paths).
     */
    suspend fun getNtpTimeMillisOrNull(): Long? = try {
        getNtpTimeMillis()
    } catch (_: NtpException) {
        null
    }

    private fun queryNtp(server: String): Long {
        val packet = ByteArray(NTP_PACKET_SIZE).also { it[0] = 0x1B } // LI=0, VN=3, Mode=3 (client)

        DatagramSocket().use { socket ->
            socket.soTimeout = TIMEOUT_MS
            val address = InetAddress.getByName(server)
            socket.send(DatagramPacket(packet, packet.size, address, NTP_PORT))

            val response = DatagramPacket(ByteArray(NTP_PACKET_SIZE), NTP_PACKET_SIZE)
            socket.receive(response)

            // Bytes 40-43 = Transmit Timestamp (seconds since NTP epoch 1900).
            val secondsSince1900 = ByteBuffer.wrap(response.data, 40, 4).int.toLong() and 0xFFFFFFFFL
            val secondsSince1970 = secondsSince1900 - NTP_EPOCH_OFFSET

            return secondsSince1970 * 1_000L
        }
    }
}

class NtpException(message: String) : Exception(message)
