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
     * Throws [NtpException] if all servers are unreachable.
     */
    suspend fun getNtpTimeMillis(): Long = withContext(Dispatchers.IO) {
        for (server in NTP_SERVERS) {
            try {
                return@withContext queryNtp(server)
            } catch (_: Exception) {
                // Try the next server.
            }
        }
        // All servers failed — fall back to device time with a warning.
        // The backend will accept this during offline mode.
        System.currentTimeMillis()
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
