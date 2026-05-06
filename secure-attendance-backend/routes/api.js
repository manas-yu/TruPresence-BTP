// =============================================================================
// routes/api.js — PHASE 2 Express Router
// =============================================================================
// All API routes for the Secure Attendance System.
// Middleware is applied at the route level for fine-grained access control.
//
// Route map:
//   PUBLIC
//     POST   /api/auth/login              → Login, returns session JWT
//     GET    /api/health                  → Health probe
//
//   AUTHENTICATED (requires Bearer session JWT)
//     POST   /api/auth/bind-device        → Register hardware public key
//     POST   /api/auth/unbind-device      → Remove hardware public key
//     POST   /api/check-in               → 5-Gate Zero-Trust check-in engine
//     POST   /api/check-out              → Automated geofence-exit check-out
//     POST   /api/heartbeat              → Continuous location verification
//
//   ADMIN / MANAGER (requires Bearer + role: 'admin' or 'manager')
//     POST   /api/admin/override          → Manager override on rejected logs
//     GET    /api/admin/logs              → Filtered audit log viewer
// =============================================================================

'use strict';

const express = require('express');
const router  = express.Router();

// --- Controllers ---
const { login }               = require('../controllers/authController');
const { checkIn }             = require('../controllers/attendanceController');
const { checkOut }            = require('../controllers/checkOutController');
const { heartbeat }           = require('../controllers/heartbeatController');
const { bindDevice,
        unbindDevice }        = require('../controllers/deviceController');
const { override, getLogs }   = require('../controllers/adminController');
const { listGeofences }       = require('../controllers/geofenceController');
const { getAllGeofences,
        createGeofence,
        toggleGeofence,
        deleteGeofence }      = require('../controllers/adminGeofenceController');
const { getStats,
        getUsers }            = require('../controllers/adminStatsController');
const { createUser, unbindUserDevice }          = require('../controllers/adminUserController');

// --- Middleware ---
const { authenticate }        = require('../middleware/authMiddleware');
const { requireRole }         = require('../middleware/roleMiddleware');


// ===========================================================================
// PUBLIC ROUTES
// ===========================================================================

/**
 * GET /api/health
 * Load-balancer / readiness probe.
 */
router.get('/health', (req, res) => {
  res.status(200).json({
    status:  'ok',
    service: 'TruPresence Secure Attendance API',
    phase:   2,
    time:    new Date().toISOString(),
  });
});

/**
 * POST /api/auth/login
 * Validates credentials → returns session JWT.
 * Body: { email, password }
 */
router.post('/auth/login', login);


// ===========================================================================
// AUTHENTICATED ROUTES
// ===========================================================================

/**
 * POST /api/auth/bind-device
 * Registers the device's hardware-backed public key.
 * Body: { user_id, device_public_key }
 */
router.post('/auth/bind-device', authenticate, bindDevice);

/**
 * POST /api/auth/unbind-device
 * Removes the device binding (lost/replaced device).
 * Body: { user_id }
 */
router.post('/auth/unbind-device', authenticate, unbindDevice);

/**
 * POST /api/check-in
 * The 5-Gate Zero-Trust check-in engine.
 * Body: { token: "<signed-JWT-with-full-payload>" }
 * Header: Authorization: Bearer <session-token>
 */
router.post('/check-in', authenticate, checkIn);

/**
 * POST /api/check-out
 * Records geofence-exit time. Triggered by Android Geofence EXIT event.
 * Body: { user_id, log_id, exit_timestamp }
 */
router.post('/check-out', authenticate, checkOut);

/**
 * POST /api/heartbeat
 * Continuous location ping — proves the user remained on-campus.
 * Body: { user_id, geofence_id, latitude, longitude }
 */
router.post('/heartbeat', authenticate, heartbeat);

/**
 * GET /api/logs
 * Fetches the authenticated user's own attendance history.
 * Query: ?limit=10
 */
router.get('/logs', authenticate, require('../controllers/attendanceController').getMyLogs);

/**
 * GET /api/geofences
 * Lists active geofences with centroid lat/lon + radius.
 * Used by the mobile app to populate the geofence selector and
 * to register the Android OS-level EXIT geofence after check-in.
 * Query: ?active_only=true (default) | false
 */
router.get('/geofences', authenticate, listGeofences);


// ===========================================================================
// ADMIN / MANAGER ROUTES
// ===========================================================================

/**
 * POST /api/admin/override
 * Converts a rejected log to APPROVED_OVERRIDE with audit trail.
 * Body: { log_id, manager_id, override_reason }
 * Roles: admin, manager
 */
router.post('/admin/override', authenticate, requireRole('admin', 'manager'), override);

/**
 * GET /api/admin/logs
 * Filtered paginated audit log viewer.
 * Query params: user_id, status, date_from, date_to, limit, offset
 */
router.get('/admin/logs', authenticate, requireRole('admin', 'manager'), getLogs);

/**
 * GET  /api/admin/geofences   — All geofences as GeoJSON (for Leaflet map)
 * POST /api/admin/geofences   — Create from drawn Leaflet polygon
 * PATCH /api/admin/geofences/:id — Toggle active/inactive
 * DELETE /api/admin/geofences/:id — Permanently delete a geofence
 */
router.get('/admin/geofences',      authenticate, requireRole('admin', 'manager'), getAllGeofences);
router.post('/admin/geofences',     authenticate, requireRole('admin', 'manager'), createGeofence);
router.patch('/admin/geofences/:id',authenticate, requireRole('admin', 'manager'), toggleGeofence);
router.delete('/admin/geofences/:id',authenticate, requireRole('admin', 'manager'), deleteGeofence);

/**
 * GET /api/admin/stats  — Dashboard KPI cards
 * GET /api/admin/users  — User list with device binding status
 * POST /api/admin/users — Create new user
 * POST /api/admin/users/:userId/unbind - Admin device unbind
 */
router.get('/admin/stats', authenticate, requireRole('admin', 'manager'), getStats);
router.get('/admin/users', authenticate, requireRole('admin', 'manager'), getUsers);
router.post('/admin/users', authenticate, requireRole('admin', 'manager'), createUser);
router.post('/admin/users/:userId/unbind', authenticate, requireRole('admin', 'manager'), unbindUserDevice);

module.exports = router;
