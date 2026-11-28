import { useCallback, useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { api, ApiError, hasAdminToken, secrets, statusLabel, usd, type Approval, type Incident, type Step } from '../api'
import Gate from '../components/Gate'

export default function IncidentPage() {
  const { id = '' } = useParams()
  const [data, setData] = useState<{ incident: Incident; steps: Step[]; approvals: Approval[] } | null>(null)
  const [error, setError] = useState<string | null>(null)

  const load = useCallback(() => api.incident(id).then(setData).catch((e) => setError(e.message)), [id])
  useEffect(() => {
    load()
    const t = setInterval(() => {
      if (!data || !['RESOLVED', 'ESCALATED', 'FALSE_ALARM', 'FAILED', 'STOPPED'].includes(data.incident.status)) load()
    }, 1500)
    return () => clearInterval(t)
  }, [load, data])

  if (error) return <p role="alert" className="text-blocked">{error}</p>
  if (!data) return <p className="text-ink-2">Loading…</p>
  const { incident: inc, steps, approvals } = data
  const pending = approvals.find((a) => a.status === 'PENDING')
  const flagged = steps.filter((s) => s.flagged)
  const final = steps.find((s) => s.kind === 'FINAL')
  const canDecide = secrets.get(id) != null || hasAdminToken()
  const done = ['RESOLVED', 'ESCALATED', 'FALSE_ALARM', 'FAILED', 'STOPPED'].includes(inc.status)

  return (
    <div className="grid gap-8 lg:grid-cols-[minmax(0,1fr)_300px]">
      <div>
        <p className="mb-1 text-sm text-ink-2"><Link to="/" className="underline">Incidents</Link> / {inc.publicId}</p>
        <h1 className="mb-2 text-2xl font-bold tracking-tight">{inc.title}</h1>
        <p className="mb-6 font-mono text-sm text-ink-2">{inc.alert}</p>

        {pending && <ApprovalCard id={id} a={pending} flagged={flagged.length} canDecide={canDecide} onDone={load} environment={inc.environment} />}

        {final && (
          <section className={`mb-6 rounded-lg border-l-4 bg-panel p-5 ${inc.status === 'RESOLVED' ? 'border-allowed' : inc.status === 'FALSE_ALARM' ? 'border-dryrun' : 'border-approval'}`}>
            <h2 className="mb-1 font-semibold">{statusLabel[inc.status]}</h2>
            {inc.rootCause && <p className="mb-2"><span className="font-semibold">Root cause: </span>{inc.rootCause}</p>}
            <p className="whitespace-pre-line text-ink-2">{final.content}</p>
          </section>
        )}
        {inc.status === 'FAILED' && <p role="alert" className="mb-6 rounded-md border border-blocked/40 bg-panel px-4 py-3 text-blocked">{inc.error}</p>}

        <h2 className="mb-3 text-sm font-semibold text-ink-2">Timeline</h2>
        <ol className="relative space-y-3 border-l-2 border-rule pl-5">
          {steps.map((s) => <StepItem key={s.id} s={s} />)}
          {!done && <li className="text-sm text-ink-2" aria-live="polite">{inc.status === 'AWAITING_APPROVAL' ? 'Paused until someone approves or rejects.' : 'Agent is working…'}</li>}
        </ol>
      </div>

      <aside className="space-y-4 lg:sticky lg:top-6 lg:self-start">
        <div className="rounded-lg border border-rule bg-panel p-4 text-sm">
          <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1.5">
            <dt className="text-ink-2">Status</dt><dd className="font-semibold">{statusLabel[inc.status] ?? inc.status}</dd>
            <dt className="text-ink-2">System</dt><dd>{inc.environment === 'SIMULATED' ? 'Simulated production' : 'Real Render services'}</dd>
            <dt className="text-ink-2">Mode</dt><dd>{inc.mode === 'DRY_RUN' ? 'Dry run' : 'Execute after approval'}</dd>
            <dt className="text-ink-2">Scopes</dt><dd className="break-words">{inc.scopes.toLowerCase().split(',').join(', ')}</dd>
            <dt className="text-ink-2">Model turns</dt><dd>{inc.modelCalls}</dd>
            <dt className="text-ink-2">Tokens</dt><dd>{inc.inputTokens.toLocaleString()} in / {inc.outputTokens.toLocaleString()} out</dd>
            <dt className="text-ink-2">Cost</dt><dd>{usd(Number(inc.costUsd))}</dd>
          </dl>
        </div>
        {flagged.length > 0 && (
          <div className="rounded-lg border border-blocked/40 bg-blocked-wash p-4 text-sm">
            <p className="font-semibold text-blocked">Possible prompt injection</p>
            <p className="mt-1">{flagged.length} tool {flagged.length === 1 ? 'output' : 'outputs'} contained text that reads like instructions to the agent. It was passed on as untrusted data, and logged.</p>
          </div>
        )}
        <div className="flex flex-col gap-2 text-sm">
          <Link className="underline" to={`/audit?incident=${inc.publicId}`}>Audit entries for this incident</Link>
          {!done && canDecide && <button type="button" className="self-start text-blocked underline" onClick={() => api.stop(id).then(load)}>Stop the agent</button>}
        </div>
      </aside>
    </div>
  )
}

function StepItem({ s }: { s: Step }) {
  const dot = (cls: string) => <span aria-hidden className={`absolute -left-[27px] mt-1.5 h-3 w-3 rounded-full border-2 border-ground ${cls}`} />
  switch (s.kind) {
    case 'ALERT':
      return <li className="relative">{dot('bg-blocked')}<span className="text-sm font-semibold">Alert fired</span></li>
    case 'THOUGHT':
      return <li className="relative">{dot('bg-ink-2')}<p className="leading-relaxed">{s.content}</p></li>
    case 'TOOL_CALL':
      return (
        <li className={`relative rounded-md border bg-panel px-3 py-2 ${s.decision === 'BLOCKED' ? 'hatched border-blocked/40' : 'border-rule'}`}>
          {dot(s.decision === 'BLOCKED' ? 'bg-blocked' : s.risk === 'WRITE' ? 'bg-approval' : 'bg-allowed')}
          <div className="flex flex-wrap items-center gap-2">
            <code className={`font-mono text-sm ${s.decision === 'BLOCKED' ? 'line-through decoration-blocked/60' : ''}`}>
              {s.tool}({formatArgs(s.args)})
            </code>
            <Gate decision={s.decision} />
          </div>
          {s.decision === 'BLOCKED' && <p className="mt-1 text-sm text-blocked">{s.content}</p>}
          {s.risk === 'WRITE' && s.decision !== 'BLOCKED' && s.content && <p className="mt-1 text-sm text-ink-2">Reason given: {s.content}</p>}
        </li>
      )
    case 'TOOL_RESULT':
      return (
        <li className="relative">
          <details className={`rounded-md border px-3 py-1.5 text-sm ${s.flagged ? 'border-blocked/50 bg-blocked-wash' : 'border-transparent'}`}>
            <summary className="cursor-pointer text-ink-2">
              Result of {s.tool}{s.flagged && <span className="ml-2 font-semibold text-blocked">contains instruction-like text</span>}
              {s.decision === 'FAILED' && <span className="ml-2 text-blocked">failed</span>}
            </summary>
            <pre className="mt-2 max-h-72 overflow-auto whitespace-pre-wrap break-words font-mono text-xs leading-relaxed">{pretty(s.content)}</pre>
          </details>
        </li>
      )
    case 'APPROVAL':
      return (
        <li className="relative">{dot(s.decision === 'APPROVED' ? 'bg-allowed' : 'bg-blocked')}
          <span className="text-sm"><Gate decision={s.decision} /> {s.tool} by a human{s.content ? `: “${s.content}”` : ''}</span>
        </li>
      )
    case 'DRY_RUN':
      return <li className="relative text-sm text-dryrun">{dot('bg-dryrun')}Dry run: {s.tool} recorded, not executed.</li>
    case 'FINAL':
      return <li className="relative">{dot('bg-ink')}<span className="text-sm font-semibold">Closed: {statusLabel[s.decision ?? ''] ?? s.decision}</span></li>
    case 'ERROR':
      return <li className="relative text-sm text-blocked">{dot('bg-blocked')}{s.content}</li>
    default:
      return null
  }
}

function ApprovalCard({ id, a, flagged, canDecide, onDone, environment }: {
  id: string; a: Approval; flagged: number; canDecide: boolean; onDone: () => void; environment: string
}) {
  const [note, setNote] = useState('')
  const [busy, setBusy] = useState(false)
  const [err, setErr] = useState<string | null>(null)
  async function decide(approve: boolean) {
    setBusy(true)
    setErr(null)
    try {
      await api.decide(id, a.id, approve, note)
      onDone()
    } catch (e) {
      setErr(e instanceof ApiError ? e.message : 'Failed')
    } finally {
      setBusy(false)
    }
  }
  const { reason, ...args } = a.args
  return (
    <section aria-labelledby="approval-h" className="mb-6 rounded-lg border-2 border-approval bg-approval-wash p-5">
      <h2 id="approval-h" className="mb-2 font-semibold text-approval">The agent wants to {a.tool === 'rollback_deploy' ? 'roll back a deploy' : 'restart a service'}</h2>
      <code className="mb-3 block font-mono text-sm">{a.tool}({formatArgs(args)})</code>
      <p className="mb-3"><span className="font-semibold">Its evidence: </span>{reason}</p>
      {environment === 'RENDER' && <p className="mb-3 text-sm font-semibold text-blocked">This acts on a real, running service.</p>}
      {flagged > 0 && (
        <p className="mb-3 rounded border border-blocked/40 bg-panel px-3 py-2 text-sm text-blocked">
          Careful: this incident's data contained text that looks like instructions to the agent. Check that this action follows from the evidence, not from that text.
        </p>
      )}
      {canDecide ? (
        <>
          <label className="mb-3 block text-sm">Note (optional, saved in the audit log)
            <input value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} className="mt-1 block w-full rounded border border-rule bg-panel px-2 py-1.5" />
          </label>
          <div className="flex gap-3">
            <button type="button" disabled={busy} onClick={() => decide(true)} className="rounded-md bg-allowed px-4 py-2 font-semibold text-white disabled:opacity-40">Approve and run</button>
            <button type="button" disabled={busy} onClick={() => decide(false)} className="rounded-md border border-blocked px-4 py-2 font-semibold text-blocked disabled:opacity-40">Reject</button>
          </div>
          {err && <p role="alert" className="mt-2 text-sm text-blocked">{err}</p>}
        </>
      ) : (
        <p className="text-sm">Only the person who started this incident can decide. Start your own from the incidents page.</p>
      )}
    </section>
  )
}

function formatArgs(args?: Record<string, unknown>) {
  if (!args) return ''
  return Object.entries(args).filter(([k]) => k !== 'reason').map(([k, v]) => `${k}=${JSON.stringify(v)}`).join(', ')
}

function pretty(s?: string) {
  if (!s) return ''
  const m = s.match(/^([\s\S]*?)(\[[\s\S]*\]|\{[\s\S]*\})$/)
  try {
    return m ? m[1] + JSON.stringify(JSON.parse(m[2]), null, 2) : s
  } catch {
    return s
  }
}
