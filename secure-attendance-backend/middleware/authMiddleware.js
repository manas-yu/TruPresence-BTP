// =============================================================================
// middleware/authMiddleware.js — JWT Request Authentication
// =============================================================================
// Protects routes that require an authenticated user session (e.g. check-in).
// Extracts the Bearer token from the Authorization header, verifies it, and
// attaches the decoded payload to req.user for downstream handlers.
// =============================================================================

'use strict';

const jwt = require('jsonwebtoken');

/**
 * Express middleware: validates the session JWT in the Authorization header.
 *
 * Usage:
 *   router.post('/check-in', authenticate, attendanceController.checkIn);
 *
 * The check-in route does its OWN inner JWT verification of the mobile payload,
 * but this outer middleware ensures the HTTP request itself comes from a
 * properly logged-in user (i.e. the user has a valid session token from login).
 */
const authenticate = (req, res, next) => {
  const authHeader = req.headers['authorization'];

  // Authorization header must be present and follow "Bearer <token>" format.
  if (!authHeader || !authHeader.startsWith('Bearer ')) {
    return res.status(401).json({
      success: false,
      message: 'Authorization header is missing or malformed. Expected: Bearer <token>',
    });
  }

  const token = authHeader.split(' ')[1];

  try {
    // Verify using the same secret that signed the login JWT.
    const decoded = jwt.verify(token, process.env.JWT_SECRET, {
      algorithms: ['HS256'],
    });

    // Attach the decoded claims to the request for downstream use.
    req.user = {
      user_id: decoded.user_id,
      role:    decoded.role,
    };

    next();

  } catch (err) {
    const status  = err.name === 'TokenExpiredError' ? 401 : 403;
    const message = err.name === 'TokenExpiredError'
      ? 'Session token has expired. Please log in again.'
      : 'Invalid session token.';

    return res.status(status).json({
      success:    false,
      message,
      error_code: err.name,
    });
  }
};

module.exports = { authenticate };
