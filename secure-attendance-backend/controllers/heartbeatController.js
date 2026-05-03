// =============================================================================
// controllers/heartbeatController.js — Continuous Verification / Heartbeat
// =============================================================================
// POST /api/heartbeat
//
// A lightweight route called periodically (e.g. every 5 minutes) by the mobile
// app while the employee is on-campus. Each call:
//   1. Verifies the user is still inside the geofence via PostGIS.
//   2. Writes a timestamped GPS point to the continuous_tracking table.
//
// This builds an immutable spatial timeline — proof that the user didn't
// "badge in and walk out". It also enables real-time presence dashboards.
//
// Design decisions:
//   - This route is intentionally LIGHTWEIGHT — no JWT body, no biometrics.
//     It uses only the session Bearer token for auth.
//   - It does NOT modify attendance_logs. It only appends to continuous_tracking.
//   - If the user is found OUTSIDE the geofence, is_inside = FALSE is logged
//     (for anomaly detection) but no rejection is returned — the heartbeat
//     itself is not an attendance decision event.
// =============================================================================

'use strict';

const pool = require('../db');

// ---------------------------------------------------------------------------
// POST /api/heartbeat
// ---------------------------------------------------------------------------
/**
 * Records a continuous location ping and checks geofence membership.
 *
 * Expected request body:
 *   {
 *     "user_id":     "uuid",
 *     "geofence_id": "uuid",
 *     "latitude":    12.9720,
 *     "longitude":   77.5945
 *   }
 */
const heartbeat = async (req, res) => {
  const { user_id, geofence_id, latitude, longitude } = req.body;

  // --- Input Validation ---------------------------------------------------
  if (!user_id || !geofence_id || latitude === undefined || longitude === undefined) {
    return res.status(400).json({
      success: false,
      message: 'user_id, geofence_id, latitude, and longitude are required.',
    });
  }

  const lat = parseFloat(latitude);
  const lon = parseFloat(longitude);

  if (isNaN(lat) || isNaN(lon)) {
    return res.status(400).json({
      success: false,
      message: 'latitude and longitude must be valid numbers.',
    });
  }

  // --- Authorization: Users can only heartbeat as themselves ---------------
  if (req.user.user_id !== String(user_id).trim()) {
    return res.status(403).json({
      success: false,
      message: 'Forbidden: you can only submit heartbeats for your own session.',
    });
  }

  try {
    // --- Spatial Check + Insert in ONE query (efficient) ------------------
    // We use a CTE (WITH clause) to:
    //   1. Check if the point is inside the geofence (ST_Contains).
    //   2. Insert the tracking point with the result.
    // This avoids two round-trips to the database.
    const query = `
      WITH geofence_check AS (
        SELECT
          id,
          name,
          ST_Contains(
            boundary,
            ST_SetSRID(ST_MakePoint($3, $2), 4326)
          ) AS is_inside
        FROM  geofences
        WHERE id       = $1
          AND is_active = TRUE
        LIMIT 1
      ),
      inserted AS (
        INSERT INTO continuous_tracking
          (user_id, geofence_id, current_location, device_timestamp, is_inside)
        SELECT
          $4::UUID,
          $1::UUID,
          ST_SetSRID(ST_MakePoint($3, $2), 4326),
          NOW(),
          COALESCE((SELECT is_inside FROM geofence_check), FALSE)
        RETURNING track_id, is_inside, created_at
      )
      SELECT
        i.track_id,
        i.is_inside,
        i.created_at,
        g.name AS geofence_name
      FROM inserted i
      LEFT JOIN geofence_check g ON TRUE
    `;

    // $1 = geofence_id, $2 = latitude, $3 = longitude, $4 = user_id
    const { rows } = await pool.query(query, [geofence_id, lat, lon, user_id.trim()]);

    if (rows.length === 0) {
      // Geofence not found or inactive — still return 200 (heartbeat is best-effort).
      return res.status(404).json({
        success: false,
        message: 'Geofence not found or inactive. Heartbeat not recorded.',
      });
    }

    const result = rows[0];

    if (!result.is_inside) {
      // Log anomaly but don't block — this is a monitoring event, not an auth decision.
      console.warn(`[heartbeat] ⚠️  User ${user_id} is OUTSIDE geofence '${result.geofence_name}' at (${lat}, ${lon}). Tracking recorded.`);
    } else {
      console.log(`[heartbeat] ✅ User ${user_id} confirmed inside '${result.geofence_name}'. track_id: ${result.track_id}`);
    }

    return res.status(200).json({
      success:       true,
      track_id:      result.track_id,
      is_inside:     result.is_inside,
      geofence_name: result.geofence_name,
      timestamp:     result.created_at,
      message:       result.is_inside
        ? 'Heartbeat recorded. User is on-site.'
        : 'Heartbeat recorded. WARNING: User appears to be outside the geofence.',
    });

  } catch (err) {
    console.error('[heartbeat] Error:', err.message);
    return res.status(500).json({
      success: false,
      message: 'Internal server error during heartbeat recording.',
    });
  }
};

module.exports = { heartbeat };
