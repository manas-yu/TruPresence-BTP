package com.example.trupresence.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import android.util.Log
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature

// =============================================================================
// security/SecurityManager.kt — Android Keystore Hardware Key Operations
// =============================================================================
// Key hierarchy (most → least secure):
//   1. StrongBox  — dedicated HSM chip (Pixel 3+, Samsung S21+, etc.)
//   2. TEE        — Trusted Execution Environment (most modern devices)
//   3. Software   — Software keystore (emulators / very old devices)
//
// This class tries StrongBox first and falls back gracefully so the app never
// crashes on devices that lack dedicated HSM hardware.
// =============================================================================

object SecurityManager {

    private const val TAG             = "SecurityManager"
    private const val KEY_ALIAS       = "TruPresenceDeviceKey"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"

    // ── Key Generation ────────────────────────────────────────────────────────

    /**
     * Generates an RSA-2048 key pair in the hardware Keystore if one doesn't
     * already exist, then returns the public key as a PEM string.
     *
     * Falls back: StrongBox → TEE → default (software on emulators).
     */
    fun generateOrGetKeyPair(): String {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            generateKeyPairWithFallback()
        }
        return getPublicKeyPem()
    }

    /**
     * Attempts to generate the key in StrongBox (API 28+).
     * Falls back to TEE-backed if StrongBox is unavailable.
     */
    private fun generateKeyPairWithFallback() {
        val generator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_RSA,
            ANDROID_KEYSTORE
        )

        val specBuilder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)

        // ── Try StrongBox (hardware HSM chip, API 28+) ────────────────────────
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generator.initialize(specBuilder.setIsStrongBoxBacked(true).build())
                generator.generateKeyPair()
                Log.i(TAG, "Key generated in StrongBox HSM ✅")
                return
            } catch (e: StrongBoxUnavailableException) {
                Log.w(TAG, "StrongBox not available — falling back to TEE")
            } catch (e: Exception) {
                Log.w(TAG, "StrongBox init failed (${e.message}) — falling back to TEE")
            }
        }

        // ── Fallback: TEE (Trusted Execution Environment) ─────────────────────
        // Still hardware-backed on virtually all modern devices; private key
        // never leaves the secure enclave.
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                specBuilder.setIsStrongBoxBacked(false)
            }
            generator.initialize(specBuilder.build())
            generator.generateKeyPair()
            Log.i(TAG, "Key generated in TEE/Software Keystore ✅")
        } catch (e: Exception) {
            Log.e(TAG, "Key generation failed entirely", e)
            throw e
        }
    }

    // ── Public Key Export ─────────────────────────────────────────────────────

    /**
     * Returns the stored public key as a PEM-encoded SPKI string.
     * Sent to the backend at /api/auth/bind-device.
     */
    fun getPublicKeyPem(): String {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val publicKey = keyStore.getCertificate(KEY_ALIAS)?.publicKey
            ?: throw IllegalStateException("No key pair. Call generateOrGetKeyPair() first.")
        val b64 = Base64.encodeToString(publicKey.encoded, Base64.DEFAULT)
        return "-----BEGIN PUBLIC KEY-----\n$b64-----END PUBLIC KEY-----"
    }

    // ── Signing ───────────────────────────────────────────────────────────────

    /**
     * Signs a canonical string with the hardware-backed private key.
     * Canonical format: "{user_id}|{geofence_id}|{lat}|{lon}|{ntp_timestamp}"
     *
     * @return Base64-encoded RSA-SHA256 signature.
     */
    fun signPayload(data: String): String {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val privateKey = keyStore.getKey(KEY_ALIAS, null) as? PrivateKey
            ?: throw IllegalStateException("No private key found in Keystore.")

        return Signature.getInstance("SHA256withRSA").run {
            initSign(privateKey)
            update(data.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(sign(), Base64.DEFAULT).trim()
        }
    }

    /** Returns true if a key pair already exists in the Keystore. */
    fun hasKeyPair(): Boolean {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.containsAlias(KEY_ALIAS)
    }
}
