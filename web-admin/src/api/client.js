import axios from 'axios'

// =============================================================================
// api/client.js — Axios singleton
// =============================================================================
// Automatically attaches the Bearer token to every authenticated request.
// 401 responses clear localStorage and redirect to login.
// =============================================================================

const client = axios.create({
  baseURL: '/api',          // proxied to http://localhost:5000/api by Vite
  timeout: 30_000,
  headers: { 'Content-Type': 'application/json' },
})

// ── Request interceptor — inject token ────────────────────────────────────────
client.interceptors.request.use((config) => {
  const token = localStorage.getItem('tp_token')
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

// ── Response interceptor — handle 401 ────────────────────────────────────────
client.interceptors.response.use(
  (res) => res,
  (err) => {
    if (err.response?.status === 401) {
      localStorage.removeItem('tp_token')
      localStorage.removeItem('tp_user')
      window.location.href = '/login'
    }
    return Promise.reject(err)
  }
)

// ── API methods ───────────────────────────────────────────────────────────────

export const api = {
  // Auth
  login: (email, password) =>
    client.post('/auth/login', { email, password }),

  // Stats
  getStats: () =>
    client.get('/admin/stats'),

  // Logs
  getLogs: (params = {}) =>
    client.get('/admin/logs', { params }),

  overrideLog: (logId, managerId, reason) =>
    client.post('/admin/override', {
      log_id: logId, manager_id: managerId, override_reason: reason,
    }),

  // Geofences (admin CRUD)
  getAdminGeofences: () =>
    client.get('/admin/geofences'),

  createGeofence: (name, geojsonGeometry, radiusMeters, allowedBssids) =>
    client.post('/admin/geofences', {
      name, geojson_geometry: geojsonGeometry, radius_meters: radiusMeters, allowed_bssids: allowedBssids
    }),

  toggleGeofence: (id) =>
    client.patch(`/admin/geofences/${id}`),

  deleteGeofence: (id) =>
    client.delete(`/admin/geofences/${id}`),

  // Users
  getUsers: () =>
    client.get('/admin/users'),

  createUser: (data) =>
    client.post('/admin/users', data),

  unbindDevice: (userId) =>
    client.post(`/admin/users/${userId}/unbind`),
}

export default client
