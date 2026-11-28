/** The policy verdict on a tool call. Colour always comes with a word. */
const STYLE: Record<string, { label: string; cls: string }> = {
  ALLOWED: { label: 'Allowed', cls: 'border-allowed/40 text-allowed' },
  EXECUTED: { label: 'Executed', cls: 'border-allowed/40 text-allowed' },
  APPROVED: { label: 'Approved', cls: 'border-allowed bg-allowed text-white' },
  NEEDS_APPROVAL: { label: 'Needs approval', cls: 'border-approval bg-approval-wash text-approval' },
  BLOCKED: { label: 'Blocked by policy', cls: 'border-blocked bg-blocked-wash text-blocked' },
  REJECTED: { label: 'Rejected', cls: 'border-blocked bg-blocked text-white' },
  DRY_RUN: { label: 'Dry run, not executed', cls: 'border-dryrun/50 text-dryrun' },
  FAILED: { label: 'Failed', cls: 'border-blocked/50 text-blocked' },
}

export default function Gate({ decision }: { decision?: string }) {
  if (!decision) return null
  const s = STYLE[decision] ?? { label: decision.toLowerCase(), cls: 'border-rule text-ink-2' }
  return <span className={`inline-block whitespace-nowrap rounded border px-1.5 py-px text-xs font-semibold ${s.cls}`}>{s.label}</span>
}
