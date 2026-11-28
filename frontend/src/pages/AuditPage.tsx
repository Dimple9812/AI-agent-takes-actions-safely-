import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { api, type AuditRow } from '../api'
import Gate from '../components/Gate'

export default function AuditPage() {
  const [params] = useSearchParams()
  const incident = params.get('incident') ?? undefined
  const [rows, setRows] = useState<AuditRow[] | null>(null)
  const [check, setCheck] = useState<{ valid: boolean; rows: number; firstBadRow?: number } | null>(null)
  const [error, setError] = useState<string | null>(null)
  useEffect(() => {
    api.audit(incident).then(setRows).catch((e) => setError(e.message))
    api.verify().then(setCheck).catch(() => {})
  }, [incident])

  return (
    <div>
      <h1 className="mb-2 text-2xl font-bold tracking-tight">Audit log</h1>
      <p className="mb-4 max-w-3xl text-ink-2">
        Every decision about an action is written here: requested, allowed, blocked, dry-run, approved, rejected, executed. The table is
        append-only (the database refuses edits and deletes), and each entry includes the hash of the one before, so changing history breaks the chain.
      </p>
      {check && (
        <p role="status" className={`mb-6 inline-block rounded-md border px-3 py-1.5 text-sm font-semibold ${check.valid ? 'border-allowed/40 text-allowed' : 'border-blocked bg-blocked-wash text-blocked'}`}>
          {check.valid ? `Hash chain verified: all ${check.rows} entries intact` : `Chain broken at entry ${check.firstBadRow}`}
        </p>
      )}
      {incident && <p className="mb-3 text-sm">Showing incident <Link className="underline" to={`/incidents/${incident}`}>{incident}</Link>. <Link className="underline" to="/audit">Show all</Link></p>}
      {error && <p role="alert" className="text-blocked">{error}</p>}
      {rows && (
        <div className="overflow-x-auto rounded-lg border border-rule bg-panel">
          <table className="w-full text-sm">
            <thead><tr className="border-b border-rule text-left">
              <th className="px-3 py-2">Time (UTC)</th><th>Who</th><th>What</th><th>Tool</th><th>Decision</th><th>Detail</th><th>Hash</th>
            </tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id} className="border-b border-rule/60 align-top">
                  <td className="whitespace-nowrap px-3 py-1.5 font-mono text-xs">{r.at.replace('T', ' ').slice(0, 19)}</td>
                  <td className="pr-3">{r.actor}</td>
                  <td className="pr-3">{r.action.toLowerCase().replaceAll('_', ' ')}</td>
                  <td className="pr-3 font-mono text-xs">{r.tool ?? ''}</td>
                  <td className="pr-3"><Gate decision={r.decision} /></td>
                  <td className="max-w-md pr-3 text-xs text-ink-2"><span className="line-clamp-3">{r.detail}</span></td>
                  <td className="pr-3 font-mono text-xs text-ink-2" title={r.hash}>{r.hash.slice(0, 10)}…</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  )
}
