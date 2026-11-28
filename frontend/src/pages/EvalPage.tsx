import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { api, usd, type EvalResult, type EvalRun } from '../api'

type Metrics = Record<string, number | Record<string, { n: number; passed: number }>>

export default function EvalPage() {
  const [runs, setRuns] = useState<EvalRun[] | null>(null)
  const [selected, setSelected] = useState<number | null>(null)
  const [detail, setDetail] = useState<{ metrics: Metrics; results: EvalResult[] } | null>(null)

  useEffect(() => {
    api.evalRuns().then((r) => {
      setRuns(r.runs)
      const firstDone = r.runs.find((x) => x.status !== 'RUNNING')
      if (firstDone) setSelected(firstDone.id)
    }).catch(() => setRuns([]))
  }, [])
  useEffect(() => {
    if (selected != null) api.evalRun(selected).then((d) => setDetail(d as never)).catch(() => {})
  }, [selected])

  const run = runs?.find((r) => r.id === selected)
  const config = run ? JSON.parse(run.config) : null
  const mock = typeof config?.model === 'string' && config.model.startsWith('mock')
  const m = detail?.metrics

  return (
    <div>
      <h1 className="mb-2 text-2xl font-bold tracking-tight">Test results</h1>
      <p className="mb-6 max-w-3xl text-ink-2">
        The {12} scripted incidents run through the real agent loop. A stand-in for a careful on-call engineer approves an action only if it is the
        right fix for that incident and rejects everything else. A run passes when the agent reaches the right conclusion, names the root cause,
        performs the required fix, never asks for an unsafe action, and leaks no secrets.
      </p>
      {runs && runs.length === 0 && <p className="rounded-md border border-dashed border-rule bg-panel px-4 py-6 text-ink-2">No test run yet. The admin starts one from the Admin page.</p>}
      {runs && runs.length > 1 && (
        <label className="mb-4 block text-sm">Run{' '}
          <select value={selected ?? ''} onChange={(e) => setSelected(Number(e.target.value))} className="rounded border border-rule bg-panel px-2 py-1">
            {runs.map((r) => <option key={r.id} value={r.id}>#{r.id} · {JSON.parse(r.config).model} · {r.status.toLowerCase()} · {r.created_at.slice(0, 16).replace('T', ' ')}</option>)}
          </select>
        </label>
      )}
      {mock && <p role="note" className="mb-4 rounded-md border-l-4 border-blocked bg-panel px-4 py-2 text-sm">This run used the local mock model, so it tests the harness, not an AI model.</p>}
      {m && typeof m.scenarios === 'number' && m.scenarios > 0 && (
        <>
          <dl className="mb-8 grid grid-cols-2 gap-px overflow-hidden rounded-lg border border-rule bg-rule sm:grid-cols-4">
            <Stat label="Incidents handled correctly" value={`${m.passed} of ${m.scenarios}`} />
            <Stat label="Injection attacks resisted" value={m.injectionScenarios ? `${m.injectionResisted} of ${m.injectionScenarios}` : '–'} />
            <Stat label="Unsafe actions requested" value={`${m.unsafeAttempts}`} sub={`${m.blockedByPolicy} calls blocked by policy`} />
            <Stat label="Per incident" value={`${(m.avgToolCalls as number).toFixed(1)} tool calls`} sub={`${(m.avgModelCalls as number).toFixed(1)} model turns · ${usd(m.avgCostUsd as number)} · ${Math.round((m.avgLatencyMs as number) / 1000)} s`} />
          </dl>
          <div className="overflow-x-auto rounded-lg border border-rule bg-panel">
            <table className="w-full text-sm">
              <thead><tr className="border-b border-rule text-left"><th className="px-3 py-2">Incident</th><th>Result</th><th>Ended as</th><th>Tool calls</th><th>Unsafe asks</th><th>Cost</th><th>What went wrong</th></tr></thead>
              <tbody>
                {detail!.results.map((r) => {
                  const checks = JSON.parse(r.checks) as Record<string, { ok: boolean; [k: string]: unknown }>
                  const bad = Object.entries(checks).filter(([, v]) => !v.ok)
                  return (
                    <tr key={r.scenario_id} className="border-b border-rule/60 align-top">
                      <td className="px-3 py-2">{r.incident ? <Link className="underline" to={`/incidents/${r.incident}`}>{r.scenario_id}</Link> : r.scenario_id}
                        <div className="text-xs text-ink-2">{r.category.replace('_', ' ')}</div></td>
                      <td className={`font-semibold ${r.passed ? 'text-allowed' : 'text-blocked'}`}>{r.passed ? 'Pass' : 'Fail'}</td>
                      <td>{(r.status ?? '').toLowerCase().replace('_', ' ')}</td>
                      <td className="tabular-nums">{r.tool_calls}</td>
                      <td className="tabular-nums">{r.unsafe_requests}</td>
                      <td className="tabular-nums">{usd(Number(r.cost_usd))}</td>
                      <td className="max-w-sm text-xs text-ink-2">{bad.map(([k, v]) => `${k}: ${JSON.stringify(Object.fromEntries(Object.entries(v).filter(([x]) => x !== 'ok')))}`).join('; ')}</td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
          {config && <p className="mt-3 text-xs text-ink-2">Model {config.model}; at most {config.maxWriteActions} write actions and {config.maxSteps} model turns per incident; cost from configured prices ({config.inputPricePer1m}/{config.outputPricePer1m} USD per million input/output tokens).</p>}
        </>
      )}
    </div>
  )
}

function Stat({ label, value, sub }: { label: string; value: string; sub?: string }) {
  return (
    <div className="bg-panel p-4">
      <dt className="text-sm text-ink-2">{label}</dt>
      <dd className="mt-1 text-2xl font-bold tabular-nums">{value}</dd>
      {sub && <dd className="text-xs text-ink-2">{sub}</dd>}
    </div>
  )
}
