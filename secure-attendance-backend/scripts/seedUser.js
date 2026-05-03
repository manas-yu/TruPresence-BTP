// =============================================================================
// scripts/seedUser.js — Development Seed Script
// =============================================================================
// Creates a test user in the database so you can immediately test the login
// endpoint without writing an admin UI.
//
// Usage:
//   npm run seed:user
//
// REMOVE or GATE behind NODE_ENV === 'development' before going to production.
// =============================================================================

'use strict';

require('dotenv').config({ path: require('path').join(__dirname, '../.env') });

const bcrypt = require('bcrypt');
const pool   = require('../db');

const TEST_USER = {
  name:     'Alice Admin',
  email:    'alice@corp.com',
  password: 'TestPassword123!',   // Change this before running
  role:     'employee',
};

const BCRYPT_SALT_ROUNDS = 12;

(async () => {
  try {
    console.log(`[seed] Hashing password for ${TEST_USER.email}…`);
    const password_hash = await bcrypt.hash(TEST_USER.password, BCRYPT_SALT_ROUNDS);

    const query = `
      INSERT INTO users (name, email, role, password_hash)
      VALUES ($1, $2, $3, $4)
      ON CONFLICT (email) DO UPDATE
        SET name          = EXCLUDED.name,
            role          = EXCLUDED.role,
            password_hash = EXCLUDED.password_hash,
            updated_at    = NOW()
      RETURNING user_id, name, email, role
    `;

    const { rows } = await pool.query(query, [
      TEST_USER.name,
      TEST_USER.email,
      TEST_USER.role,
      password_hash,
    ]);

    console.log('[seed] ✅ User upserted successfully:');
    console.table(rows);
    console.log('[seed] Login credentials:');
    console.log(`       Email   : ${TEST_USER.email}`);
    console.log(`       Password: ${TEST_USER.password}`);

  } catch (err) {
    console.error('[seed] ❌ Error:', err.message);
    process.exit(1);
  } finally {
    await pool.end();
  }
})();
