// =============================================================================
// controllers/authController.js — Authentication Logic (Route A)
// =============================================================================
// POST /api/auth/login
//
// Responsibility:
//   1. Validate that the supplied email & password exist and are correct.
//   2. Compare the supplied password against the bcrypt hash stored in the DB.
//   3. Sign and return a short-lived JWT that the mobile app will use to
//      authenticate subsequent requests (e.g. the check-in payload).
//
// Security notes:
//   - We use bcrypt's `compare` (not a plain string comparison) to prevent
//     timing attacks.
//   - We always return the SAME generic error message for "wrong email" and
//     "wrong password" to prevent user-enumeration attacks.
//   - The JWT payload contains only the minimum required claims (user_id,
//     role). Sensitive data (password_hash, email) is NEVER put in the token.
// =============================================================================

'use strict';

const bcrypt = require('bcrypt');
const jwt    = require('jsonwebtoken');
const pool   = require('../db');

// ---------------------------------------------------------------------------
// POST /api/auth/login
// ---------------------------------------------------------------------------
/**
 * Authenticates a user and returns a signed JWT.
 *
 * Expected request body:
 *   { "email": "alice@corp.com", "password": "s3cr3t" }
 *
 * Success response (200):
 *   { "token": "<JWT>", "user": { "user_id", "name", "role" } }
 *
 * Failure responses:
 *   400 — Missing fields.
 *   401 — Invalid credentials (generic message — no enumeration).
 *   500 — Internal server error.
 */
const login = async (req, res) => {
  const { email, password } = req.body;

  // --- Input Validation ---------------------------------------------------
  if (!email || !password) {
    return res.status(400).json({
      success: false,
      message: 'Email and password are required.',
    });
  }

  try {
    // --- Database Lookup ---------------------------------------------------
    // Fetch the user record by email. We select only what we need.
    const query = `
      SELECT user_id, name, role, password_hash
      FROM   users
      WHERE  email = $1
      LIMIT  1
    `;
    const { rows } = await pool.query(query, [email.toLowerCase().trim()]);

    // If no user found, we still run bcrypt.compare against a dummy hash.
    // This is a TIMING-ATTACK countermeasure: an attacker cannot distinguish
    // "user not found" from "wrong password" by measuring response time.
    const user        = rows[0];
    const hashToCheck = user ? user.password_hash : '$2b$12$dummyhashtopreventtimingattackXXXXXXXXXXXX';

    // --- Password Verification (bcrypt) ------------------------------------
    // bcrypt.compare is deliberately slow (cost factor ~12 by default).
    // This makes brute-force attacks computationally expensive.
    const isPasswordValid = await bcrypt.compare(password, hashToCheck);

    if (!user || !isPasswordValid) {
      // Generic message — do NOT reveal which field was wrong.
      return res.status(401).json({
        success: false,
        message: 'Invalid credentials.',
      });
    }

    // --- JWT Signing -------------------------------------------------------
    // Payload intentionally minimal: user_id + role only.
    // The `iat` (issued-at) and `exp` (expiry) claims are added automatically.
    const tokenPayload = {
      user_id: user.user_id,
      role:    user.role,
    };

    const token = jwt.sign(
      tokenPayload,
      process.env.JWT_SECRET,
      {
        expiresIn: process.env.JWT_EXPIRES_IN || '8h',
        algorithm: 'HS256',
      }
    );

    // --- Success Response --------------------------------------------------
    return res.status(200).json({
      success: true,
      message: 'Login successful.',
      token,
      user: {
        user_id: user.user_id,
        name:    user.name,
        role:    user.role,
      },
    });

  } catch (err) {
    console.error('[authController] Login error:', err.message);
    return res.status(500).json({
      success: false,
      message: 'An internal server error occurred.',
    });
  }
};

module.exports = { login };
