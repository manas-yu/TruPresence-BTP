'use strict';

const pool = require('../db');
const bcrypt = require('bcrypt');
const crypto = require('crypto');
const { extractBiometricEncoding } = require('../services/biometricService');

// =============================================================================
// controllers/adminUserController.js — User Management
// =============================================================================

/**
 * POST /api/admin/users
 * Creates a new employee account, sets up a temporary password, and prepares
 * their biometric profile.
 * 
 * Expected Body (JSON):
 * {
 *   "name": "Jane Doe",
 *   "email": "jane@corp.com",       // Required for login
 *   "user_id": "optional-uuid",     // Optional, DB generates one if omitted
 *   "reference_image": "base64..."  // Optional base64 encoded image
 * }
 */
async function createUser(req, res) {
  const { name, email, user_id, reference_image } = req.body;

  if (!name || !email) {
    return res.status(400).json({ success: false, message: 'Name and email are required.' });
  }

  // ── 1. Generate Temporary Password ───────────────────────────────────────
  // Create a secure 8-character random hex string for the initial login.
  const tempPassword = crypto.randomBytes(4).toString('hex');
  const passwordHash = await bcrypt.hash(tempPassword, 10);

  // ── 2. Biometric Encoding Processing ──────────────────────────────────────
  let biometricReference = null; 

  if (reference_image) {
    try {
      // Passes the base64 photo to the ML Neural Network which returns a 128D float array.
      // We stringify it to store as JSONB in PostgreSQL.
      const encodingArray = await extractBiometricEncoding(reference_image);
      biometricReference = JSON.stringify(encodingArray);
      console.log(`[createUser] ✅ Extracted 128D Biometric Vector for ${email}`);
    } catch (err) {
      return res.status(400).json({ 
        success: false, 
        message: `Biometric extraction failed: ${err.message}` 
      });
    }
  }

  // ── 3. Insert into Database ──────────────────────────────────────────────
  try {
    let query, values;
    
    if (user_id) {
      query = `
        INSERT INTO users (user_id, name, email, password_hash, role, biometric_reference)
        VALUES ($1, $2, $3, $4, 'employee', $5)
        RETURNING user_id, name, email, role
      `;
      values = [user_id, name, email, passwordHash, biometricReference];
    } else {
      query = `
        INSERT INTO users (name, email, password_hash, role, biometric_reference)
        VALUES ($1, $2, $3, 'employee', $4)
        RETURNING user_id, name, email, role
      `;
      values = [name, email, passwordHash, biometricReference];
    }

    const { rows } = await pool.query(query, values);

    return res.status(201).json({
      success: true,
      message: 'Employee account created successfully.',
      user: rows[0],
      // Return the temp password so the admin can copy it and give it to the employee.
      // It is NOT returned again in future queries.
      temp_password: tempPassword
    });

  } catch (err) {
    console.error('[createUser] Error:', err.message);
    if (err.code === '23505') { // Postgres unique violation (email or user_id)
      return res.status(409).json({ 
        success: false, 
        message: 'A user with this email or user_id already exists.' 
      });
    }
    return res.status(500).json({ success: false, message: 'Internal server error.' });
  }
}

/**
 * POST /api/admin/users/:userId/unbind
 * Admin endpoint to revoke a user's bound hardware device key.
 */
async function unbindUserDevice(req, res) {
  const targetUserId = req.params.userId;
  if (!targetUserId) {
    return res.status(400).json({ success: false, message: 'User ID is required.' });
  }

  try {
    const query = `
      UPDATE users
      SET device_public_key = NULL
      WHERE user_id = $1
      RETURNING user_id, email;
    `;
    const { rows } = await pool.query(query, [targetUserId]);

    if (rows.length === 0) {
      return res.status(404).json({ success: false, message: 'User not found.' });
    }

    console.log(`[unbindUserDevice] ✅ Admin unbound device for user: ${rows[0].email}`);
    return res.status(200).json({
      success: true,
      message: 'Device unbound successfully. The user can now bind a new device.',
    });
  } catch (err) {
    console.error('[unbindUserDevice] Error:', err.message);
    return res.status(500).json({ success: false, message: 'Internal server error.' });
  }
}

module.exports = { createUser, unbindUserDevice };
