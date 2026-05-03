import { useEffect, useState } from 'react'
import { api } from '../api/client'

// ── Stat Card ─────────────────────────────────────────────────────────────────
function StatCard({ label, value, sub, color = 'text-white', icon }) {
  return (
    <div className="bg-card border border-border rounded-xl p-5 flex items-start gap-4">
      <div className={`p-2.5 rounded-lg ${color === 'text-success' ? 'bg-success/10' : color === 'text-danger' ? 'bg-danger/10' : color === 'text-warning' ? 'bg-warning/10' : 'bg-accent/10'}`}>
        {icon}
      </div>
      <div>
        <p className="text-muted text-xs font-medium">{label}</p>
        <p className={`text-2xl font-bold mt-0.5 ${color}`}>{value ?? '—'}</p>
        {sub && <p className="text-muted text-xs mt-1">{sub}</p>}
      </div>
    </div>
  )
}

// ── Status Badge ──────────────────────────────────────────────────────────────
function StatusBadge({ status }) {
  const map = {
    APPROVED:           'bg-success/15 text-success',
    APPROVED_WIFI_FALLBACK: 'bg-success/15 text-success',
    APPROVED_OFFLINE:   'bg-success/15 text-success',
    APPROVED_OVERRIDE:  'bg-warning/15 text-warning',
    REJECTED_SPATIAL:   'bg-danger/15 text-danger',
    REJECTED_TEMPORAL:  'bg-danger/15 text-danger',
    REJECTED_BIOMETRIC: 'bg-danger/15 text-danger',
    REJECTED_CRYPTOGRAPHIC: 'bg-danger/15 text-danger',
  }
  return (
    <span className={`px-2 py-0.5 rounded-full text-xs font-medium ${map[status] ?? 'bg-white/10 text-muted'}`}>
      {status?.replace('_', ' ')}
    </span>
  )
}

export default function Dashboard() {
  const [data, setData]     = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError]   = useState('')

  useEffect(() => {
    api.getStats()
      .then(res => setData(res.data))
      .catch(() => setError('Failed to load stats.'))
      .finally(() => setLoading(false))
  }, [])

  const s = data?.stats

  return (
    <div className="p-8 space-y-8">
      {/* Header */}
      <div>
        <h1 className="text-2xl font-bold text-white">Dashboard</h1>
        <p className="text-muted text-sm mt-1">
          {new Date().toLocaleDateString('en-IN', { weekday: 'long', year: 'numeric', month: 'long', day: 'numeric' })}
        </p>
      </div>

      {error && (
        <div className="px-4 py-3 rounded-lg bg-danger/10 border border-danger/30 text-danger text-sm">
          {error}
        </div>
      )}

      {/* KPI cards */}
      {loading ? (
        <div className="grid grid-cols-2 xl:grid-cols-5 gap-4">
          {Array(5).fill(0).map((_, i) => (
            <div key={i} className="bg-card border border-border rounded-xl p-5 animate-pulse h-24" />
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-2 xl:grid-cols-5 gap-4">
          <StatCard
            label="Check-ins Today"
            value={s?.checkins_today}
            color="text-success"
            icon={<CheckIcon />}
          />
          <StatCard
            label="Employees Present"
            value={s?.employees_present_today}
            color="text-accent"
            sub="unique users"
            icon={<UsersIcon />}
          />
          <StatCard
            label="Rejected Today"
            value={s?.rejected_today}
            color="text-danger"
            icon={<XIcon />}
          />
          <StatCard
            label="Spoofing Blocked"
            value={s?.total_rejected}
            color="text-warning"
            sub="all time"
            icon={<ShieldIcon />}
          />
          <StatCard
            label="Manager Overrides"
            value={s?.total_overrides}
            sub="all time"
            icon={<EditIcon />}
          />
        </div>
      )}

      {/* Rejection breakdown */}
      {s && (
        <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
          {[
            { label: 'Spatial',      val: s.rejected_spatial,       color: 'bg-danger/60' },
            { label: 'Temporal',     val: s.rejected_temporal,      color: 'bg-warning/60' },
            { label: 'Biometric',    val: s.rejected_biometric,     color: 'bg-orange-500/60' },
            { label: 'Cryptographic',val: s.rejected_cryptographic, color: 'bg-red-900/60' },
          ].map(({ label, val, color }) => (
            <div key={label} className="bg-card border border-border rounded-xl p-4">
              <p className="text-xs text-muted mb-2">{label} Rejections</p>
              <div className="flex items-center gap-2">
                <div className={`w-2 h-2 rounded-full ${color}`} />
                <span className="text-lg font-bold text-white">{val ?? 0}</span>
              </div>
            </div>
          ))}
        </div>
      )}

      {/* Recent flags */}
      <div className="bg-card border border-border rounded-xl overflow-hidden">
        <div className="px-6 py-4 border-b border-border flex items-center justify-between">
          <h2 className="text-sm font-semibold text-white">Recent Flagged Attempts</h2>
          <a href="/logs" className="text-xs text-accent hover:underline">View all →</a>
        </div>
        <div className="divide-y divide-border">
          {loading ? (
            <div className="px-6 py-8 text-center text-muted text-sm animate-pulse">Loading…</div>
          ) : !data?.recent_flags?.length ? (
            <div className="px-6 py-8 text-center text-muted text-sm">No rejected attempts. All clear! ✅</div>
          ) : (
            data.recent_flags.map(log => (
              <div key={log.log_id} className="px-6 py-4 flex items-center justify-between gap-4">
                <div className="min-w-0">
                  <p className="text-sm font-medium text-white truncate">{log.user_name}</p>
                  <p className="text-xs text-muted">{log.email}</p>
                </div>
                <div className="text-right flex-shrink-0">
                  <StatusBadge status={log.status} />
                  <p className="text-xs text-muted mt-1">
                    {new Date(log.verified_time).toLocaleTimeString()}
                    {' · '}{log.geofence_name}
                  </p>
                </div>
              </div>
            ))
          )}
        </div>
      </div>
    </div>
  )
}

/* ── Icons ─────────────────────────────────────────────────────────────────── */
const sz = 'w-5 h-5'
function CheckIcon()  { return <svg className={sz} fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M4.5 12.75l6 6 9-13.5" /></svg> }
function XIcon()      { return <svg className={sz} fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M6 18L18 6M6 6l12 12" /></svg> }
function UsersIcon()  { return <svg className={sz} fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M15 19.128a9.38 9.38 0 002.625.372 9.337 9.337 0 004.121-.952 4.125 4.125 0 00-7.533-2.493M15 19.128v-.003c0-1.113-.285-2.16-.786-3.07M15 19.128v.106A12.318 12.318 0 018.624 21c-2.331 0-4.512-.645-6.374-1.766l-.001-.109a6.375 6.375 0 0111.964-3.07M12 6.375a3.375 3.375 0 11-6.75 0 3.375 3.375 0 016.75 0zm8.25 2.25a2.625 2.625 0 11-5.25 0 2.625 2.625 0 015.25 0z" /></svg> }
function ShieldIcon() { return <svg className={sz} fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M9 12.75L11.25 15 15 9.75m-3-7.036A11.959 11.959 0 013.598 6 11.99 11.99 0 003 9.749c0 5.592 3.824 10.29 9 11.623 5.176-1.332 9-6.03 9-11.622 0-1.31-.21-2.571-.598-3.751h-.152c-3.196 0-6.1-1.248-8.25-3.285z" /></svg> }
function EditIcon()   { return <svg className={sz} fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M16.862 4.487l1.687-1.688a1.875 1.875 0 112.652 2.652L10.582 16.07a4.5 4.5 0 01-1.897 1.13L6 18l.8-2.685a4.5 4.5 0 011.13-1.897l8.932-8.931zm0 0L19.5 7.125" /></svg> }
