-- =============================================================================
-- migrations/phase6_enum_and_schema_updates.sql
-- =============================================================================
-- Adds missing attendance_status enum values and schema columns that were
-- added in Phase 2 but not reflected in the original db.sql.
-- Run once: psql -U postgres -d attendance_db -f migrations/phase6_enum_and_schema_updates.sql
-- =============================================================================

-- ---------------------------------------------------------------------------
-- 1. Extend attendance_status enum with Phase 2 values
-- ---------------------------------------------------------------------------
-- PostgreSQL requires ALTER TYPE ... ADD VALUE for each missing label.
-- IF NOT EXISTS prevents errors on re-runs.

ALTER TYPE attendance_status ADD VALUE IF NOT EXISTS 'REJECTED_CRYPTOGRAPHIC';
ALTER TYPE attendance_status ADD VALUE IF NOT EXISTS 'APPROVED_OFFLINE';
ALTER TYPE attendance_status ADD VALUE IF NOT EXISTS 'APPROVED_WIFI_FALLBACK';
ALTER TYPE attendance_status ADD VALUE IF NOT EXISTS 'APPROVED_OVERRIDE';

-- ---------------------------------------------------------------------------
-- 2. Add Phase 2 columns to attendance_logs (safe — IF NOT EXISTS)
-- ---------------------------------------------------------------------------

ALTER TABLE attendance_logs
  ADD COLUMN IF NOT EXISTS is_offline_sync   BOOLEAN     NOT NULL DEFAULT FALSE,
  ADD COLUMN IF NOT EXISTS check_out_time    TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS override_manager_id TEXT,
  ADD COLUMN IF NOT EXISTS override_reason   TEXT,
  ADD COLUMN IF NOT EXISTS override_time     TIMESTAMPTZ;

-- ---------------------------------------------------------------------------
-- 3. Add Phase 2 columns to users table
-- ---------------------------------------------------------------------------

ALTER TABLE users
  ADD COLUMN IF NOT EXISTS device_public_key  TEXT,
  ADD COLUMN IF NOT EXISTS biometric_reference JSONB;

-- ---------------------------------------------------------------------------
-- 4. Add Phase 2 columns to geofences table
-- ---------------------------------------------------------------------------

ALTER TABLE geofences
  ADD COLUMN IF NOT EXISTS allowed_bssids  TEXT[],
  ADD COLUMN IF NOT EXISTS radius_meters   DECIMAL(10,2);

-- ---------------------------------------------------------------------------
-- Done
-- ---------------------------------------------------------------------------
-- Verify with: SELECT enum_range(NULL::attendance_status);
