import { useEffect, useState } from 'react'
import { api } from '../api/client'

// ── Add Employee Modal ────────────────────────────────────────────────────────
function AddUserModal({ onClose, onSuccess }) {
  const [name, setName] = useState('')
  const [email, setEmail] = useState('')
  const [referenceImage, setReferenceImage] = useState('')
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  // Handle file to base64
  function handleFileChange(e) {
    const file = e.target.files[0]
    if (!file) return
    const reader = new FileReader()
    reader.onload = (event) => setReferenceImage(event.target.result)
    reader.readAsDataURL(file)
  }

  async function handleSubmit(e) {
    e.preventDefault()
    setError('')
    setSaving(true)
    try {
      const payload = { name, email, reference_image: referenceImage }
      const res = await api.createUser(payload)
      onSuccess(res.data.user, res.data.temp_password)
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to create user.')
      setSaving(false)
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm p-4">
      <div className="bg-card border border-border rounded-2xl p-6 w-full max-w-md shadow-2xl">
        <h3 className="text-lg font-semibold text-white mb-4">Add New Employee</h3>
        
        {error && (
          <div className="mb-4 px-4 py-3 rounded-lg bg-danger/10 border border-danger/30 text-danger text-sm">
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label className="block text-xs text-muted mb-1.5">Full Name</label>
            <input
              required
              value={name}
              onChange={e => setName(e.target.value)}
              placeholder="e.g. Jane Doe"
              className="w-full px-3 py-2 bg-surface border border-border rounded-lg text-white text-sm focus:outline-none focus:border-accent transition"
            />
          </div>
          <div>
            <label className="block text-xs text-muted mb-1.5">Email Address</label>
            <input
              required
              type="email"
              value={email}
              onChange={e => setEmail(e.target.value)}
              placeholder="jane.doe@corp.com"
              className="w-full px-3 py-2 bg-surface border border-border rounded-lg text-white text-sm focus:outline-none focus:border-accent transition"
            />
          </div>
          <div>
            <label className="block text-xs text-muted mb-1.5">Biometric Reference Image</label>
            <input
              type="file"
              accept="image/*"
              onChange={handleFileChange}
              className="w-full px-3 py-2 bg-surface border border-border rounded-lg text-muted text-sm file:mr-4 file:py-1 file:px-3 file:rounded-md file:border-0 file:text-xs file:bg-accent/20 file:text-accent hover:file:bg-accent/30 transition"
            />
            <p className="text-[10px] text-muted mt-1 leading-relaxed">
              This photo will be mathematically converted into a facial geometry vector (Float Array). 
              The raw photo is discarded and never stored, ensuring zero-trust privacy compliance.
            </p>
          </div>

          <div className="flex gap-3 mt-6">
            <button
              type="button"
              onClick={onClose}
              className="flex-1 py-2 rounded-lg border border-border text-muted text-sm hover:text-white transition"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={saving}
              className="flex-1 py-2 rounded-lg bg-accent text-white text-sm font-medium disabled:opacity-50 hover:bg-accent-dim transition"
            >
              {saving ? 'Creating...' : 'Create Employee'}
            </button>
          </div>
        </form>
      </div>
    </div>
  )
}

// ── Password Dialog ──────────────────────────────────────────────────────────
function PasswordDialog({ tempPassword, onClose }) {
  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center bg-black/60 backdrop-blur-sm p-4">
      <div className="bg-card border border-success/50 rounded-2xl p-6 w-full max-w-sm shadow-2xl text-center">
        <div className="w-12 h-12 rounded-full bg-success/20 text-success flex items-center justify-center mx-auto mb-4">
          <svg className="w-6 h-6" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M9 12.75L11.25 15 15 9.75M21 12a9 9 0 11-18 0 9 9 0 0118 0z" /></svg>
        </div>
        <h3 className="text-lg font-bold text-white mb-2">Employee Created!</h3>
        <p className="text-sm text-muted mb-4">
          Please copy this temporary password securely and provide it to the employee. It will not be shown again.
        </p>
        <div className="bg-surface border border-border rounded-lg py-3 px-4 mb-6 select-all font-mono text-xl tracking-wider text-accent text-center">
          {tempPassword}
        </div>
        <button
          onClick={onClose}
          className="w-full py-2.5 rounded-lg bg-white/10 hover:bg-white/20 text-white font-medium transition"
        >
          Done
        </button>
      </div>
    </div>
  )
}

// ── Main Page ────────────────────────────────────────────────────────────────
export default function Users() {
  const [users, setUsers]       = useState([])
  const [loading, setLoading]   = useState(true)
  const [search, setSearch]     = useState('')
  
  const [showAddModal, setShowAddModal] = useState(false)
  const [newPassword, setNewPassword] = useState(null)

  function fetchUsers() {
    api.getUsers()
      .then(res => setUsers(res.data.users ?? []))
      .catch(() => {})
      .finally(() => setLoading(false))
  }

  useEffect(() => {
    fetchUsers()
  }, [])

  function handleUserCreated(user, tempPassword) {
    setShowAddModal(false)
    setNewPassword(tempPassword)
    fetchUsers() // Refresh list
  }

  async function handleUnbind(userId, userName) {
    if (!window.confirm(`Are you sure you want to revoke the bound device for ${userName}? They will be required to re-bind on their next login.`)) return;
    try {
      await api.unbindDevice(userId);
      fetchUsers();
    } catch (err) {
      alert(err.response?.data?.message || 'Failed to unbind device.');
    }
  }

  const filtered = users.filter(u =>
    u.name.toLowerCase().includes(search.toLowerCase()) ||
    u.email.toLowerCase().includes(search.toLowerCase())
  )

  function fmt(ts) {
    if (!ts) return 'Never'
    return new Date(ts).toLocaleString('en-IN', { dateStyle: 'short', timeStyle: 'short' })
  }

  return (
    <div className="p-8 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-white">Users</h1>
          <p className="text-muted text-sm mt-1">{users.length} registered accounts</p>
        </div>
        <div className="flex items-center gap-3">
          <input
            value={search}
            onChange={e => setSearch(e.target.value)}
            placeholder="Search by name or email…"
            className="px-3 py-2 bg-card border border-border rounded-lg text-sm text-white w-64 placeholder:text-muted/50 focus:outline-none focus:border-accent"
          />
          <button
            onClick={() => setShowAddModal(true)}
            className="px-4 py-2 bg-accent hover:bg-accent-dim text-white text-sm font-medium rounded-lg transition shadow-lg shadow-accent/20 flex items-center gap-2"
          >
            <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M12 4.5v15m7.5-7.5h-15" /></svg>
            Add Employee
          </button>
        </div>
      </div>

      <div className="bg-card border border-border rounded-xl overflow-hidden">
        <table className="w-full text-sm">
          <thead>
            <tr className="border-b border-border text-xs text-muted uppercase tracking-wide">
              <th className="px-4 py-3 text-left">Name</th>
              <th className="px-4 py-3 text-left">Email</th>
              <th className="px-4 py-3 text-left">Role</th>
              <th className="px-4 py-3 text-left">Device</th>
              <th className="px-4 py-3 text-left">Check-ins</th>
              <th className="px-4 py-3 text-left">Last Seen</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-border">
            {loading ? (
              Array(5).fill(0).map((_, i) => (
                <tr key={i}>
                  {Array(6).fill(0).map((_, j) => (
                    <td key={j} className="px-4 py-3">
                      <div className="h-4 bg-surface rounded animate-pulse" />
                    </td>
                  ))}
                </tr>
              ))
            ) : !filtered.length ? (
              <tr>
                <td colSpan={6} className="px-4 py-12 text-center text-muted">
                  No users found.
                </td>
              </tr>
            ) : (
              filtered.map(u => (
                <tr key={u.user_id} className="hover:bg-white/5 transition">
                  <td className="px-4 py-3">
                    <div className="flex items-center gap-3">
                      <div className="w-7 h-7 rounded-full bg-accent/20 flex items-center justify-center text-accent text-xs font-bold flex-shrink-0">
                        {u.name[0].toUpperCase()}
                      </div>
                      <span className="font-medium text-white">{u.name}</span>
                    </div>
                  </td>
                  <td className="px-4 py-3 text-muted">{u.email}</td>
                  <td className="px-4 py-3">
                    <span className={`px-2 py-0.5 rounded-full text-xs font-medium ${
                      u.role === 'admin' ? 'bg-accent/15 text-accent' :
                      u.role === 'manager' ? 'bg-warning/15 text-warning' :
                      'bg-white/10 text-muted'
                    }`}>
                      {u.role}
                    </span>
                  </td>
                  <td className="px-4 py-3">
                    {u.device_bound ? (
                      <div className="flex items-center gap-2">
                        <span className="text-success text-xs flex items-center gap-1">
                          <span>●</span> Bound
                        </span>
                        <button
                          onClick={() => handleUnbind(u.user_id, u.name)}
                          className="text-[10px] uppercase font-bold tracking-wider text-danger/80 hover:text-danger hover:bg-danger/10 px-2 py-1 rounded transition"
                        >
                          Revoke
                        </button>
                      </div>
                    ) : (
                      <span className="text-muted text-xs">Not bound</span>
                    )}
                  </td>
                  <td className="px-4 py-3 text-muted">{u.total_checkins}</td>
                  <td className="px-4 py-3 text-muted whitespace-nowrap">{fmt(u.last_seen)}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {showAddModal && (
        <AddUserModal
          onClose={() => setShowAddModal(false)}
          onSuccess={handleUserCreated}
        />
      )}

      {newPassword && (
        <PasswordDialog
          tempPassword={newPassword}
          onClose={() => setNewPassword(null)}
        />
      )}
    </div>
  )
}
