'use strict';

// =============================================================================
// controllers/adminGeofenceController.js — Geofence CRUD for Admin Dashboard
// =============================================================================
// GET  /api/admin/geofences  — Returns all geofences with GeoJSON boundaries
// POST /api/admin/geofences  — Creates a new geofence from a drawn GeoJSON polygon
// PATCH /api/admin/geofences/:id — Toggle active/inactive
// =============================================================================

const pool = require('../db');

/**
 * GET /api/admin/geofences
 * Returns all geofences. Converts the PostGIS boundary polygon to standard
 * GeoJSON so the Leaflet map can render it directly.
 */
async function getAllGeofences(req, res) {
  try {
    const result = await pool.query(`
      SELECT
        id,
        name,
        is_active,
        radius_meters,
        ST_AsGeoJSON(boundary)::json   AS geometry,
        ST_Y(ST_Centroid(boundary))    AS latitude,
        ST_X(ST_Centroid(boundary))    AS longitude,
        created_at
      FROM geofences
      ORDER BY created_at DESC
    `);

    return res.status(200).json({
      success:    true,
      count:      result.rowCount,
      geofences:  result.rows,
    });
  } catch (err) {
    console.error('[adminGeofence] GET error:', err.message);
    return res.status(500).json({ success: false, message: 'Failed to fetch geofences.' });
  }
}

/**
 * POST /api/admin/geofences
 * Creates a new geofence from a GeoJSON polygon drawn in the Leaflet map.
 * Body: { name, geojson_geometry, radius_meters }
 *   geojson_geometry — a GeoJSON Geometry object (type: "Polygon", coordinates: [...])
 */
async function createGeofence(req, res) {
  const { name, geojson_geometry, radius_meters = 200, allowed_bssids = [] } = req.body;

  if (!name || !geojson_geometry) {
    return res.status(400).json({
      success: false,
      message: 'Required fields: name, geojson_geometry.',
    });
  }

  if (geojson_geometry.type !== 'Polygon') {
    return res.status(400).json({
      success: false,
      message: 'geojson_geometry must be a GeoJSON Polygon.',
    });
  }

  try {
    const result = await pool.query(
      `
      INSERT INTO geofences (name, boundary, radius_meters, allowed_bssids, is_active)
      VALUES (
        $1,
        ST_SetSRID(ST_GeomFromGeoJSON($2), 4326),
        $3,
        $4,
        TRUE
      )
      RETURNING
        id, name, is_active, radius_meters, allowed_bssids,
        ST_AsGeoJSON(boundary)::json AS geometry,
        created_at
      `,
      [name.trim(), JSON.stringify(geojson_geometry), radius_meters, allowed_bssids]
    );

    return res.status(201).json({
      success:  true,
      message:  `Geofence "${name}" created.`,
      geofence: result.rows[0],
    });
  } catch (err) {
    console.error('[adminGeofence] POST error:', err.message);
    return res.status(500).json({ success: false, message: 'Failed to create geofence.' });
  }
}

/**
 * PATCH /api/admin/geofences/:id
 * Toggles the is_active flag. Allows HR to disable a geofence without deleting it.
 */
async function toggleGeofence(req, res) {
  const { id } = req.params;

  try {
    const result = await pool.query(
      `
      UPDATE geofences
      SET    is_active = NOT is_active
      WHERE  id = $1
      RETURNING id, name, is_active
      `,
      [id]
    );

    if (result.rowCount === 0) {
      return res.status(404).json({ success: false, message: 'Geofence not found.' });
    }

    return res.status(200).json({
      success:  true,
      geofence: result.rows[0],
      message:  `Geofence is now ${result.rows[0].is_active ? 'active' : 'inactive'}.`,
    });
  } catch (err) {
    console.error('[adminGeofence] PATCH error:', err.message);
    return res.status(500).json({ success: false, message: 'Failed to update geofence.' });
  }
}

/**
 * DELETE /api/admin/geofences/:id
 * Permanently deletes a geofence.
 */
async function deleteGeofence(req, res) {
  const { id } = req.params;

  try {
    const result = await pool.query(
      `DELETE FROM geofences WHERE id = $1 RETURNING id`,
      [id]
    );

    if (result.rowCount === 0) {
      return res.status(404).json({ success: false, message: 'Geofence not found.' });
    }

    return res.status(200).json({ success: true, message: 'Geofence deleted successfully.' });
  } catch (err) {
    console.error('[adminGeofence] DELETE error:', err.message);
    return res.status(500).json({ success: false, message: 'Failed to delete geofence.' });
  }
}

module.exports = { getAllGeofences, createGeofence, toggleGeofence, deleteGeofence };
