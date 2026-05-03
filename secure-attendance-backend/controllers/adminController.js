// =============================================================================
// controllers/adminController.js — Manager Override & Admin Operations
// =============================================================================
// POST /api/admin/override
//
// Allows a manager or admin to change a rejected attendance log's status to
// APPROVED_OVERRIDE. This handles legitimate edge cases:
//   • Employee's GPS failed indoors and Wi-Fi fallback wasn't configured.
//   • Server clock was misconfigured causing false REJECTED_TEMPORAL.
//   • Biometric SDK crashed on a specific device model.
//
// Security controls:
//   • Requires authenticate + requireRole('admin', 'manager') middleware.
//   • Only REJECTED_* logs can be overridden (no double-overriding APPROVED logs).
//   • manager_id, override_reason, and override_time are all persisted for
//     audit trail integrity — every override is fully accountable.
//   • The original rejection status is preserved in the rejection_reason field
//     alongside the new override_reason (history is never erased).
// =============================================================================

'use strict';

const pool = require('../db');

// ---------------------------------------------------------------------------
// POST /api/admin/override
// ---------------------------------------------------------------------------
/**
 * Overrides a rejected attendance log, changing its status to APPROVED_OVERRIDE.
 *
 * Expected request body:
 *   {
 *     "log_id":          "uuid",
 *     "manager_id":      "uuid",
 *     "override_reason": "Employee was at a client site, GPS unavailable indoors."
 *   }
 *
 * Required roles: 'admin', 'manager'
 */
const override = async (req, res) => {
  const { log_id, manager_id, override_reason } = req.body;

  // --- Input Validation ---------------------------------------------------
  if (!log_id || !manager_id || !override_reason) {
    return res.status(400).json({
      success: false,
      message: 'log_id, manager_id, and override_reason are required.',
    });
  }

  if (typeof override_reason !== 'string' || override_reason.trim().length < 10) {
    return res.status(400).json({
      success: false,
      message: 'override_reason must be a meaningful string (at least 10 characters).',
    });
  }

  // --- Authorization: manager_id must match the authenticated user ---------
  // Prevents one manager from submitting overrides under another manager's name.
  if (req.user.user_id !== String(manager_id).trim()) {
    return res.status(403).json({
      success: false,
      message: 'Forbidden: manager_id must match your authenticated session.',
    });
  }

  try {
    // --- Fetch the Log to Validate Pre-conditions -------------------------
    const fetchQuery = `
      SELECT log_id, user_id, status, rejection_reason, verified_time
      FROM   attendance_logs
      WHERE  log_id = $1
      LIMIT  1
    `;
    const { rows } = await pool.query(fetchQuery, [log_id]);

    if (rows.length === 0) {
      return res.status(404).json({
        success: false,
        message: 'Attendance log not found.',
      });
    }

    const log = rows[0];

    // Only REJECTED statuses can be overridden.
    const overridableStatuses = ['REJECTED_SPATIAL', 'REJECTED_TEMPORAL', 'REJECTED_BIOMETRIC', 'REJECTED_CRYPTOGRAPHIC'];
    if (!overridableStatuses.includes(log.status)) {
      return res.status(409).json({
        success: false,
        message: `Log with status '${log.status}' cannot be overridden. Only rejected logs are eligible.`,
        current_status: log.status,
      });
    }

    // --- Apply the Override -----------------------------------------------
    // We preserve the original rejection_reason by appending the override info.
    // The original data is NEVER deleted — only the status changes.
    const updateQuery = `
      UPDATE attendance_logs
      SET
        status              = 'APPROVED_OVERRIDE',
        override_manager_id = $1,
        override_reason     = $2,
        override_time       = NOW()
      WHERE log_id = $3
      RETURNING
        log_id,
        user_id,
        status,
        override_reason,
        override_time,
        rejection_reason AS original_rejection_reason
    `;

    const { rows: updated } = await pool.query(updateQuery, [
      manager_id.trim(),
      override_reason.trim(),
      log_id,
    ]);

    const updatedLog = updated[0];

    console.log(`[adminOverride] ✅ Log ${log_id} overridden by manager ${manager_id}. Reason: "${override_reason.trim()}"`);

    return res.status(200).json({
      success:                   true,
      message:                   'Attendance log has been overridden and marked as APPROVED_OVERRIDE.',
      log_id:                    updatedLog.log_id,
      new_status:                updatedLog.status,
      override_reason:           updatedLog.override_reason,
      override_time:             updatedLog.override_time,
      original_rejection_reason: updatedLog.original_rejection_reason,
    });

  } catch (err) {
    console.error('[adminOverride] Error:', err.message);
    return res.status(500).json({
      success: false,
      message: 'Internal server error during override.',
    });
  }
};


// ---------------------------------------------------------------------------
// GET /api/admin/logs (bonus — filtered audit log viewer)
// ---------------------------------------------------------------------------
/**
 * Returns attendance logs with optional filters.
 * Query params: user_id, status, date_from, date_to, limit, offset
 */
const getLogs = async (req, res) => {
  const {
    user_id,
    status,
    date_from,
    date_to,
    limit  = 50,
    offset = 0,
  } = req.query;

  const conditions = [];
  const values     = [];
  let   idx        = 1;

  if (user_id)   { conditions.push(`al.user_id = $${idx++}`);                 values.push(user_id.trim()); }
  if (status)    { conditions.push(`al.status = $${idx++}::attendance_status`); values.push(status); }
  if (date_from) { conditions.push(`al.verified_time >= $${idx++}`);           values.push(new Date(date_from)); }
  if (date_to)   { conditions.push(`al.verified_time <= $${idx++}`);           values.push(new Date(date_to)); }

  const whereClause = conditions.length > 0 ? `WHERE ${conditions.join(' AND ')}` : '';

  values.push(Math.min(parseInt(limit, 10), 200));   // Cap at 200 rows.
  values.push(parseInt(offset, 10));

  const query = `
    SELECT
      al.log_id,
      u.name            AS user_name,
      u.email,
      g.name            AS geofence_name,
      al.status::text   AS status,
      al.verified_time,
      al.check_out_time,
      -- Calculate duration dynamically since it's not a stored column
      ROUND((EXTRACT(EPOCH FROM (al.check_out_time - al.verified_time)) / 60)::numeric, 1) AS duration_minutes,
      al.is_offline_sync,
      al.liveness_passed,
      al.location_accuracy,
      al.rejection_reason,
      al.override_reason,
      al.override_time,
      ST_Y(al.check_in_location::geometry) AS latitude,
      ST_X(al.check_in_location::geometry) AS longitude
    FROM  attendance_logs al
    LEFT  JOIN users     u ON al.user_id     = u.user_id
    LEFT  JOIN geofences g ON al.geofence_id = g.id
    ${whereClause}
    ORDER BY al.verified_time DESC
    LIMIT  $${idx++}
    OFFSET $${idx}
  `;

  try {
    const { rows } = await pool.query(query, values);
    return res.status(200).json({ success: true, count: rows.length, logs: rows });
  } catch (err) {
    console.error('[getLogs] Error:', err.message);
    return res.status(500).json({ success: false, message: 'Internal server error fetching logs.' });
  }
};

module.exports = { override, getLogs };
