// =============================================================================
// controllers/deviceController.js — Device Binding (POST /api/auth/bind-device)
// =============================================================================
// Allows a mobile device to register its hardware-backed public key with the
// server. Once bound, every subsequent check-in payload MUST carry a valid
// device_signature or it will be rejected at Gate 2.
//
// The private key NEVER leaves the device — it lives in the Android Keystore
// hardware enclave (StrongBox/TEE). Only the corresponding public key is sent
// here and stored in the users table.
//
// Security considerations:
//   - This endpoint requires the user to be authenticated (Bearer token).
//   - A user can only bind a key to THEIR OWN account (enforced below).
//   - The public key is validated to be a legitimate PEM-encoded key before
//     storage, preventing garbage data from being saved.
//   - Key rotation is supported: re-calling this endpoint overwrites the old key.
// =============================================================================

'use strict';

const crypto = require('crypto');
const pool   = require('../db');

// ---------------------------------------------------------------------------
// POST /api/auth/bind-device
// ---------------------------------------------------------------------------
/**
 * Saves a device's hardware-backed public key to the user's profile.
 *
 * Expected request body:
 *   {
 *     "user_id":           "uuid",
 *     "device_public_key": "-----BEGIN PUBLIC KEY-----\n...\n-----END PUBLIC KEY-----"
 *   }
 *
 * The authenticated user (req.user.user_id from the session JWT) must match
 * the user_id in the body. This prevents one user from binding keys to
 * another user's account.
 */
const bindDevice = async (req, res) => {
  const { user_id, device_public_key } = req.body;

  // --- Input Validation ---------------------------------------------------
  if (!user_id || !device_public_key) {
    return res.status(400).json({
      success: false,
      message: 'user_id and device_public_key are required.',
    });
  }

  // --- Authorization: Prevent Cross-User Key Injection --------------------
  // The session token's user_id MUST match the requested binding user_id.
  if (req.user.user_id !== user_id.trim()) {
    return res.status(403).json({
      success: false,
      message: 'Forbidden: you can only bind a device to your own account.',
    });
  }

  // --- Validate the Public Key Format ------------------------------------
  // Attempt to parse the key using Node's built-in crypto module.
  // This rejects malformed, corrupted, or non-public-key PEM strings.
  try {
    crypto.createPublicKey(device_public_key);
  } catch {
    return res.status(400).json({
      success: false,
      message: 'Invalid device_public_key: must be a valid PEM-encoded public key (RSA or EC).',
    });
  }

  // --- Persist the Public Key to the Database ----------------------------
  try {
    const query = `
      UPDATE users
      SET    device_public_key = $1,
             updated_at        = NOW()
      WHERE  user_id           = $2
      RETURNING user_id, name, email,
                LEFT(device_public_key, 60) AS key_preview  -- Return a preview only.
    `;

    const { rows } = await pool.query(query, [device_public_key, user_id.trim()]);

    if (rows.length === 0) {
      return res.status(404).json({
        success: false,
        message: 'User not found.',
      });
    }

    console.log(`[bindDevice] ✅ Device key bound for user ${rows[0].user_id}`);

    return res.status(200).json({
      success:     true,
      message:     'Device public key bound successfully. Future check-ins will require a device signature.',
      user_id:     rows[0].user_id,
      key_preview: rows[0].key_preview + '…',
    });

  } catch (err) {
    console.error('[bindDevice] DB error:', err.message);
    return res.status(500).json({
      success: false,
      message: 'Internal server error while binding device.',
    });
  }
};

// ---------------------------------------------------------------------------
// POST /api/auth/unbind-device  (bonus — key rotation / device wipe)
// ---------------------------------------------------------------------------
/**
 * Removes the device binding from the user's account.
 * Used when a device is lost, stolen, or replaced.
 */
const unbindDevice = async (req, res) => {
  const { user_id } = req.body;

  if (!user_id) {
    return res.status(400).json({ success: false, message: 'user_id is required.' });
  }

  if (req.user.user_id !== user_id.trim() && req.user.role !== 'admin') {
    return res.status(403).json({
      success: false,
      message: 'Forbidden: only the account owner or an admin can unbind a device.',
    });
  }

  try {
    await pool.query(
      'UPDATE users SET device_public_key = NULL, updated_at = NOW() WHERE user_id = $1',
      [user_id.trim()]
    );

    console.log(`[unbindDevice] ✅ Device key cleared for user ${user_id}`);

    return res.status(200).json({
      success: true,
      message: 'Device binding removed. Check-ins will no longer require a device signature.',
    });

  } catch (err) {
    console.error('[unbindDevice] DB error:', err.message);
    return res.status(500).json({ success: false, message: 'Internal server error.' });
  }
};

module.exports = { bindDevice, unbindDevice };
