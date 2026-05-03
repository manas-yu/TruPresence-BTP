'use strict';

// =============================================================================
// controllers/geofenceController.js — Geofence List Endpoint
// =============================================================================
// GET /api/geofences
// Returns all active geofences with their centroid (for Android Geofencing API
// registration) and radius. The Android app uses this list to:
//   1. Let the user select which office/location to check into.
//   2. Obtain centroid lat/lon + radius to register the OS-level EXIT geofence.
//
// SQL notes:
//   ST_Centroid(boundary) — geometric centre of the PostGIS polygon
//   ST_Y / ST_X           — extracts latitude / longitude from the point
//   radius_meters         — explicit column added in Phase 3 migration;
//                           defaults to 200m if not set.
// =============================================================================

const pool = require('../db');

/**
 * GET /api/geofences
 *
 * Query params (all optional):
 *   active_only  boolean  — if "true" (default), only return active geofences.
 *
 * Response:
 *   { success: true, geofences: [ { id, name, latitude, longitude, radius_meters } ] }
 */
async function listGeofences(req, res) {
  const activeOnly = req.query.active_only !== 'false'; // default true

  try {
    const query = `
      SELECT
        id,
        name,
        ROUND(ST_Y(ST_Centroid(boundary))::numeric, 7) AS latitude,
        ROUND(ST_X(ST_Centroid(boundary))::numeric, 7) AS longitude,
        COALESCE(radius_meters, 200)                   AS radius_meters,
        is_active,
        created_at
      FROM geofences
      ${activeOnly ? 'WHERE is_active = TRUE' : ''}
      ORDER BY name ASC
    `;

    const result = await pool.query(query);

    return res.status(200).json({
      success:    true,
      count:      result.rowCount,
      geofences:  result.rows,
    });

  } catch (err) {
    console.error('[geofenceController] Error fetching geofences:', err.message);
    return res.status(500).json({
      success: false,
      message: 'Failed to retrieve geofences.',
    });
  }
}

module.exports = { listGeofences };
