// =============================================================================
// server.js — Express Application Entry Point
// =============================================================================
// Bootstraps the HTTP server with:
//   • Security-conscious middleware (CORS, JSON body parsing with size limits)
//   • All API routes mounted under /api
//   • A global error handler
//   • Graceful shutdown on SIGTERM / SIGINT
// =============================================================================

'use strict';

// Load environment variables FIRST — before any other module reads process.env.
require('dotenv').config();

const express = require('express');
const cors    = require('cors');

// Import the database pool.  This also runs the connection health check.
const pool    = require('./db');

// Run Phase 4 migration automatically.
pool.query('ALTER TABLE users ADD COLUMN IF NOT EXISTS biometric_reference JSONB;').catch(err => {
  console.error('[Migration] Failed to add biometric_reference column:', err.message);
});

// Import routes.
const apiRouter = require('./routes/api');

// ---------------------------------------------------------------------------
// App Instantiation
// ---------------------------------------------------------------------------
const app  = express();
const PORT = parseInt(process.env.PORT || '5000', 10);


// ---------------------------------------------------------------------------
// Security: CORS Configuration
// ---------------------------------------------------------------------------
// In production, restrict origins to your known front-end / mobile API gateway
// domains.  Never allow '*' in production — it opens the API to any website.
const allowedOrigins = process.env.ALLOWED_ORIGINS
  ? process.env.ALLOWED_ORIGINS.split(',').map((o) => o.trim())
  : [];  // Empty array = block all cross-origin requests in production.

const corsOptions = {
  origin: (origin, callback) => {
    // Allow requests with no origin (e.g. Postman, server-to-server, or mobile apps).
    if (!origin) return callback(null, true);

    // In development, allow all origins for convenience.
    if (process.env.NODE_ENV === 'development') return callback(null, true);

    if (allowedOrigins.includes(origin)) {
      callback(null, true);
    } else {
      callback(new Error(`CORS policy: origin '${origin}' is not allowed.`));
    }
  },
  methods:            ['GET', 'POST', 'PUT', 'DELETE', 'OPTIONS'],
  allowedHeaders:     ['Content-Type', 'Authorization'],
  credentials:        true,
  optionsSuccessStatus: 200,  // Some legacy browsers choke on 204.
};

app.use(cors(corsOptions));


// ---------------------------------------------------------------------------
// Body Parsing
// ---------------------------------------------------------------------------
// Limit JSON body to 100 KB to mitigate payload-based DoS attacks.
app.use(express.json({ limit: '100kb' }));
app.use(express.urlencoded({ extended: true, limit: '100kb' }));


// ---------------------------------------------------------------------------
// Request Logging (development)
// ---------------------------------------------------------------------------
// Simple stdout logger. In production, swap for a structured logger (Winston/Pino).
if (process.env.NODE_ENV !== 'test') {
  app.use((req, _res, next) => {
    const ts = new Date().toISOString();
    console.log(`[${ts}] ${req.method} ${req.originalUrl} — IP: ${req.ip}`);
    next();
  });
}


// ---------------------------------------------------------------------------
// API Routes
// ---------------------------------------------------------------------------
// All routes are namespaced under /api.
//   GET  /api/health         → health check
//   POST /api/auth/login     → Route A
//   POST /api/check-in       → Route B (Zero-Trust engine)
app.use('/api', apiRouter);


// ---------------------------------------------------------------------------
// 404 Handler
// ---------------------------------------------------------------------------
// Catches any request that didn't match a defined route.
app.use((_req, res) => {
  res.status(404).json({
    success: false,
    message: 'The requested resource was not found.',
  });
});


// ---------------------------------------------------------------------------
// Global Error Handler
// ---------------------------------------------------------------------------
// Express catches errors thrown/passed via next(err) here.
// eslint-disable-next-line no-unused-vars
app.use((err, _req, res, _next) => {
  // CORS errors come through here.
  if (err.message && err.message.startsWith('CORS policy')) {
    return res.status(403).json({ success: false, message: err.message });
  }

  // JSON parse errors (malformed request body).
  if (err.type === 'entity.parse.failed') {
    return res.status(400).json({ success: false, message: 'Invalid JSON in request body.' });
  }

  console.error('[server] Unhandled error:', err);
  res.status(500).json({
    success: false,
    message: 'An unexpected internal server error occurred.',
    // Only expose error details in development.
    ...(process.env.NODE_ENV === 'development' && { error: err.message }),
  });
});


// ---------------------------------------------------------------------------
// Start Server
// ---------------------------------------------------------------------------
const server = app.listen(PORT, () => {
  console.log('=============================================================');
  console.log(' ✅  Secure Attendance Backend is running!');
  console.log(`    Environment : ${process.env.NODE_ENV || 'development'}`);
  console.log(`    Port        : ${PORT}`);
  console.log(`    API Base    : http://localhost:${PORT}/api`);
  console.log('=============================================================');
});


// ---------------------------------------------------------------------------
// Graceful Shutdown
// ---------------------------------------------------------------------------
// On SIGTERM (Kubernetes pod eviction, etc.) or SIGINT (Ctrl+C):
//   1. Stop accepting new connections.
//   2. Wait for in-flight requests to finish (up to 10 s).
//   3. Close the DB pool.
//   4. Exit cleanly.
const gracefulShutdown = (signal) => {
  console.log(`\n[server] Received ${signal}. Shutting down gracefully…`);

  server.close(async () => {
    console.log('[server] HTTP server closed.');

    try {
      await pool.end();
      console.log('[server] Database pool closed. Goodbye. 👋');
      process.exit(0);
    } catch (err) {
      console.error('[server] Error closing DB pool:', err.message);
      process.exit(1);
    }
  });

  // Force-kill if graceful shutdown takes longer than 10 seconds.
  setTimeout(() => {
    console.error('[server] Graceful shutdown timed out. Force exiting.');
    process.exit(1);
  }, 10_000);
};

process.on('SIGTERM', () => gracefulShutdown('SIGTERM'));
process.on('SIGINT',  () => gracefulShutdown('SIGINT'));

module.exports = app; // Export for integration testing.
