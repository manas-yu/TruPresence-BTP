'use strict';

// =============================================================================
// controllers/adminStatsController.js — Dashboard Analytics
// =============================================================================
// GET /api/admin/stats  — Aggregated metrics for the dashboard stat cards
// GET /api/admin/users  — User list for the Users page
// =============================================================================

const pool = require('../db');

/**
 * GET /api/admin/stats
 * Returns aggregated KPIs computed in a single SQL pass.
 */
async function getStats(req, res) {
  try {
    const [statsResult, recentResult] = await Promise.all([

      // ── Aggregate KPIs ────────────────────────────────────────────────────
      pool.query(`
        SELECT
          COUNT(*) FILTER (
            WHERE status::text LIKE 'APPROVED%'
            AND   DATE(verified_time) = CURRENT_DATE
          )::int                                                   AS checkins_today,

          COUNT(*) FILTER (
            WHERE status::text LIKE 'REJECTED%'
            AND   DATE(verified_time) = CURRENT_DATE
          )::int                                                   AS rejected_today,

          COUNT(DISTINCT user_id) FILTER (
            WHERE status::text LIKE 'APPROVED%'
            AND   DATE(verified_time) = CURRENT_DATE
          )::int                                                   AS employees_present_today,

          COUNT(*) FILTER (WHERE status::text LIKE 'REJECTED%')::int    AS total_rejected,
          COUNT(*) FILTER (WHERE status::text = 'APPROVED_OVERRIDE')::int AS total_overrides,
          COUNT(*)::int                                                   AS total_checkins_all_time,

          COUNT(*) FILTER (WHERE status::text = 'REJECTED_SPATIAL')::int     AS rejected_spatial,
          COUNT(*) FILTER (WHERE status::text = 'REJECTED_TEMPORAL')::int    AS rejected_temporal,
          COUNT(*) FILTER (WHERE status::text = 'REJECTED_BIOMETRIC')::int   AS rejected_biometric,
          COUNT(*) FILTER (WHERE status::text = 'REJECTED_CRYPTOGRAPHIC')::int AS rejected_cryptographic

        FROM attendance_logs
      `),

      // ── 5 Most Recent Flagged Attempts ─────────────────────────────────
      // Defensive query — only uses columns guaranteed to exist.
      pool.query(`
        SELECT
          al.log_id,
          u.name        AS user_name,
          u.email,
          al.status::text AS status,
          al.verified_time,
          g.name        AS geofence_name
        FROM      attendance_logs al
        JOIN      users     u ON al.user_id     = u.user_id
        LEFT JOIN geofences g ON al.geofence_id = g.id
        WHERE al.status::text LIKE 'REJECTED%'
        ORDER BY al.verified_time DESC
        LIMIT 5
      `),
    ]);

    return res.status(200).json({
      success:       true,
      stats:         statsResult.rows[0],
      recent_flags:  recentResult.rows,
    });

  } catch (err) {
    console.error('[adminStats] SQL error:', err.message);
    console.error('[adminStats] Detail:', err.detail ?? err.hint ?? '');
    return res.status(500).json({
      success: false,
      message: 'Failed to fetch stats.',
      detail:  process.env.NODE_ENV === 'development' ? err.message : undefined,
    });
  }
}


/**
 * GET /api/admin/users
 * Returns all registered users with their device binding status.
 */
async function getUsers(req, res) {
  try {
    const result = await pool.query(`
      SELECT
        user_id,
        name,
        email,
        role,
        device_public_key IS NOT NULL                        AS device_bound,
        LEFT(device_public_key, 30)                         AS key_preview,
        (
          SELECT COUNT(*)::int
          FROM   attendance_logs al
          WHERE  al.user_id = u.user_id
          AND    status::text LIKE 'APPROVED%'
        )                                                    AS total_checkins,
        (
          SELECT MAX(verified_time)
          FROM   attendance_logs al
          WHERE  al.user_id = u.user_id
          AND    status::text LIKE 'APPROVED%'
        )                                                    AS last_seen,
        created_at
      FROM users u
      ORDER BY name
    `);

    return res.status(200).json({
      success: true,
      count:   result.rowCount,
      users:   result.rows,
    });
  } catch (err) {
    console.error('[adminStats] users error:', err.message);
    return res.status(500).json({ success: false, message: 'Failed to fetch users.' });
  }
}

module.exports = { getStats, getUsers };
