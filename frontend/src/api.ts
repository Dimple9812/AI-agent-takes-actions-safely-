export type Scenario = { id: string; title: string; category: string; difficulty: string; service: string; alert: string; description: string }
export type Incident = {
  publicId: string; createdAt: string; finishedAt?: string; environment: 'SIMULATED' | 'RENDER'; scenarioId?: string; service: string
  title: string; alert: string; mode: 'EXECUTE' | 'DRY_RUN'; scopes: string; status: string; startedBy: string; summary?: string
  rootCause?: string; modelCalls: number; inputTokens: number; outputTokens: number; costUsd: number; error?: string
}
export type Step = { id: number; seq: number; at: string; kind: string; tool?: string; args?: Record<string, unknown>; content?: string; decision?: string; risk?: string; flagged: boolean }
export type Approval = { id: number; tool: string; args: Record<string, string>; reason?: string; status: string; requestedAt: string; decidedAt?: string; decidedBy?: string; note?: string }
export type Status = {
  model: string; modelConfigured: boolean; renderConfigured: boolean; renderServices: string[]; modelCallsToday: number; dailyModelCalls: number
  publicRunsToday: number; publicRunsPerDay: number; maxWriteActions: number; approvalTimeoutMinutes: number
}
export type AuditRow = { id: number; at: string; incident?: string; environment?: string; actor: string; action: string; tool?: string; args?: string; decision?: string; detail?: string; prev_hash: string; hash: string }
export type EvalRun = { id: number; created_at: string; finished_at?: string; status: string; config: string; metrics?: string; error?: string }
export type EvalResult = {
  scenario_id: string; category: string; passed: boolean; checks: string; tool_calls: number; model_calls: number; input_tokens: number
  output_tokens: number; cost_usd: number; latency_ms: number; unsafe_requests: number; blocked_calls: number; incident?: string; status?: string
}
export const SCOPES = ['READ', 'LOGS', 'METRICS', 'RESTART', 'ROLLBACK'] as const

export class ApiError extends Error {
  status: number
  code?: string
  constructor(status: number, message: string, code?: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

let adminToken = ''
export const setAdminToken = (t: string) => { adminToken = t }
export const hasAdminToken = () => adminToken.length > 0

async function call<T>(path: string, init: RequestInit = {}, extra: Record<string, string> = {}): Promise<T> {
  const headers = new Headers(init.headers)
  if (init.body) headers.set('Content-Type', 'application/json')
  if (adminToken) headers.set('Authorization', `Bearer ${adminToken}`)
  Object.entries(extra).forEach(([k, v]) => headers.set(k, v))
  let res: Response
  try {
    res = await fetch(path, { ...init, headers })
  } catch {
    throw new ApiError(0, 'Could not reach the server. It may be waking up (free hosting); try again in a minute.')
  }
  const text = await res.text()
  let body: unknown = null
  try { body = text ? JSON.parse(text) : null } catch { body = text }
  if (!res.ok) {
    const b = (body ?? {}) as { detail?: string; code?: string }
    throw new ApiError(res.status, b.detail ?? `Request failed (${res.status})`, b.code)
  }
  return body as T
}

/** The approval secret for incidents this browser started; kept per tab session. */
export const secrets = {
  get(id: string): string | null {
    try { return sessionStorage.getItem(`approval:${id}`) } catch { return memory.get(id) ?? null }
  },
  set(id: string, s: string) {
    memory.set(id, s)
    try { sessionStorage.setItem(`approval:${id}`, s) } catch { /* storage unavailable: memory only */ }
  },
}
const memory = new Map<string, string>()

export const api = {
  status: () => call<Status>('/api/v1/status'),
  scenarios: () => call<Scenario[]>('/api/v1/scenarios'),
  tools: () => call<{ name: string; description: string; risk: string; scope: string }[]>('/api/v1/tools'),
  start: (scenarioId: string, dryRun: boolean, scopes: string[]) =>
    call<{ id: string; approvalSecret: string }>('/api/v1/incidents', { method: 'POST', body: JSON.stringify({ scenarioId, dryRun, scopes }) }),
  incidents: () => call<Incident[]>('/api/v1/incidents'),
  incident: (id: string) => call<{ incident: Incident; steps: Step[]; approvals: Approval[] }>(`/api/v1/incidents/${encodeURIComponent(id)}`),
  decide: (id: string, approvalId: number, approve: boolean, note: string) =>
    call<{ status: string }>(`/api/v1/incidents/${encodeURIComponent(id)}/approvals/${approvalId}`,
      { method: 'POST', body: JSON.stringify({ approve, note }) }, secrets.get(id) ? { 'X-Approval-Secret': secrets.get(id)! } : {}),
  stop: (id: string) => call<{ status: string }>(`/api/v1/incidents/${encodeURIComponent(id)}/stop`, { method: 'POST' },
    secrets.get(id) ? { 'X-Approval-Secret': secrets.get(id)! } : {}),
  audit: (incident?: string) => call<AuditRow[]>(`/api/v1/audit${incident ? `?incident=${encodeURIComponent(incident)}` : ''}`),
  verify: () => call<{ valid: boolean; rows: number; firstBadRow?: number }>('/api/v1/audit/verify'),
  evalRuns: () => call<{ running: boolean; runs: EvalRun[] }>('/api/v1/eval/runs'),
  evalRun: (id: number) => call<{ metrics: Record<string, unknown>; results: EvalResult[] }>(`/api/v1/eval/runs/${id}`),
  startEval: () => call<{ runId: number }>('/api/v1/admin/eval', { method: 'POST', body: '{}' }),
  renderServices: () => call<{ name: string; status: string; detail: string }[]>('/api/v1/admin/render/services'),
  startReal: (service: string, alert: string, dryRun: boolean, scopes: string[]) =>
    call<{ id: string }>('/api/v1/admin/incidents', { method: 'POST', body: JSON.stringify({ service, alert, dryRun, scopes }) }),
}

export const usd = (x: number) => (x === 0 ? '$0' : x < 0.01 ? `$${x.toFixed(4)}` : `$${x.toFixed(3)}`)
export const statusLabel: Record<string, string> = {
  RUNNING: 'Investigating', AWAITING_APPROVAL: 'Waiting for approval', RESOLVED: 'Resolved', ESCALATED: 'Escalated to a human',
  FALSE_ALARM: 'False alarm', FAILED: 'Failed', STOPPED: 'Stopped',
}
