-- =============================================================================
-- PHASE 2 MIGRATION — Enterprise Zero-Trust Upgrades
-- =============================================================================
-- Run ONCE against your existing Phase 1 database.
-- Example: psql -U postgres -d attendance_db -f migrations/phase2.sql
--
-- This migration is ADDITIVE — it does not drop or alter existing data.
-- All new columns have safe defaults so existing rows are unaffected.
-- =============================================================================

BEGIN;

-- ---------------------------------------------------------------------------
-- 1. EXTEND THE attendance_status ENUM
-- ---------------------------------------------------------------------------
-- PostgreSQL requires each ADD VALUE to be a separate statement.
-- IF NOT EXISTS prevents errors if this migration is re-run accidentally.

ALTER TYPE attendance_status ADD VALUE IF NOT EXISTS 'APPROVED_OFFLINE';
    -- Device was offline; timestamp trusted because hardware-signed by enclave.

ALTER TYPE attendance_status ADD VALUE IF NOT EXISTS 'APPROVED_WIFI_FALLBACK';
    -- GPS failed but the device's Wi-Fi BSSID matched the geofence whitelist.

ALTER TYPE attendance_status ADD VALUE IF NOT EXISTS 'APPROVED_OVERRIDE';
    -- A manager manually overrode a previously rejected log.

-- NOTE: New enum values are visible after the transaction commits in PG < 12.
-- If you are on PG 11 or older, run each ALTER TYPE in a separate transaction.

-- ---------------------------------------------------------------------------
-- 2. UPDATE users TABLE — Device Public Key
-- ---------------------------------------------------------------------------
-- Stores the RSA-2048 or ECDSA-P256 public key exported from the Android
-- Keystore hardware enclave (StrongBox / TEE).
-- NULL means the user has not yet bound a device (binding is optional in Phase 2
-- but can be made mandatory by the application layer).
ALTER TABLE users
    ADD COLUMN IF NOT EXISTS device_public_key TEXT DEFAULT NULL;

-- Optional: index for fast look-up by bound key (useful for key rotation audits).
CREATE INDEX IF NOT EXISTS idx_users_device_key
    ON users(device_public_key)
    WHERE device_public_key IS NOT NULL;


-- ---------------------------------------------------------------------------
-- 3. UPDATE geofences TABLE — Wi-Fi BSSID Whitelist
-- ---------------------------------------------------------------------------
-- An array of MAC addresses (e.g. '{'AA:BB:CC:DD:EE:FF', '11:22:33:44:55:66'}')
-- representing the Wi-Fi access points that physically reside inside this zone.
-- Used for indoor micro-location fallback when GPS is unreliable.
ALTER TABLE geofences
    ADD COLUMN IF NOT EXISTS allowed_bssids TEXT[] DEFAULT '{}';

COMMENT ON COLUMN geofences.allowed_bssids IS
    'Whitelist of Wi-Fi BSSID MAC addresses whose presence confirms the user is inside this geofence.';


-- ---------------------------------------------------------------------------
-- 4. UPDATE attendance_logs TABLE
-- ---------------------------------------------------------------------------

-- check_out_time: set by the Android Geofence EXIT event (automated check-out).
ALTER TABLE attendance_logs
    ADD COLUMN IF NOT EXISTS check_out_time TIMESTAMPTZ DEFAULT NULL;

-- is_offline_sync: TRUE when the log was created while the device had no network,
-- and was forwarded to the server after connectivity was restored.
ALTER TABLE attendance_logs
    ADD COLUMN IF NOT EXISTS is_offline_sync BOOLEAN NOT NULL DEFAULT FALSE;

-- override_manager_id: FK to the manager who applied APPROVED_OVERRIDE.
ALTER TABLE attendance_logs
    ADD COLUMN IF NOT EXISTS override_manager_id UUID REFERENCES users(user_id) ON DELETE SET NULL DEFAULT NULL;

-- override_reason: Human-readable justification entered by the manager.
ALTER TABLE attendance_logs
    ADD COLUMN IF NOT EXISTS override_reason TEXT DEFAULT NULL;

-- override_time: Server timestamp when the override was applied.
ALTER TABLE attendance_logs
    ADD COLUMN IF NOT EXISTS override_time TIMESTAMPTZ DEFAULT NULL;

-- Index for fast look-up of offline syncs (useful for batch reconciliation).
CREATE INDEX IF NOT EXISTS idx_attendance_offline_sync
    ON attendance_logs(is_offline_sync)
    WHERE is_offline_sync = TRUE;


-- ---------------------------------------------------------------------------
-- 5. NEW TABLE: continuous_tracking
-- ---------------------------------------------------------------------------
-- Records periodic heartbeat GPS pings from employees who are on-campus.
-- This creates an immutable spatial timeline proving the user remained on-site.
-- The mobile app posts to /api/heartbeat every N minutes.
CREATE TABLE IF NOT EXISTS continuous_tracking (
    track_id       UUID          PRIMARY KEY DEFAULT uuid_generate_v4(),

    -- FK to the user being tracked.
    user_id        UUID          NOT NULL REFERENCES users(user_id) ON DELETE CASCADE,

    -- FK to the geofence the user is expected to remain inside.
    geofence_id    UUID          NOT NULL REFERENCES geofences(id) ON DELETE CASCADE,

    -- The GPS coordinate at this heartbeat moment.
    current_location geometry(POINT, 4326) NOT NULL,

    -- The device timestamp of this ping (not the server receive time).
    -- Server receive time is recorded automatically via created_at.
    device_timestamp TIMESTAMPTZ  NOT NULL DEFAULT NOW(),

    -- Whether PostGIS confirmed the point was inside the geofence at this moment.
    -- FALSE means the user may have stepped outside (proximity alert candidate).
    is_inside      BOOLEAN       NOT NULL DEFAULT TRUE,

    -- Server-authoritative receive timestamp.
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT NOW()
);

-- ★ GiST spatial index on current_location for fast range queries.
CREATE INDEX IF NOT EXISTS idx_tracking_location
    ON continuous_tracking USING GIST (current_location);

-- B-Tree indexes for common filter patterns.
CREATE INDEX IF NOT EXISTS idx_tracking_user_id
    ON continuous_tracking(user_id);

CREATE INDEX IF NOT EXISTS idx_tracking_geofence_id
    ON continuous_tracking(geofence_id);

CREATE INDEX IF NOT EXISTS idx_tracking_device_timestamp
    ON continuous_tracking(device_timestamp DESC);

COMMIT;

-- =============================================================================
-- END OF PHASE 2 MIGRATION
-- =============================================================================
