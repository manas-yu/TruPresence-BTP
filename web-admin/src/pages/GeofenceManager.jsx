import { useEffect, useRef, useState } from 'react'
import { MapContainer, TileLayer, Polygon, Popup, useMap } from 'react-leaflet'
import L from 'leaflet'
import 'leaflet-draw'
import { api } from '../api/client'

// =============================================================================
// GeofenceManager.jsx — Leaflet Map with draw + CRUD
// =============================================================================

// ── Draw control component (imperative Leaflet-Draw integration) ──────────────
function DrawControl({ onPolygonDrawn }) {
  const map = useMap()
  useEffect(() => {
    const drawnItems = new L.FeatureGroup()
    map.addLayer(drawnItems)

    const drawControl = new L.Control.Draw({
      position: 'topright',
      edit: { featureGroup: drawnItems, remove: true },
      draw: {
        polygon:      { shapeOptions: { color: '#7c83fd', fillOpacity: 0.25 } },
        polyline:     false,
        circle:       false,
        circlemarker: false,
        marker:       false,
        rectangle:    false,
      },
    })
    map.addControl(drawControl)

    function onCreated(e) {
      drawnItems.clearLayers()
      drawnItems.addLayer(e.layer)
      // Pass the raw GeoJSON Geometry (Polygon) to the parent.
      onPolygonDrawn(e.layer.toGeoJSON().geometry)
    }
    map.on(L.Draw.Event.CREATED, onCreated)

    return () => {
      map.removeControl(drawControl)
      map.removeLayer(drawnItems)
      map.off(L.Draw.Event.CREATED, onCreated)
    }
  }, [map, onPolygonDrawn])

  return null
}

// ── Locate Me Control ────────────────────────────────────────────────────────
function LocateMeControl() {
  const map = useMap()
  
  useEffect(() => {
    const locateControl = L.control({ position: 'topleft' })
    
    locateControl.onAdd = () => {
      const btn = L.DomUtil.create('button', 'leaflet-bar leaflet-control leaflet-control-custom flex items-center justify-center')
      btn.innerHTML = '📍'
      btn.style.backgroundColor = 'white'
      btn.style.width = '34px'
      btn.style.height = '34px'
      btn.style.cursor = 'pointer'
      btn.style.fontSize = '18px'
      btn.style.border = 'none'
      btn.title = 'Locate Me'
      
      btn.onclick = (e) => {
        e.preventDefault()
        // Pan the map to the user's HTML5 geolocation
        map.locate({ setView: true, maxZoom: 18 })
      }
      return btn
    }
    
    map.addControl(locateControl)
    
    let marker = null
    function onLocationFound(e) {
      if (marker) map.removeLayer(marker)
      marker = L.marker(e.latlng).addTo(map)
        .bindPopup("<b>You are here!</b><br>Use the draw tool (top right) to draw a geofence around your location.").openPopup()
    }
    map.on('locationfound', onLocationFound)
    
    return () => {
      map.removeControl(locateControl)
      map.off('locationfound', onLocationFound)
    }
  }, [map])

  return null
}

// ── Render existing geofence polygons ─────────────────────────────────────────
function GeofenceLayer({ geofences }) {
  return geofences.map(gf => {
    if (!gf.geometry?.coordinates) return null
    // GeoJSON coordinates are [lon, lat]; Leaflet uses [lat, lon].
    const positions = gf.geometry.coordinates[0].map(([lon, lat]) => [lat, lon])
    return (
      <Polygon
        key={gf.id}
        positions={positions}
        pathOptions={{
          color:       gf.is_active ? '#7c83fd' : '#8585aa',
          fillColor:   gf.is_active ? '#7c83fd' : '#8585aa',
          fillOpacity: gf.is_active ? 0.15 : 0.05,
          weight: 2,
          dashArray: gf.is_active ? undefined : '6 4',
        }}
      >
        <Popup>
          <div className="text-sm space-y-1">
            <p className="font-semibold">{gf.name}</p>
            <p className="text-muted text-xs">Radius: {gf.radius_meters}m</p>
            <p className="text-xs">{gf.is_active ? '✅ Active' : '⏸ Inactive'}</p>
          </div>
        </Popup>
      </Polygon>
    )
  })
}

// ── Create modal ──────────────────────────────────────────────────────────────
function CreateModal({ geometry, onConfirm, onCancel, saving }) {
  const [name, setName]     = useState('')
  const [radius, setRadius] = useState(200)
  const [bssids, setBssids] = useState('')

  return (
    <div className="fixed inset-0 z-[9999] flex items-center justify-center bg-black/60 backdrop-blur-sm p-4">
      <div className="bg-card border border-border rounded-2xl p-6 w-full max-w-sm shadow-2xl">
        <h3 className="text-base font-semibold text-white mb-4">Save New Geofence</h3>
        <div className="space-y-4">
          <div>
            <label className="block text-xs text-muted mb-1.5">Geofence Name</label>
            <input
              value={name}
              onChange={e => setName(e.target.value)}
              placeholder="e.g. HQ Office Building"
              className="w-full px-3 py-2 bg-surface border border-border rounded-lg text-white text-sm placeholder:text-muted/50 focus:outline-none focus:border-accent transition"
            />
          </div>
          <div>
            <label className="block text-xs text-muted mb-1.5">Android Geofence Radius (metres)</label>
            <input
              type="number"
              value={radius}
              onChange={e => setRadius(Number(e.target.value))}
              min={50}
              max={2000}
              className="w-full px-3 py-2 bg-surface border border-border rounded-lg text-white text-sm focus:outline-none focus:border-accent transition"
            />
            <p className="text-xs text-muted mt-1">Used for automatic check-out trigger.</p>
          </div>
          <div>
            <label className="block text-xs text-muted mb-1.5">Allowed Wi-Fi BSSIDs (Comma separated)</label>
            <input
              value={bssids}
              onChange={e => setBssids(e.target.value)}
              placeholder="e.g. 98:DA:C4:15:19:6E, B0:BE:76:77:B4:E7"
              className="w-full px-3 py-2 bg-surface border border-border rounded-lg text-white text-sm placeholder:text-muted/50 focus:outline-none focus:border-accent transition"
            />
            <p className="text-xs text-muted mt-1">Fallback if GPS is blocked indoors.</p>
          </div>
        </div>
        <div className="flex gap-3 mt-6">
          <button
            onClick={onCancel}
            className="flex-1 py-2 rounded-lg border border-border text-muted text-sm hover:text-white transition"
          >
            Cancel
          </button>
          <button
            onClick={() => name.trim() && onConfirm(name.trim(), radius, bssids)}
            disabled={!name.trim() || saving}
            className="flex-1 py-2 rounded-lg bg-accent text-white text-sm font-medium disabled:opacity-50 hover:bg-accent-dim transition"
          >
            {saving ? 'Saving…' : 'Save Geofence'}
          </button>
        </div>
      </div>
    </div>
  )
}

// ── Main page ─────────────────────────────────────────────────────────────────
export default function GeofenceManager() {
  const [geofences, setGeofences]       = useState([])
  const [drawnGeometry, setDrawnGeometry] = useState(null)
  const [saving, setSaving]             = useState(false)
  const [loading, setLoading]           = useState(true)
  const [toast, setToast]               = useState('')

  function showToast(msg) {
    setToast(msg)
    setTimeout(() => setToast(''), 3500)
  }

  useEffect(() => {
    api.getAdminGeofences()
      .then(res => setGeofences(res.data.geofences))
      .catch(() => showToast('Failed to load geofences.'))
      .finally(() => setLoading(false))
  }, [])

  async function handleCreate(name, radius, bssids) {
    setSaving(true)
    try {
      const bssidArray = bssids ? bssids.split(',').map(s => s.trim()).filter(s => s.length > 0) : []
      const res = await api.createGeofence(name, drawnGeometry, radius, bssidArray)
      setGeofences(prev => [res.data.geofence, ...prev])
      setDrawnGeometry(null)
      showToast(`✅ Geofence "${name}" created.`)
    } catch (err) {
      showToast(err.response?.data?.message ?? 'Failed to create geofence.')
    } finally {
      setSaving(false)
    }
  }

  async function handleToggle(id) {
    try {
      const res = await api.toggleGeofence(id)
      setGeofences(prev => prev.map(g => g.id === id ? { ...g, is_active: res.data.geofence.is_active } : g))
      showToast(res.data.message)
    } catch {
      showToast('Failed to toggle geofence.')
    }
  }

  async function handleDelete(id) {
    if (!window.confirm('Are you sure you want to permanently delete this geofence?')) return;
    try {
      await api.deleteGeofence(id)
      setGeofences(prev => prev.filter(g => g.id !== id))
      showToast('🗑 Geofence deleted.')
    } catch (err) {
      showToast(err.response?.data?.message ?? 'Failed to delete geofence.')
    }
  }

  return (
    <div className="flex h-full">

      {/* ── Left panel ───────────────────────────────────────────────── */}
      <aside className="w-72 flex-shrink-0 bg-surface border-r border-border flex flex-col">
        <div className="px-5 py-4 border-b border-border">
          <h2 className="text-sm font-semibold text-white">Geofence Manager</h2>
          <p className="text-xs text-muted mt-0.5">Draw a polygon on the map to create a geofence.</p>
        </div>

        <div className="flex-1 overflow-auto divide-y divide-border">
          {loading ? (
            <div className="p-5 space-y-3">
              {[1,2].map(i => <div key={i} className="h-16 bg-card rounded-lg animate-pulse" />)}
            </div>
          ) : !geofences.length ? (
            <div className="p-5 text-center text-muted text-sm">
              No geofences yet. Draw a polygon on the map.
            </div>
          ) : (
            geofences.map(gf => (
              <div key={gf.id} className="p-4 hover:bg-white/5 transition">
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <p className="text-sm font-medium text-white truncate">{gf.name}</p>
                    <p className="text-xs text-muted">Radius: {gf.radius_meters}m</p>
                  </div>
                  <div className="flex items-center gap-2 flex-shrink-0">
                    <button
                      onClick={() => handleToggle(gf.id)}
                      className={`px-2 py-1 rounded-md text-xs font-medium transition ${
                        gf.is_active
                          ? 'bg-success/15 text-success hover:bg-success/25'
                          : 'bg-white/5 text-muted hover:bg-white/10'
                      }`}
                    >
                      {gf.is_active ? 'Active' : 'Inactive'}
                    </button>
                    <button
                      onClick={() => handleDelete(gf.id)}
                      className="p-1 text-danger/70 hover:text-danger hover:bg-danger/10 rounded transition"
                      title="Delete Geofence"
                    >
                      <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                        <path strokeLinecap="round" strokeLinejoin="round" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16" />
                      </svg>
                    </button>
                  </div>
                </div>
              </div>
            ))
          )}
        </div>
      </aside>

      {/* ── Map ──────────────────────────────────────────────────────── */}
      <div className="flex-1 relative">
        <MapContainer
          center={[20.5937, 78.9629]}   // India center — change to your city
          zoom={13}
          style={{ height: '100%', width: '100%' }}
        >
          <TileLayer
            attribution='&copy; <a href="https://www.openstreetmap.org/">OpenStreetMap</a>'
            url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
          />
          <LocateMeControl />
          <DrawControl onPolygonDrawn={setDrawnGeometry} />
          <GeofenceLayer geofences={geofences} />
        </MapContainer>

        {/* Toast */}
        {toast && (
          <div className="absolute top-4 left-1/2 -translate-x-1/2 z-[1000] px-4 py-2 bg-card border border-border rounded-full text-sm text-white shadow-lg">
            {toast}
          </div>
        )}
      </div>

      {/* ── Create modal ─────────────────────────────────────────────── */}
      {drawnGeometry && (
        <CreateModal
          geometry={drawnGeometry}
          onConfirm={handleCreate}
          onCancel={() => setDrawnGeometry(null)}
          saving={saving}
        />
      )}
    </div>
  )
}
