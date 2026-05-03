-- =============================================================================
-- SECURE MOBILE ATTENDANCE SYSTEM — DATABASE SCHEMA
-- Phase 1 | Zero-Trust Architecture
-- =============================================================================
-- Prerequisites: PostgreSQL with PostGIS extension installed.
-- Run this file once against your target database.
-- Example: psql -U postgres -d attendance_db -f db.sql
-- =============================================================================


-- ---------------------------------------------------------------------------
-- 0. EXTENSIONS
-- ---------------------------------------------------------------------------

-- Enable the PostGIS extension. This gives us spatial geometry types
-- (POINT, POLYGON, etc.) and spatial functions (ST_Contains, ST_DWithin…).
-- It MUST be enabled before creating any geometry columns.
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";   -- for gen_random_uuid() / uuid_generate_v4()
CREATE EXTENSION IF NOT EXISTS postgis;       -- spatial types & functions


-- ---------------------------------------------------------------------------
-- 1. ENUM TYPES
-- ---------------------------------------------------------------------------

-- Represents the final verdict of a check-in attempt.
-- APPROVED          — All four Zero-Trust gates passed.
-- REJECTED_SPATIAL  — User's GPS coordinate was outside the geofence polygon.
-- REJECTED_TEMPORAL — The ntp_timestamp deviated > 10 s from server time (replay/time-travel attack).
-- REJECTED_BIOMETRIC— Liveness check reported as failed by the mobile client.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_type WHERE typname = 'attendance_status') THEN
        CREATE TYPE attendance_status AS ENUM (
            'APPROVED',
            'REJECTED_SPATIAL',
            'REJECTED_TEMPORAL',
            'REJECTED_BIOMETRIC'
        );
    END IF;
END$$;


-- ---------------------------------------------------------------------------
-- 2. USERS TABLE
-- ---------------------------------------------------------------------------

-- Stores registered system users (employees, admins, guards…).
-- Passwords are stored as bcrypt hashes — NEVER plain-text.
CREATE TABLE IF NOT EXISTS users (
    user_id       UUID          PRIMARY KEY DEFAULT uuid_generate_v4(),
    name          VARCHAR(255)  NOT NULL,
    role          VARCHAR(50)   NOT NULL DEFAULT 'employee',  -- e.g. 'employee', 'admin'
    email         VARCHAR(255)  UNIQUE NOT NULL,
    password_hash TEXT          NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW(),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);

-- Index on email for fast login look-ups.
CREATE INDEX IF NOT EXISTS idx_users_email ON users(email);


-- ---------------------------------------------------------------------------
-- 3. GEOFENCES TABLE
-- ---------------------------------------------------------------------------

-- Each geofence defines a permitted attendance zone as a PostGIS POLYGON.
-- SRID 4326 = WGS-84, the same datum used by GPS / Google Maps.
--
-- The boundary column stores the exact polygon that encloses the office/site.
-- Example WKT: POLYGON((lon1 lat1, lon2 lat2, lon3 lat3, lon1 lat1))
CREATE TABLE IF NOT EXISTS geofences (
    id          UUID          PRIMARY KEY DEFAULT uuid_generate_v4(),
    name        VARCHAR(255)  NOT NULL,
    description TEXT,
    -- geometry(POLYGON, 4326) — a closed ring of WGS-84 coordinates.
    boundary    geometry(POLYGON, 4326) NOT NULL,
    is_active   BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);

-- GiST spatial index on boundary.
-- This makes ST_Contains / ST_DWithin queries dramatically faster.
CREATE INDEX IF NOT EXISTS idx_geofences_boundary
    ON geofences USING GIST (boundary);


-- ---------------------------------------------------------------------------
-- 4. ATTENDANCE LOGS TABLE
-- ---------------------------------------------------------------------------

-- Immutable audit trail of EVERY check-in attempt (approved AND rejected).
-- Zero-Trust principle: we log everything so we can forensically audit
-- suspicious patterns (repeated temporal rejections = time-travel attacks).
CREATE TABLE IF NOT EXISTS attendance_logs (
    log_id              UUID              PRIMARY KEY DEFAULT uuid_generate_v4(),

    -- FK → users.user_id. SET NULL so logs survive if a user is deleted.
    user_id             UUID              REFERENCES users(user_id) ON DELETE SET NULL,

    -- FK → geofences.id. Which zone was the user claiming to be in?
    geofence_id         UUID              REFERENCES geofences(id) ON DELETE SET NULL,

    -- The raw GPS coordinate submitted by the mobile app.
    -- geometry(POINT, 4326) — longitude/latitude in WGS-84.
    check_in_location   geometry(POINT, 4326) NOT NULL,

    -- GPS horizontal accuracy reported by the device (in meters).
    -- High values (> 50 m) can indicate GPS spoofing or indoor conditions.
    location_accuracy   DECIMAL(10, 2),

    -- The server-authoritative timestamp written AT THE MOMENT we process
    -- the request — not the client-supplied time. This is the source of truth.
    verified_time       TIMESTAMPTZ       NOT NULL DEFAULT NOW(),

    -- The NTP timestamp sent by the mobile app (used for temporal comparison).
    client_ntp_time     TIMESTAMPTZ,

    -- Did the on-device liveness / face-anti-spoofing SDK pass?
    liveness_passed     BOOLEAN           NOT NULL DEFAULT FALSE,

    -- The Zero-Trust verdict for this attempt.
    status              attendance_status NOT NULL,

    -- Optional rejection detail message for debugging / HR review.
    rejection_reason    TEXT,

    -- Raw JWT payload hash (SHA-256 hex) for non-repudiation evidence.
    payload_hash        TEXT,

    created_at          TIMESTAMPTZ       NOT NULL DEFAULT NOW()
);

-- ★ GiST spatial index on check_in_location (required by the spec).
-- Allows fast "find all logs within N metres of a point" queries.
CREATE INDEX IF NOT EXISTS idx_attendance_location
    ON attendance_logs USING GIST (check_in_location);

-- B-Tree indexes for common filter queries.
CREATE INDEX IF NOT EXISTS idx_attendance_user_id
    ON attendance_logs(user_id);

CREATE INDEX IF NOT EXISTS idx_attendance_geofence_id
    ON attendance_logs(geofence_id);

CREATE INDEX IF NOT EXISTS idx_attendance_verified_time
    ON attendance_logs(verified_time DESC);

CREATE INDEX IF NOT EXISTS idx_attendance_status
    ON attendance_logs(status);


-- ---------------------------------------------------------------------------
-- 5. SEED DATA (for local development / testing only)
-- ---------------------------------------------------------------------------
-- Remove this section before deploying to production.

-- Insert a sample geofence (approximate bounding box of a city block).
-- In production, HR/admin inserts geofences via an admin API.
INSERT INTO geofences (name, description, boundary)
VALUES (
    'HQ Office Building',
    'Main company headquarters geofence',
    ST_GeomFromText(
        'POLYGON((77.5940 12.9716, 77.5950 12.9716, 77.5950 12.9726, 77.5940 12.9726, 77.5940 12.9716))',
        4326
    )
) ON CONFLICT DO NOTHING;

-- =============================================================================
-- END OF SCHEMA
-- =============================================================================
