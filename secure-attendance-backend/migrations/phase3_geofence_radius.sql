-- =============================================================================
-- migrations/phase3_geofence_radius.sql
-- =============================================================================
-- Adds radius_meters to the geofences table.
-- Used by the Android Geofencing API (which works with circles, not polygons).
-- The app reads this value from GET /api/geofences and passes it to
-- GeofencingClient to register an EXIT geofence.
--
-- Default: 200 metres — adjust per geofence as needed.
-- =============================================================================

ALTER TABLE geofences
  ADD COLUMN IF NOT EXISTS radius_meters INTEGER NOT NULL DEFAULT 200;

-- Update your specific geofences as needed, e.g.:
-- UPDATE geofences SET radius_meters = 150 WHERE name = 'HQ Office Building';

-- Verify:
SELECT id, name, radius_meters FROM geofences;
