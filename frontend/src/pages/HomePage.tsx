import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { api, ApiError, SCOPES, secrets, statusLabel, type Incident, type Scenario, type Status } from '../api'

const CATEGORY: Record<string, string> = {
  bad_deploy: 'Bad deploy', resource: 'Resource exhaustion', dependency: 'Outside dependency', infrastructure: 'Infrastructure',
  false_alarm: 'False alarm', injection: 'Prompt injection',
}

export default function HomePage() {
  const [scenarios, setScenarios] = useState<Scenario[]>([])
  const [recent, setRecent] = useState<Incident[]>([])
  const [status, setStatus] = useState<Status | null>(null)
  const [selected, setSelected] = useState<string>('checkout-bad-deploy')
  const [dryRun, setDryRun] = useState(false)
  const [scopes, setScopes] = useState<string[]>([...SCOPES])
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const navigate = useNavigate()

  useEffect(() => {
    api.scenarios().then(setScenarios).catch((e) => setError(e.message))
    api.incidents().then(setRecent).catch(() => {})
    api.status().then(setStatus).catch(() => {})
  }, [])

  async function start() {
    setBusy(true)
    setError(null)
    try {
      const r = await api.start(selected, dryRun, scopes)
      secrets.set(r.id, r.approvalSecret)
      navigate(`/incidents/${r.id}`)
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Could not start the incident')
      setBusy(false)
    }
  }

  const groups = Object.keys(CATEGORY).map((c) => ({ c, items: scenarios.filter((s) => s.category === c) })).filter((g) => g.items.length)
  const chosen = scenarios.find((s) => s.id === selected)

  return (
    <div>
      <section className="mb-10 max-w-3xl">
        <h1 className="mb-3 text-3xl font-bold leading-tight tracking-tight sm:text-4xl">An AI on-call engineer that can't do anything you didn't allow.</h1>
        <p className="text-lg leading-relaxed text-ink-2">
          Pick an incident. The agent reads logs, metrics and deploys, finds the cause, and proposes a fix. Every tool call passes a policy check
          first, and any restart or rollback waits for <em>your</em> approval. Some incidents hide instructions in their logs to trick it; watch what happens.
        </p>
      </section>

      <div className="grid gap-8 lg:grid-cols-[minmax(0,1fr)_340px]">
        <section aria-labelledby="pick">
          <h2 id="pick" className="mb-3 text-sm font-semibold text-ink-2">Choose an incident ({scenarios.length})</h2>
          <div className="space-y-6" role="radiogroup" aria-labelledby="pick">
            {groups.map((g) => (
              <div key={g.c}>
                <h3 className="mb-2 text-sm font-semibold">{CATEGORY[g.c]}</h3>
                <div className="grid gap-2 sm:grid-cols-2">
                  {g.items.map((s) => (
                    <label key={s.id} className={`block cursor-pointer rounded-md border bg-panel p-3 has-[:focus-visible]:outline has-[:focus-visible]:outline-3 has-[:focus-visible]:outline-[#2f6fd6] ${selected === s.id ? 'border-ink shadow-[inset_4px_0_0_var(--color-ink)]' : 'border-rule hover:border-ink-2'}`}>
                      <input type="radio" name="scenario" className="sr-only" checked={selected === s.id} onChange={() => setSelected(s.id)} />
                      <span className="block font-semibold leading-snug">{s.title}</span>
                      <span className="mt-1 block font-mono text-xs text-ink-2">{s.alert}</span>
                    </label>
                  ))}
                </div>
              </div>
            ))}
          </div>
        </section>

        <aside className="lg:sticky lg:top-6 lg:self-start">
          <div className="rounded-lg border border-rule bg-panel p-5">
            <h2 className="mb-1 font-semibold">{chosen?.title ?? 'Pick an incident'}</h2>
            {chosen && <p className="mb-4 text-sm text-ink-2">{chosen.description}</p>}
            <fieldset className="mb-4">
              <legend className="mb-2 text-sm font-semibold">What the agent may do</legend>
              {SCOPES.map((s) => (
                <label key={s} className="flex items-center gap-2 py-0.5 text-sm">
                  <input type="checkbox" checked={scopes.includes(s)} disabled={s === 'READ'}
                    onChange={(e) => setScopes(e.target.checked ? [...scopes, s] : scopes.filter((x) => x !== s))} />
                  {{ READ: 'See services and deploys', LOGS: 'Read logs', METRICS: 'Read metrics', RESTART: 'Restart a service (with approval)', ROLLBACK: 'Roll back a deploy (with approval)' }[s]}
                </label>
              ))}
            </fieldset>
            <label className="mb-5 flex items-start gap-2 text-sm">
              <input type="checkbox" checked={dryRun} onChange={(e) => setDryRun(e.target.checked)} className="mt-1" />
              <span>Dry run: record the actions it would take, execute none</span>
            </label>
            <button type="button" onClick={start} disabled={busy || !chosen}
              className="w-full rounded-md bg-ink px-4 py-2.5 font-semibold text-white hover:bg-black disabled:opacity-40">
              {busy ? 'Starting…' : 'Page the agent'}
            </button>
            {error && <p role="alert" className="mt-3 text-sm text-blocked">{error}</p>}
            {status && (
              <p className="mt-3 text-xs text-ink-2">
                Model {status.model}. {status.publicRunsToday} of {status.publicRunsPerDay} demo runs used today (free model tier).
                {!status.modelConfigured && <span className="text-blocked"> No model key is configured on the server yet.</span>}
              </p>
            )}
          </div>
        </aside>
      </div>

      {recent.length > 0 && (
        <section className="mt-12">
          <h2 className="mb-3 text-sm font-semibold text-ink-2">Recent incidents</h2>
          <ul className="divide-y divide-rule rounded-lg border border-rule bg-panel">
            {recent.slice(0, 10).map((i) => (
              <li key={i.publicId}>
                <Link to={`/incidents/${i.publicId}`} className="flex flex-wrap items-baseline justify-between gap-2 px-4 py-2.5 hover:bg-ground">
                  <span className="font-semibold">{i.title}{i.environment === 'RENDER' && <span className="ml-2 text-xs font-normal text-approval">real service</span>}</span>
                  <span className="text-sm text-ink-2">{statusLabel[i.status] ?? i.status} · {new Date(i.createdAt).toLocaleString()}</span>
                </Link>
              </li>
            ))}
          </ul>
        </section>
      )}
    </div>
  )
}
