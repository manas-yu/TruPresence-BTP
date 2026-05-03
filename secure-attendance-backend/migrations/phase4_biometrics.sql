-- Phase 4: Zero-Trust Biometrics
-- Adds the biometric_reference column to store the 128D mathematical array (Facial Encoding).
-- We use JSONB to store the Float Array since we don't have pgvector installed.
-- The raw image is NEVER stored in the database.

ALTER TABLE users 
ADD COLUMN IF NOT EXISTS biometric_reference JSONB;
