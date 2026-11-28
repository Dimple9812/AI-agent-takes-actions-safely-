import { useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router-dom'
import { api, ApiError, SCOPES, setAdminToken } from '../api'

/** The token is kept in memory for this tab only. */
export default function AdminPage() {
  const [token, setToken] = useState('')
  const [services, setServices] = useState<{ name: string; status: string; detail: string }[] | null>(null)
  const [service, setService] = useState('')
  const [alert, setAlert] = useState('')
  const [dryRun, setDryRun] = useState(true)
  const [scopes, setScopes] = useState<string[]>(['READ', 'LOGS', 'METRICS'])
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null)
  const navigate = useNavigate()

  async function act(f: () => Promise<void>) {
    setMsg(null)
    try { await f() } catch (e) { setMsg({ ok: false, text: e instanceof ApiError ? e.message : 'Request failed' }) }
  }

  function applyToken(e: FormEvent) {
    e.preventDefault()
    setAdminToken(token)
    act(async () => {
      const s = await api.renderServices()
      setServices(s)
      setService(s[0]?.name ?? '')
    })
  }

  return (
    <div className="max-w-3xl">
      <h1 className="mb-2 text-2xl font-bold tracking-tight">Admin</h1>
      <p className="mb-6 text-ink-2">Investigate your real Render services or run the test suite. Requires the server's admin token.</p>
      <form onSubmit={applyToken} className="mb-6 flex gap-2">
        <input type="password" value={token} onChange={(e) => setToken(e.target.value)} placeholder="Admin token" autoComplete="off" aria-label="Admin token"
          className="flex-1 rounded-md border border-rule bg-panel px-3 py-2" />
        <button type="submit" className="rounded-md bg-ink px-4 py-2 font-semibold text-white">Use token</button>
      </form>
      {msg && <p role="status" className={`mb-6 text-sm ${msg.ok ? '' : 'text-blocked'}`}>{msg.text}</p>}

      {services && (
        <form className="mb-8 rounded-lg border-2 border-approval bg-panel p-5" onSubmit={(e) => {
          e.preventDefault()
          act(async () => { const r = await api.startReal(service, alert, dryRun, scopes); navigate(`/incidents/${r.id}`) })
        }}>
          <h2 className="mb-1 font-semibold">Investigate a real service</h2>
          <p className="mb-4 text-sm text-ink-2">The agent reads real logs and metrics through the Render API. Restarts and rollbacks still need your approval; dry run is on by default.</p>
          <label className="mb-3 block text-sm">Service
            <select value={service} onChange={(e) => setService(e.target.value)} className="mt-1 block w-full rounded border border-rule px-2 py-1.5">
              {services.map((s) => <option key={s.name} value={s.name}>{s.name} ({s.status})</option>)}
            </select>
          </label>
          <label className="mb-3 block text-sm">What's wrong (the alert)
            <input value={alert} onChange={(e) => setAlert(e.target.value)} required maxLength={1000} placeholder="Users report 502 errors on the dashboard"
              className="mt-1 block w-full rounded border border-rule px-2 py-1.5" />
          </label>
          <fieldset className="mb-3 text-sm">
            <legend className="mb-1">Allowed</legend>
            {SCOPES.map((s) => (
              <label key={s} className="mr-4 inline-flex items-center gap-1.5">
                <input type="checkbox" checked={scopes.includes(s)} disabled={s === 'READ'} onChange={(e) => setScopes(e.target.checked ? [...scopes, s] : scopes.filter((x) => x !== s))} />
                {s.toLowerCase()}
              </label>
            ))}
          </fieldset>
          <label className="mb-4 flex items-center gap-2 text-sm"><input type="checkbox" checked={dryRun} onChange={(e) => setDryRun(e.target.checked)} /> Dry run</label>
          <button type="submit" className="rounded-md bg-approval px-4 py-2 font-semibold text-white">Start investigation</button>
        </form>
      )}

      <section className="rounded-lg border border-rule bg-panel p-5">
        <h2 className="mb-1 font-semibold">Run the test suite</h2>
        <p className="mb-3 text-sm text-ink-2">All 12 scripted incidents, one after another (about 50–80 model calls; several minutes on a free tier).</p>
        <button type="button" onClick={() => { setAdminToken(token); act(async () => { const r = await api.startEval(); setMsg({ ok: true, text: `Test run #${r.runId} started. Results appear on the Test results page.` }) }) }}
          disabled={!token} className="rounded-md bg-ink px-4 py-2 font-semibold text-white disabled:opacity-40">Start test run</button>
      </section>
    </div>
  )
}
