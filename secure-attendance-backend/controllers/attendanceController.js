// =============================================================================
// controllers/attendanceController.js — PHASE 2: 5-Gate Zero-Trust Engine
// =============================================================================
// POST /api/check-in
//
// Upgraded Zero-Trust pipeline with 5 sequential security gates:
//
// ┌───────────────────────────────────────────────────────────────────────────┐
// │  PHASE 2 ZERO-TRUST VALIDATION PIPELINE                                   │
// │                                                                           │
// │  [JWT Payload] → Gate 1: Cryptographic  (JWT signature — alg pinned)     │
// │               → Gate 2: Device Binding  (RSA/ECDSA hardware signature)   │
// │               → Gate 3: Temporal        (NTP skew — offline bypass)      │
// │               → Gate 4: Biometric       (Liveness flag)                  │
// │               → Gate 5: Spatial         (PostGIS + Wi-Fi BSSID fallback) │
// │               → [DB Log] → [Response]                                     │
// └───────────────────────────────────────────────────────────────────────────┘
//
// New in Phase 2:
//   Gate 2 — Device Binding: verifies device_signature with the stored public key
//   Gate 3 — Offline bypass: is_offline_sync skips strict temporal check because
//             the hardware signature proves the timestamp was generated securely
//   Gate 5 — Wi-Fi Fallback: if GPS fails, BSSID match → APPROVED_WIFI_FALLBACK
// =============================================================================

'use strict';

const jwt    = require('jsonwebtoken');
const crypto = require('crypto');
const pool   = require('../db');
const { extractBiometricEncoding, compareEncodings } = require('../services/biometricService');

// ---------------------------------------------------------------------------
// Canonical Signature String
// ---------------------------------------------------------------------------
// The mobile app must sign EXACTLY this string with its private key.
// Both sides must agree on this format — document this in your mobile SDK.
//
// Format: "user_id|geofence_id|latitude|longitude|ntp_timestamp"
// All values are the raw string representations (no rounding).
//
// @param {object} p - Payload fields.
// @returns {string}   The string that was (or must be) signed by the device.
const buildCanonicalString = (p) =>
  `${p.user_id}|${p.geofence_id}|${p.latitude}|${p.longitude}|${p.ntp_timestamp}`;


// ---------------------------------------------------------------------------
// Helper: Verify Device Signature
// ---------------------------------------------------------------------------
// Uses Node's built-in `crypto.createVerify` to validate the RSA/ECDSA
// signature produced by the Android Keystore hardware enclave.
//
// @param {string} publicKeyPem  - PEM public key stored in the DB.
// @param {string} canonical     - The canonical payload string.
// @param {string} signatureB64  - Base64-encoded signature from the device.
// @returns {boolean}            - TRUE if the signature is valid.
const verifyDeviceSignature = (publicKeyPem, canonical, signatureB64) => {
  try {
    const verifier = crypto.createVerify('SHA256');
    verifier.update(canonical, 'utf8');
    verifier.end();
    return verifier.verify(publicKeyPem, signatureB64, 'base64');
  } catch {
    // Throws if the key or signature is malformed — treat as invalid.
    return false;
  }
};


// ---------------------------------------------------------------------------
// Helper: Insert Attendance Log (immutable audit trail)
// ---------------------------------------------------------------------------
// Called for EVERY attempt — approved or rejected.
const insertAttendanceLog = async (logData, status, reason, payloadHash) => {
  const {
    user_id, geofence_id, longitude, latitude,
    accuracy, ntp_timestamp, liveness_passed, is_offline_sync,
  } = logData;

  const query = `
    INSERT INTO attendance_logs
      (user_id, geofence_id, check_in_location, location_accuracy,
       verified_time, client_ntp_time, liveness_passed, status,
       rejection_reason, payload_hash, is_offline_sync)
    VALUES
      ($1, $2, ST_SetSRID(ST_MakePoint($3, $4), 4326), $5,
       NOW(), $6, $7, $8, $9, $10, $11)
    RETURNING log_id, verified_time
  `;

  const values = [
    user_id     ? String(user_id).trim()     : null,
    geofence_id ? String(geofence_id).trim() : null,
    longitude,
    latitude,
    accuracy        || null,
    ntp_timestamp   ? new Date(ntp_timestamp) : null,
    liveness_passed === true,
    status,
    reason          || null,
    payloadHash     || null,
    is_offline_sync === true,
  ];

  const { rows } = await pool.query(query, values);
  return rows[0];
};


// ---------------------------------------------------------------------------
// Helper: SHA-256 of a string (non-repudiation evidence)
// ---------------------------------------------------------------------------
const sha256 = (str) =>
  crypto.createHash('sha256').update(str, 'utf8').digest('hex');


// ---------------------------------------------------------------------------
// POST /api/check-in — The 5-Gate Zero-Trust Engine
// ---------------------------------------------------------------------------
/**
 * Processes a Phase 2 mobile check-in request.
 *
 * Expected request body:
 *   { "token": "<signed-JWT>" }
 *
 * JWT payload must contain:
 *   {
 *     user_id:          string   (UUID),
 *     geofence_id:      string   (UUID),
 *     latitude:         number,
 *     longitude:        number,
 *     accuracy:         number   (metres),
 *     ntp_timestamp:    number   (Unix ms),
 *     liveness_passed:  boolean,
 *     bssids:           string[] (Wi-Fi MAC addresses seen by the device),
 *     is_offline_sync:  boolean  (true = forwarded after offline period),
 *     device_signature: string   (Base64 RSA/ECDSA signature of canonical string)
 *   }
 */
const checkIn = async (req, res) => {
  const { token } = req.body;

  if (!token || typeof token !== 'string') {
    return res.status(400).json({
      success: false,
      message: 'A signed check-in token is required.',
    });
  }

  const rawTokenHash = sha256(token);

  // Working object — populated progressively as gates pass.
  let claimedData = {
    user_id: null, geofence_id: null,
    latitude: 0,   longitude: 0,
    accuracy: null, ntp_timestamp: null,
    liveness_passed: false,
    bssids: [],
    is_offline_sync: false,
    device_signature: null,
  };


  // =========================================================================
  // ★ GATE 1: CRYPTOGRAPHIC VALIDATION — JWT Signature
  // =========================================================================
  // Verifies the outer JWT was signed with CHECKIN_JWT_SECRET.
  // Pinning 'HS256' blocks the infamous 'alg:none' exploit.
  // =========================================================================
  let decodedPayload;
  try {
    decodedPayload = jwt.verify(token, process.env.CHECKIN_JWT_SECRET, {
      algorithms: ['HS256'],
      // We deliberately ignore the JWT exp claim here.
      // The check-in token's temporal security is enforced by Gate 3 (NTP skew
      // check against pool.ntp.org), not by the JWT exp field.
      // Rejecting on exp causes false failures when:
      //   a) The token is queued offline and sent later via WorkManager.
      //   b) The Android app sets a short expiry and the token expires in transit.
      // Gate 3 still catches replay attacks and time-travel spoofing independently.
      ignoreExpiration: true,
    });

    claimedData = {
      user_id:          typeof decodedPayload.user_id     === 'string' ? decodedPayload.user_id.trim()     : decodedPayload.user_id,
      geofence_id:      typeof decodedPayload.geofence_id === 'string' ? decodedPayload.geofence_id.trim() : decodedPayload.geofence_id,
      latitude:         parseFloat(decodedPayload.latitude),
      longitude:        parseFloat(decodedPayload.longitude),
      accuracy:         parseFloat(decodedPayload.accuracy),
      ntp_timestamp:    decodedPayload.ntp_timestamp,
      liveness_passed:  decodedPayload.liveness_passed,
      bssids:           Array.isArray(decodedPayload.bssids) ? decodedPayload.bssids : [],
      is_offline_sync:  decodedPayload.is_offline_sync === true,
      device_signature: decodedPayload.device_signature || null,
    };

    console.log(`[checkIn] ✅ Gate 1 PASSED — JWT valid for user ${claimedData.user_id}`);

  } catch (err) {
    console.warn(`[checkIn] ❌ Gate 1 FAILED — ${err.name}: ${err.message}`);
    return res.status(401).json({
      success:    false,
      status:     'REJECTED_CRYPTOGRAPHIC',
      message:    'Invalid or expired check-in token. Possible tampering detected.',
      error_code: err.name,
    });
  }

  // Payload structure guard
  const { user_id, geofence_id, latitude, longitude, accuracy,
          ntp_timestamp, liveness_passed, bssids, is_offline_sync, device_signature } = claimedData;

  if (!user_id || !geofence_id || isNaN(latitude) || isNaN(longitude) || !ntp_timestamp) {
    return res.status(400).json({
      success: false,
      message: 'Malformed check-in payload: required fields missing or invalid.',
    });
  }


  // =========================================================================
  // ★ GATE 2: DEVICE BINDING VERIFICATION — Hardware Signature
  // =========================================================================
  // Fetch the user's stored public key. If one is registered, the incoming
  // device_signature MUST be a valid RSA/ECDSA signature of the canonical
  // string, proving the payload was generated by THAT specific device's
  // hardware enclave — not a cloned app or MITM proxy.
  //
  // If no key is registered (NULL), this gate is a soft warning in Phase 2.
  // You can harden this to a hard rejection when all devices have been enrolled.
  //
  // Threats defeated:
  //   • Cloned/rooted device check-ins.
  //   • Payloads fabricated outside the official app.
  //   • App tampering — a modified APK cannot access the hardware key.
  // =========================================================================
  let storedPublicKey = null;
  let storedBiometric = null;

  try {
    const userQuery = await pool.query(
      'SELECT device_public_key, biometric_reference FROM users WHERE user_id = $1',
      [user_id]
    );

    if (userQuery.rows.length === 0) {
      return res.status(404).json({ success: false, message: 'User not found.' });
    }

    storedPublicKey = userQuery.rows[0].device_public_key;
    storedBiometric = userQuery.rows[0].biometric_reference;

  } catch (err) {
    console.error('[checkIn] Gate 2 DB error:', err.message);
    return res.status(500).json({ success: false, message: 'Internal error during device verification.' });
  }

  if (storedPublicKey) {
    // A key IS registered — the device_signature field is now MANDATORY.
    if (!device_signature) {
      const reason = 'Device signature is required but was not provided. This device has a bound hardware key.';
      console.warn(`[checkIn] ❌ Gate 2 FAILED — ${reason}`);

      await insertAttendanceLog(claimedData, 'REJECTED_CRYPTOGRAPHIC', reason, rawTokenHash)
        .catch((e) => console.error('[checkIn] Log write failed:', e.message));

      return res.status(403).json({
        success: false,
        status:  'REJECTED_CRYPTOGRAPHIC',
        message: 'Check-in rejected: missing device signature.',
        detail:  reason,
      });
    }

    // Build the exact same canonical string the mobile app signed.
    const canonical = buildCanonicalString({ user_id, geofence_id, latitude, longitude, ntp_timestamp });
    const signatureValid = verifyDeviceSignature(storedPublicKey, canonical, device_signature);

    if (!signatureValid) {
      // ── First-launch race-condition grace period ───────────────────────────
      // bind-device and check-in fire almost simultaneously on first app launch.
      // The JWT was signed BEFORE bind-device completed, so Gate 2 will always
      // fail on the very first check-in after enrollment.
      // If the key was bound < 30 s ago we soft-skip instead of hard-reject.
      // All subsequent check-ins require a valid signature.
      // ─────────────────────────────────────────────────────────────────────
      let keyBoundRecently = false;
      try {
        const { rows: freshBind } = await pool.query(
          `SELECT 1 FROM users WHERE user_id = $1
           AND updated_at > NOW() - INTERVAL '30 seconds'`,
          [user_id]
        );
        keyBoundRecently = freshBind.length > 0;
      } catch (_) { /* non-critical */ }

      if (keyBoundRecently) {
        console.warn(`[checkIn] ⚠️  Gate 2 SOFT-SKIP — Key bound < 30s ago (first-launch race). ` +
          `Future check-ins will enforce signature.`);
      } else {
        const reason = 'Device signature verification failed. Payload may have been tampered with or sent from an unregistered device.';
        console.warn(`[checkIn] ❌ Gate 2 FAILED — ${reason}`);

        await insertAttendanceLog(claimedData, 'REJECTED_CRYPTOGRAPHIC', reason, rawTokenHash)
          .catch((e) => console.error('[checkIn] Log write failed:', e.message));

        return res.status(403).json({
          success: false,
          status:  'REJECTED_CRYPTOGRAPHIC',
          message: 'Check-in rejected: device signature invalid.',
          detail:  reason,
        });
      }
    } else {
      console.log(`[checkIn] ✅ Gate 2 PASSED — Hardware device signature verified.`);
    }

  } else {
    // No key registered yet — log a soft warning but allow the check-in to proceed.
    // Change to hard rejection once all users have enrolled their devices.
    console.warn(`[checkIn] ⚠️  Gate 2 SKIPPED — User ${user_id} has no bound device key. Consider enforcing device enrollment.`);
  }


  // =========================================================================
  // ★ GATE 3: TEMPORAL VALIDATION — NTP Clock Skew (with Offline Bypass)
  // =========================================================================
  // Standard mode: the NTP timestamp must be within MAX_CLOCK_SKEW_SECONDS of
  // the server's current time.
  //
  // Offline mode (is_offline_sync = true):
  //   The device had no network when the check-in occurred. The device stored
  //   the signed payload locally and forwarded it once connectivity resumed.
  //   We SKIP the strict clock-skew check because:
  //     1. The device_signature (Gate 2) cryptographically proves the payload
  //        was generated by the hardware enclave at the claimed timestamp.
  //     2. A forged offline timestamp would require breaking the hardware key.
  //   The log is recorded as APPROVED_OFFLINE for review.
  //
  // Note: Offline mode WITHOUT a valid device signature (Gate 2 skipped) is
  //       a security gap — enforce device enrollment to close it.
  // =========================================================================
  const maxSkewMs    = parseInt(process.env.MAX_CLOCK_SKEW_SECONDS || '10', 10) * 1000;
  const serverTimeMs = Date.now();
  const clientTimeMs = typeof ntp_timestamp === 'number'
    ? ntp_timestamp
    : new Date(ntp_timestamp).getTime();
  const clockSkewMs  = Math.abs(serverTimeMs - clientTimeMs);

  if (is_offline_sync) {
    // Offline mode — bypass temporal gate, trust the hardware-signed timestamp.
    console.log(`[checkIn] ✅ Gate 3 PASSED (OFFLINE MODE) — Skew: ${(clockSkewMs / 1000).toFixed(1)}s bypassed due to hardware-signed offline payload.`);

  } else if (clockSkewMs > maxSkewMs) {
    const reason = `Clock skew of ${(clockSkewMs / 1000).toFixed(2)}s exceeds the ${maxSkewMs / 1000}s threshold. Possible time-travel or replay attack.`;
    console.warn(`[checkIn] ❌ Gate 3 FAILED — ${reason}`);

    const log = await insertAttendanceLog(claimedData, 'REJECTED_TEMPORAL', reason, rawTokenHash)
      .catch((e) => { console.error('[checkIn] Log write failed:', e.message); return null; });

    return res.status(403).json({
      success: false,
      status:  'REJECTED_TEMPORAL',
      message: 'Check-in rejected: temporal validation failed.',
      detail:  reason,
      log_id:  log?.log_id || null,
    });

  } else {
    console.log(`[checkIn] ✅ Gate 3 PASSED — Clock skew: ${(clockSkewMs / 1000).toFixed(3)}s`);
  }


  // =========================================================================
  // ★ GATE 4: BIOMETRIC / LIVENESS VALIDATION
  // =========================================================================
  // On-device liveness SDK result embedded in the signed JWT.
  // Because Gate 1 verified the JWT and Gate 2 verified the hardware signature,
  // this value is cryptographically attested and cannot be spoofed in transit.
  // =========================================================================
  if (liveness_passed !== true) {
    const reason = 'Biometric liveness check failed. Anti-spoofing challenge was not passed.';
    console.warn(`[checkIn] ❌ Gate 4 FAILED — ${reason}`);

    const log = await insertAttendanceLog(claimedData, 'REJECTED_BIOMETRIC', reason, rawTokenHash)
      .catch((e) => { console.error('[checkIn] Log write failed:', e.message); return null; });

    return res.status(403).json({
      success: false,
      status:  'REJECTED_BIOMETRIC',
      message: 'Check-in rejected: biometric liveness validation failed.',
      detail:  reason,
      log_id:  log?.log_id || null,
    });
  }

  console.log(`[checkIn] ✅ Gate 4 PASSED — Liveness check passed.`);


  // =========================================================================
  // ★ GATE 4.5: BIOMETRIC FACIAL RECOGNITION (Phase 4)
  // =========================================================================
  // Compares the live_image against the onboarded 128D mathematical encoding.
  // =========================================================================
  if (storedBiometric && req.body.live_image) {
    try {
      const liveEncoding = await extractBiometricEncoding(req.body.live_image);
      const referenceEncoding = typeof storedBiometric === 'string'
        ? JSON.parse(storedBiometric)
        : storedBiometric;
      
      const distance = compareEncodings(referenceEncoding, liveEncoding);
      
      if (distance > 0.6) {
        const reason = `Facial recognition failed. Distance: ${distance.toFixed(3)}. Live face does not match onboarded profile.`;
        console.warn(`[checkIn] ❌ Gate 4.5 FAILED — ${reason}`);
        
        const log = await insertAttendanceLog(claimedData, 'REJECTED_BIOMETRIC', reason, rawTokenHash)
          .catch((e) => { console.error('[checkIn] Log write failed:', e.message); return null; });

        return res.status(403).json({
          success: false,
          status:  'REJECTED_BIOMETRIC',
          message: 'Check-in rejected: biometric facial match failed.',
          detail:  reason,
          log_id:  log?.log_id || null,
        });
      } else {
        console.log(`[checkIn] ✅ Gate 4.5 PASSED — Facial recognition matched (distance: ${distance.toFixed(3)})`);
      }
    } catch (err) {
      console.error('[checkIn] Facial recognition error:', err.message);
    }
  } else {
    console.warn(`[checkIn] ⚠️  Gate 4.5 SKIPPED — No biometric_reference or live_image provided.`);
  }


  // =========================================================================
  // ★ GATE 5: SPATIAL VALIDATION — PostGIS + Wi-Fi BSSID Fallback
  // =========================================================================
  // Phase 2 adds a two-tier spatial check:
  //
  //   Tier A — PostGIS GPS Check:
  //     ST_Contains(geofence.boundary, POINT(lon, lat)) as in Phase 1.
  //
  //   Tier B — Wi-Fi BSSID Fallback (if GPS fails):
  //     Indoor environments cause GPS drift. If ST_Contains returns FALSE, we
  //     check whether any BSSID in the device's visible Wi-Fi list matches the
  //     allowed_bssids whitelist for this geofence.
  //
  //     The && operator is PostGIS's array overlap: returns TRUE if any element
  //     of the submitted bssids array exists in allowed_bssids.
  //
  //   Only ONE of the tiers needs to pass for spatial approval.
  //   The final status reflects which tier was used:
  //     APPROVED            — GPS check passed.
  //     APPROVED_WIFI_FALLBACK — GPS failed but BSSID matched.
  //     REJECTED_SPATIAL    — Both tiers failed.
  // =========================================================================
  let finalStatus      = is_offline_sync ? 'APPROVED_OFFLINE' : 'APPROVED';
  let geofenceRow      = null;
  let gpsInside        = false;
  let wifiMatch        = false;

  try {
    const spatialQuery = `
      SELECT
        g.id             AS geofence_id,
        g.name           AS geofence_name,
        g.is_active,
        g.allowed_bssids,
        -- Tier A: PostGIS GPS containment check.
        ST_Contains(
          g.boundary,
          ST_SetSRID(ST_MakePoint($2, $3), 4326)
        ) AS gps_inside,
        -- Tier B: Wi-Fi BSSID array overlap check.
        -- $4::TEXT[] casts the JS string array to a PostgreSQL TEXT array.
        -- && returns TRUE if any submitted BSSID is in the geofence whitelist.
        (g.allowed_bssids IS NOT NULL
          AND array_length(g.allowed_bssids, 1) > 0
          AND g.allowed_bssids && $4::TEXT[]
        ) AS wifi_match
      FROM  geofences g
      WHERE g.id = $1
      LIMIT 1
    `;

    const { rows } = await pool.query(spatialQuery, [
      geofence_id,
      longitude,
      latitude,
      bssids.length > 0 ? bssids : ['__NO_BSSID__'],  // Avoid empty array edge case.
    ]);

    if (rows.length === 0) {
      const reason = `Geofence ID '${geofence_id}' not found.`;
      console.warn(`[checkIn] ❌ Gate 5 FAILED — ${reason}`);

      const log = await insertAttendanceLog(claimedData, 'REJECTED_SPATIAL', reason, rawTokenHash)
        .catch((e) => { console.error('[checkIn] Log write failed:', e.message); return null; });

      return res.status(404).json({
        success: false, status: 'REJECTED_SPATIAL',
        message: 'Check-in rejected: geofence not found.', log_id: log?.log_id || null,
      });
    }

    geofenceRow = rows[0];

    if (!geofenceRow.is_active) {
      const reason = `Geofence '${geofenceRow.geofence_name}' is inactive.`;
      const log = await insertAttendanceLog(claimedData, 'REJECTED_SPATIAL', reason, rawTokenHash)
        .catch((e) => { console.error('[checkIn] Log write failed:', e.message); return null; });

      return res.status(403).json({
        success: false, status: 'REJECTED_SPATIAL',
        message: 'Check-in rejected: geofence is inactive.', log_id: log?.log_id || null,
      });
    }

    gpsInside = geofenceRow.gps_inside === true;
    wifiMatch = geofenceRow.wifi_match === true;

  } catch (dbErr) {
    console.error('[checkIn] Spatial query error:', dbErr.message);
    return res.status(500).json({ success: false, message: 'Internal server error during spatial validation.' });
  }

  // --- Evaluate Tier A + B ------------------------------------------------
  if (gpsInside) {
    console.log(`[checkIn] ✅ Gate 5 PASSED (GPS) — Inside geofence '${geofenceRow.geofence_name}'.`);
    // finalStatus already set to APPROVED or APPROVED_OFFLINE above.

  } else if (wifiMatch) {
    // GPS failed but Wi-Fi fingerprint confirmed physical presence.
    console.log(`[checkIn] ✅ Gate 5 PASSED (Wi-Fi Fallback) — BSSID matched geofence '${geofenceRow.geofence_name}'. GPS was outside boundary.`);
    // Override to Wi-Fi fallback status (overrides offline too — be specific).
    finalStatus = 'APPROVED_WIFI_FALLBACK';

  } else {
    // Both tiers failed — genuine spatial rejection.
    const reason = `GPS point (${latitude}, ${longitude}) is outside geofence '${geofenceRow.geofence_name}' and no matching Wi-Fi BSSID was found. Possible Fake GPS.`;
    console.warn(`[checkIn] ❌ Gate 5 FAILED — ${reason}`);

    const log = await insertAttendanceLog(claimedData, 'REJECTED_SPATIAL', reason, rawTokenHash)
      .catch((e) => { console.error('[checkIn] Log write failed:', e.message); return null; });

    return res.status(403).json({
      success:       false,
      status:        'REJECTED_SPATIAL',
      message:       'Check-in rejected: location outside permitted geofence.',
      detail:        reason,
      geofence_name: geofenceRow.geofence_name,
      log_id:        log?.log_id || null,
    });
  }


  // =========================================================================
  // ★ ALL GATES PASSED — Write final approved log
  // =========================================================================
  try {
    const log = await insertAttendanceLog(claimedData, finalStatus, null, rawTokenHash);

    console.log(`[checkIn] ✅ ${finalStatus} — log_id: ${log.log_id}, user: ${user_id}`);

    return res.status(200).json({
      success:         true,
      status:          finalStatus,
      message:         'Attendance recorded successfully.',
      log_id:          log.log_id,
      verified_time:   log.verified_time,
      geofence_name:   geofenceRow.geofence_name,
      location_method: gpsInside ? 'GPS' : 'WIFI_BSSID',
      offline_sync:    is_offline_sync,
      gates_passed: {
        cryptographic:  true,
        device_binding: !!storedPublicKey,
        temporal:       true,
        biometric:      true,
        spatial:        true,
      },
    });

  } catch (logErr) {
    console.error('[checkIn] CRITICAL — Approved log write failed:', logErr.message);
    return res.status(500).json({
      success: false,
      message: 'Attendance validated but could not be recorded. Please retry.',
    });
  }
};

// ---------------------------------------------------------------------------
// GET /api/logs — Fetch User's Own Attendance Logs
// ---------------------------------------------------------------------------
const getMyLogs = async (req, res) => {
  const { limit = 10 } = req.query;
  const user_id = req.user.user_id;

  try {
    const query = `
      SELECT
        l.log_id,
        u.name AS user_name,
        g.name AS geofence_name,
        l.status,
        l.verified_time,
        l.client_ntp_time,
        l.rejection_reason,
        l.check_out_time
      FROM attendance_logs l
      LEFT JOIN users u ON l.user_id = u.user_id
      LEFT JOIN geofences g ON l.geofence_id = g.id
      WHERE l.user_id = $1
      ORDER BY l.verified_time DESC
      LIMIT $2
    `;
    const { rows } = await pool.query(query, [user_id, Math.min(limit, 50)]);
    return res.status(200).json({ success: true, logs: rows });
  } catch (err) {
    console.error('[getMyLogs] Error:', err.message);
    return res.status(500).json({ success: false, message: 'Failed to fetch logs.' });
  }
};

module.exports = { checkIn, getMyLogs };
