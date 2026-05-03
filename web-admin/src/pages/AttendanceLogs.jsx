import { useEffect, useState, useCallback } from 'react'
import { api } from '../api/client'
import { useAuth } from '../context/AuthContext'

// ── Status Badge ──────────────────────────────────────────────────────────────
function StatusBadge({ status }) {
  const approved = status?.startsWith('APPROVED')
  const rejected = status?.startsWith('REJECTED')
  const cls = approved
    ? 'bg-success/15 text-success'
    : rejected
    ? 'bg-danger/15 text-danger'
    : 'bg-warning/15 text-warning'
  return (
    <span className={`px-2 py-0.5 rounded-full text-xs font-medium whitespace-nowrap ${cls}`}>
      {status?.replace(/_/g, ' ')}
    </span>
  )
}

// ── Override Modal ────────────────────────────────────────────────────────────
function OverrideModal({ log, managerId, onConfirm, onCancel, saving }) {
  const [reason, setReason] = useState('')
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm p-4">
      <div className="bg-card border border-border rounded-2xl p-6 w-full max-w-md shadow-2xl">
        <h3 className="text-base font-semibold text-white mb-1">Override Rejected Log</h3>
        <p className="text-xs text-muted mb-4">
          Employee: <strong className="text-white">{log.user_name}</strong> · Status: <StatusBadge status={log.status} />
        </p>
        <textarea
          value={reason}
          onChange={e => setReason(e.target.value)}
          rows={3}
          placeholder="Reason for override (min 10 characters)…"
          className="w-full px-3 py-2 bg-surface border border-border rounded-lg text-white text-sm placeholder:text-muted/50 focus:outline-none focus:border-accent transition resize-none"
        />
        <p className="text-xs text-muted mt-1">{reason.length}/10 min</p>
        <div className="flex gap-3 mt-4">
          <button onClick={onCancel} className="flex-1 py-2 rounded-lg border border-border text-muted text-sm hover:text-white transition">
            Cancel
          </button>
          <button
            onClick={() => reason.length >= 10 && onConfirm(log.log_id, managerId, reason)}
            disabled={reason.length < 10 || saving}
            className="flex-1 py-2 rounded-lg bg-warning text-black text-sm font-semibold disabled:opacity-50 hover:bg-yellow-400 transition"
          >
            {saving ? 'Processing…' : 'Approve Override'}
          </button>
        </div>
      </div>
    </div>
  )
}

// ── Filters bar ───────────────────────────────────────────────────────────────
const STATUSES = [
  '', 'APPROVED', 'APPROVED_WIFI_FALLBACK', 'APPROVED_OFFLINE', 'APPROVED_OVERRIDE',
  'REJECTED_SPATIAL', 'REJECTED_TEMPORAL', 'REJECTED_BIOMETRIC', 'REJECTED_CRYPTOGRAPHIC',
]

// ── Main page ─────────────────────────────────────────────────────────────────
export default function AttendanceLogs() {
  const { user }               = useAuth()
  const [logs, setLogs]        = useState([])
  const [loading, setLoading]  = useState(true)
  const [toast, setToast]      = useState('')
  const [overrideTarget, setOverrideTarget] = useState(null)
  const [saving, setSaving]    = useState(false)

  // Filters
  const [status, setStatus]   = useState('')
  const [dateFrom, setDateFrom] = useState('')
  const [dateTo, setDateTo]     = useState('')
  const [limit, setLimit]       = useState(50)
  const [offset, setOffset]     = useState(0)

  function showToast(msg) {
    setToast(msg)
    setTimeout(() => setToast(''), 3500)
  }

  const fetchLogs = useCallback(() => {
    setLoading(true)
    const params = { limit, offset }
    if (status)   params.status    = status
    if (dateFrom) params.date_from = dateFrom
    if (dateTo)   params.date_to   = dateTo

    api.getLogs(params)
      .then(res => setLogs(res.data.logs ?? []))
      .catch(() => showToast('Failed to load logs.'))
      .finally(() => setLoading(false))
  }, [status, dateFrom, dateTo, limit, offset])

  useEffect(() => { fetchLogs() }, [fetchLogs])

  async function handleOverride(logId, managerId, reason) {
    setSaving(true)
    try {
      await api.overrideLog(logId, managerId, reason)
      showToast('✅ Override applied.')
      setOverrideTarget(null)
      fetchLogs()
    } catch (err) {
      showToast(err.response?.data?.message ?? 'Override failed.')
    } finally {
      setSaving(false)
    }
  }

  function fmt(ts) {
    if (!ts) return '—'
    return new Date(ts).toLocaleString('en-IN', { dateStyle: 'short', timeStyle: 'short' })
  }

  return (
    <div className="p-8 space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-white">Attendance Logs</h1>
        <p className="text-muted text-sm mt-1">Full audit trail with override capability.</p>
      </div>

      {/* Filters */}
      <div className="flex flex-wrap gap-3">
        <select
          value={status}
          onChange={e => { setStatus(e.target.value); setOffset(0) }}
          className="px-3 py-2 bg-card border border-border rounded-lg text-sm text-white focus:outline-none focus:border-accent"
        >
          <option value="">All Statuses</option>
          {STATUSES.filter(Boolean).map(s => (
            <option key={s} value={s}>{s.replace(/_/g, ' ')}</option>
          ))}
        </select>
        <input
          type="date"
          value={dateFrom}
          onChange={e => { setDateFrom(e.target.value); setOffset(0) }}
          className="px-3 py-2 bg-card border border-border rounded-lg text-sm text-white focus:outline-none focus:border-accent"
        />
        <input
          type="date"
          value={dateTo}
          onChange={e => { setDateTo(e.target.value); setOffset(0) }}
          className="px-3 py-2 bg-card border border-border rounded-lg text-sm text-white focus:outline-none focus:border-accent"
        />
        <button
          onClick={() => { setStatus(''); setDateFrom(''); setDateTo(''); setOffset(0) }}
          className="px-3 py-2 bg-card border border-border rounded-lg text-sm text-muted hover:text-white transition"
        >
          Reset
        </button>
        <span className="ml-auto text-xs text-muted self-center">{logs.length} records</span>
      </div>

      {/* Table */}
      <div className="bg-card border border-border rounded-xl overflow-hidden">
        <div className="overflow-x-auto">
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border text-xs text-muted uppercase tracking-wide">
                <th className="px-4 py-3 text-left">Employee</th>
                <th className="px-4 py-3 text-left">Geofence</th>
                <th className="px-4 py-3 text-left">Check-In</th>
                <th className="px-4 py-3 text-left">Check-Out</th>
                <th className="px-4 py-3 text-left">Duration</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {loading ? (
                Array(8).fill(0).map((_, i) => (
                  <tr key={i}>
                    {Array(7).fill(0).map((_, j) => (
                      <td key={j} className="px-4 py-3">
                        <div className="h-4 bg-surface rounded animate-pulse" />
                      </td>
                    ))}
                  </tr>
                ))
              ) : !logs.length ? (
                <tr>
                  <td colSpan={7} className="px-4 py-12 text-center text-muted">
                    No logs found for the selected filters.
                  </td>
                </tr>
              ) : (
                logs.map(log => {
                  const isRejected = log.status?.startsWith('REJECTED')
                  return (
                    <tr
                      key={log.log_id}
                      className={`hover:bg-white/5 transition ${isRejected ? 'bg-danger/5' : ''}`}
                    >
                      <td className="px-4 py-3">
                        <p className="font-medium text-white">{log.user_name ?? '—'}</p>
                      </td>
                      <td className="px-4 py-3 text-muted">{log.geofence_name ?? '—'}</td>
                      <td className="px-4 py-3 text-muted whitespace-nowrap">{fmt(log.verified_time)}</td>
                      <td className="px-4 py-3 text-muted whitespace-nowrap">{fmt(log.check_out_time)}</td>
                      <td className="px-4 py-3 text-muted">
                        {log.duration_minutes ? `${log.duration_minutes}m` : '—'}
                      </td>
                      <td className="px-4 py-3">
                        <StatusBadge status={log.status} />
                      </td>
                      <td className="px-4 py-3">
                        {isRejected && (
                          <button
                            onClick={() => setOverrideTarget(log)}
                            className="px-2.5 py-1 rounded-md bg-warning/15 text-warning text-xs font-medium hover:bg-warning/25 transition"
                          >
                            Override
                          </button>
                        )}
                      </td>
                    </tr>
                  )
                })
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Pagination */}
      <div className="flex items-center gap-3">
        <button
          onClick={() => setOffset(o => Math.max(0, o - limit))}
          disabled={offset === 0}
          className="px-3 py-1.5 bg-card border border-border rounded-lg text-sm text-muted hover:text-white disabled:opacity-40 transition"
        >
          ← Prev
        </button>
        <span className="text-sm text-muted">Page {Math.floor(offset / limit) + 1}</span>
        <button
          onClick={() => setOffset(o => o + limit)}
          disabled={logs.length < limit}
          className="px-3 py-1.5 bg-card border border-border rounded-lg text-sm text-muted hover:text-white disabled:opacity-40 transition"
        >
          Next →
        </button>
      </div>

      {/* Toast */}
      {toast && (
        <div className="fixed bottom-6 left-1/2 -translate-x-1/2 z-50 px-4 py-2 bg-card border border-border rounded-full text-sm text-white shadow-lg">
          {toast}
        </div>
      )}

      {/* Override modal */}
      {overrideTarget && (
        <OverrideModal
          log={overrideTarget}
          managerId={user?.user_id}
          onConfirm={handleOverride}
          onCancel={() => setOverrideTarget(null)}
          saving={saving}
        />
      )}
    </div>
  )
}
