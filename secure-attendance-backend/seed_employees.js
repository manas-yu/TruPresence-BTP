const bcrypt = require('bcrypt');
const pool = require('./db');

async function seedEmployees() {
  // Add as many test employees as you want here
  const employees = [
    { name: 'Alice Smith',   email: 'alice@corp.com',   password: 'password123', role: 'employee' },
    { name: 'Bob Jones',     email: 'bob@corp.com',     password: 'password123', role: 'employee' },
    { name: 'Charlie Brown', email: 'charlie@corp.com', password: 'password123', role: 'employee' }
  ];

  console.log('Seeding employees...');

  try {
    for (const emp of employees) {
      const hash = await bcrypt.hash(emp.password, 10);
      
      const result = await pool.query(`
        INSERT INTO users (name, email, password_hash, role)
        VALUES ($1, $2, $3, $4)
        ON CONFLICT (email) DO NOTHING
        RETURNING email
      `, [emp.name, emp.email, hash, emp.role]);

      if (result.rowCount > 0) {
        console.log(`✅ Added: ${emp.name} (${emp.email})`);
      } else {
        console.log(`⚠️ Skipped: ${emp.email} (already exists)`);
      }
    }
  } catch (err) {
    console.error('Error seeding users:', err);
  } finally {
    pool.end();
  }
}

seedEmployees();
