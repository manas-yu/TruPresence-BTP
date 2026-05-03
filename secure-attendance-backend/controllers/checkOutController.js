// =============================================================================
// controllers/checkOutController.js — Automated Check-Out Engine
// =============================================================================
// POST /api/check-out
//
// Called silently by the Android Geofence EXIT API when the OS detects the
// user has left the geofence boundary. The app fires this in the background —
// the employee does not need to manually tap anything.
//
// Security notes:
//   - Requires a valid session Bearer token (authMiddleware).
//   - The log_id must belong to the authenticated user (ownership check).
//   - Check-out time must be AFTER the original check-in verified_time.
//   - A log can only be checked out once (idempotency guard).
//   - Only APPROVED* statuses can be checked out (cannot check out a rejection).
// =============================================================================

'use strict';

const pool = require('../db');

// ---------------------------------------------------------------------------
// POST /api/check-out
// ---------------------------------------------------------------------------
/**
 * Records the check-out time for an existing approved attendance log.
 *
 * Expected request body:
 *   {
 *     "user_id":          "uuid",
 *     "log_id":           "uuid",     ← The attendance_logs.log_id to update.
 *     "exit_timestamp":   1716000000000  ← Unix ms (device time of geofence exit).
 *   }
 */
const checkOut = async (req, res) => {
  const { user_id, log_id, exit_timestamp } = req.body;

  // --- Input Validation ---------------------------------------------------
  if (!user_id || !log_id || !exit_timestamp) {
    return res.status(400).json({
      success: false,
      message: 'user_id, log_id, and exit_timestamp are required.',
    });
  }

  const exitTime = new Date(exit_timestamp);
  if (isNaN(exitTime.getTime())) {
    return res.status(400).json({
      success: false,
      message: 'exit_timestamp is not a valid timestamp (provide Unix ms or ISO string).',
    });
  }

  // --- Authorization Guard: User can only check out their OWN logs ---------
  if (req.user.user_id !== String(user_id).trim()) {
    return res.status(403).json({
      success: false,
      message: 'Forbidden: you can only check out your own attendance records.',
    });
  }

  try {
    // --- Fetch the Existing Log -------------------------------------------
    // Verify ownership, status eligibility, and idempotency in one query.
    const fetchQuery = `
      SELECT log_id, user_id, status, verified_time, check_out_time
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

    // Ownership check (belt-and-suspenders — also checked via session token above).
    if (log.user_id !== String(user_id).trim()) {
      return res.status(403).json({
        success: false,
        message: 'Forbidden: this attendance log does not belong to you.',
      });
    }

    // Idempotency: already checked out — return success without updating again.
    if (log.check_out_time !== null) {
      return res.status(200).json({
        success:         true,
        message:         'Already checked out. No changes made.',
        log_id:          log.log_id,
        check_out_time:  log.check_out_time,
      });
    }

    // Only approved statuses can be checked out (no point checking out a rejection).
    const approvedStatuses = ['APPROVED', 'APPROVED_OFFLINE', 'APPROVED_WIFI_FALLBACK', 'APPROVED_OVERRIDE'];
    if (!approvedStatuses.includes(log.status)) {
      return res.status(409).json({
        success: false,
        message: `Cannot check out a log with status '${log.status}'. Only approved check-ins can be closed.`,
      });
    }

    // Temporal sanity: exit time must be AFTER the original check-in.
    if (exitTime <= new Date(log.verified_time)) {
      return res.status(400).json({
        success: false,
        message: 'exit_timestamp must be after the original check-in verified_time.',
        verified_time:   log.verified_time,
        exit_timestamp:  exitTime.toISOString(),
      });
    }

    // --- Update the Log ---------------------------------------------------
    const updateQuery = `
      UPDATE attendance_logs
      SET    check_out_time = $1
      WHERE  log_id         = $2
      RETURNING log_id, verified_time, check_out_time,
        EXTRACT(EPOCH FROM (check_out_time - verified_time)) / 60 AS duration_minutes
    `;

    const { rows: updated } = await pool.query(updateQuery, [exitTime.toISOString(), log_id]);
    const updatedLog = updated[0];

    console.log(`[checkOut] ✅ Check-out recorded — log_id: ${log_id}, duration: ${parseFloat(updatedLog.duration_minutes).toFixed(1)} min`);

    return res.status(200).json({
      success:          true,
      message:          'Check-out recorded successfully.',
      log_id:           updatedLog.log_id,
      check_in_time:    updatedLog.verified_time,
      check_out_time:   updatedLog.check_out_time,
      duration_minutes: parseFloat(updatedLog.duration_minutes).toFixed(1),
    });

  } catch (err) {
    console.error('[checkOut] Error:', err.message);
    return res.status(500).json({
      success: false,
      message: 'Internal server error during check-out.',
    });
  }
};

module.exports = { checkOut };
