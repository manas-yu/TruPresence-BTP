// =============================================================================
// middleware/roleMiddleware.js — Role-Based Access Control (RBAC)
// =============================================================================
// Provides a factory function `requireRole(...roles)` that returns an Express
// middleware which checks req.user.role (populated by authMiddleware) against
// the list of permitted roles.
//
// Usage:
//   router.post('/admin/override', authenticate, requireRole('admin', 'manager'), handler);
// =============================================================================

'use strict';

/**
 * Returns an Express middleware that allows only users whose role is in `roles`.
 *
 * @param  {...string} roles - One or more permitted role strings.
 * @returns {Function}       - Express middleware function.
 */
const requireRole = (...roles) => (req, res, next) => {
  // req.user is populated by authMiddleware.authenticate.
  // If this middleware is used without authenticate first, it will fail safely.
  if (!req.user || !req.user.role) {
    return res.status(401).json({
      success: false,
      message: 'Authentication required.',
    });
  }

  if (!roles.includes(req.user.role)) {
    return res.status(403).json({
      success: false,
      message: `Access denied. Required role(s): ${roles.join(', ')}. Your role: ${req.user.role}.`,
    });
  }

  next();
};

module.exports = { requireRole };
