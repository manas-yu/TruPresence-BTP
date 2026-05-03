// =============================================================================
// db.js — PostgreSQL Connection Pool (using `pg`)
// =============================================================================
// This module creates a single, shared connection pool for the entire app.
// Import `pool` wherever you need to query the database.
//
// Why a pool and not a single client?
//   - A pool reuses connections instead of opening a new TCP connection per
//     query, which is expensive.
//   - pg's Pool is safe to share across async request handlers.
// =============================================================================

'use strict';

const { Pool } = require('pg');
require('dotenv').config();

// ---------------------------------------------------------------------------
// Pool Configuration
// ---------------------------------------------------------------------------
// All values come from environment variables so credentials never live in code.
const pool = new Pool({
  host:     process.env.DB_HOST     || 'localhost',
  port:     parseInt(process.env.DB_PORT || '5432', 10),
  database: process.env.DB_NAME     || 'attendance_db',
  user:     process.env.DB_USER     || 'postgres',
  password: process.env.DB_PASSWORD || '',

  // Maximum number of simultaneous clients in the pool.
  // Tune this based on your Postgres max_connections setting.
  max: 20,

  // Milliseconds a client must sit idle before being released from the pool.
  idleTimeoutMillis: 30_000,

  // Milliseconds to wait before timing out when acquiring a new client.
  connectionTimeoutMillis: 5_000,

  // Keep connections alive to avoid stale-connection errors behind a load balancer.
  keepAlive: true,
});

// ---------------------------------------------------------------------------
// Connection Health Check (runs at startup)
// ---------------------------------------------------------------------------
// We acquire one client immediately to verify the database is reachable and
// that PostGIS is installed.  If this fails, the process exits — there is no
// point starting the HTTP server without a working database.
pool.connect()
  .then((client) => {
    console.log('[DB] ✅  PostgreSQL connection pool established.');

    // Quick sanity-check: confirm PostGIS is available.
    return client
      .query("SELECT PostGIS_Version() AS version")
      .then((res) => {
        console.log(`[DB] ✅  PostGIS version: ${res.rows[0].version}`);
        client.release();
      })
      .catch((err) => {
        client.release();
        // PostGIS is not installed — the spatial queries WILL fail.
        console.error('[DB] ❌  PostGIS extension not found. Run: CREATE EXTENSION postgis;');
        console.error(err.message);
        process.exit(1);
      });
  })
  .catch((err) => {
    console.error('[DB] ❌  Could not connect to PostgreSQL:', err.message);
    process.exit(1);
  });

// ---------------------------------------------------------------------------
// Pool Error Handler
// ---------------------------------------------------------------------------
// Catches errors emitted by idle clients in the pool (e.g. server-side timeout).
pool.on('error', (err) => {
  console.error('[DB] Unexpected idle client error:', err.message);
  // Do NOT exit here — the next query will simply create a new client.
});

module.exports = pool;
