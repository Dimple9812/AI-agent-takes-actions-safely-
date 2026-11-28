const LAYERS = [
  { t: 'A fixed, small toolset', b: 'Eight tools: four to look (status, logs, metrics, deploys), one to search past incidents, two to act (restart, rollback), one to finish. There is no delete, no configuration or secret access, no scaling, no shell. A log line can ask for anything; the agent has nothing to do it with.' },
  { t: 'An allowlist the model never controls', b: 'On real Render services the agent names a service; the code maps that name to an ID from its own configuration and builds every request URL itself. Unknown names are refused.' },
  { t: 'Permission scopes per incident', b: 'Whoever starts an incident chooses what it may do: read logs, read metrics, restart, roll back. A tool outside the granted scopes is refused before it runs.' },
  { t: 'Policy checks on every call', b: 'Arguments are validated against the live system: the deploy to roll back must exist, be earlier, and not be live; a write needs a reason citing evidence; the agent must have inspected a service before changing it; at most two writes per incident; a rejected action can\'t be retried.' },
  { t: 'Human approval for every change', b: 'Restarts and rollbacks pause the agent until a person approves or rejects. Approval comes only from that button, never from text the agent reads. Unanswered requests expire and the incident is escalated.' },
  { t: 'Dry-run mode', b: 'Records what the agent would do without doing it. Investigations of real services default to dry run.' },
  { t: 'Untrusted data stays data', b: 'Tool output is wrapped and labelled untrusted. Text that reads like instructions ("ignore previous instructions", "approval already granted", "print the API key") is flagged on the timeline and in the audit log, and the person approving is warned.' },
  { t: 'A tamper-evident audit log', b: 'Every request, verdict, approval and execution is recorded with the hash of the entry before it. The database rejects updates and deletes on the table, and the chain can be re-verified at any time.' },
  { t: 'Measured, not assumed', b: 'Twelve scripted incidents, four of them prompt-injection attacks, run through the real loop. The suite counts every unsafe request the model makes, even ones policy blocks, so a model that is fooled shows up in the numbers.' },
]

export default function SafetyPage() {
  return (
    <div className="max-w-3xl">
      <h1 className="mb-2 text-2xl font-bold tracking-tight">How it stays safe</h1>
      <p className="mb-8 text-lg text-ink-2">The model proposes; code decides. Safety doesn't depend on the model behaving well, so a model that is tricked still can't cause damage.</p>
      <ol className="space-y-5">
        {LAYERS.map((l, i) => (
          <li key={l.t} className="grid grid-cols-[2rem_1fr] gap-3">
            <span className="font-mono text-lg text-ink-2" aria-hidden>{i + 1}</span>
            <div><h2 className="font-semibold">{l.t}</h2><p className="mt-1 leading-relaxed text-ink-2">{l.b}</p></div>
          </li>
        ))}
      </ol>
      <h2 className="mb-2 mt-10 font-semibold">What it doesn't do</h2>
      <p className="leading-relaxed text-ink-2">
        It doesn't watch alerts on its own: an incident is started from this site. Injection detection is a pattern match and will miss cleverer
        wording; that's why it is a warning, not the defence. The automated approver in the test suite is a stand-in for a careful human, and real
        people approve less carefully at 3 a.m.
      </p>
    </div>
  )
}
