import { NavLink, Route, Routes } from 'react-router-dom'
import HomePage from './pages/HomePage'
import IncidentPage from './pages/IncidentPage'
import AuditPage from './pages/AuditPage'
import EvalPage from './pages/EvalPage'
import SafetyPage from './pages/SafetyPage'
import AdminPage from './pages/AdminPage'

const links = [
  { to: '/', label: 'Incidents' },
  { to: '/evaluation', label: 'Test results' },
  { to: '/safety', label: 'How it stays safe' },
  { to: '/audit', label: 'Audit log' },
  { to: '/admin', label: 'Admin' },
]

export default function App() {
  return (
    <div className="flex min-h-screen flex-col">
      <a href="#main" className="sr-only focus:not-sr-only focus:absolute focus:left-3 focus:top-3 bg-panel px-3 py-2">Skip to content</a>
      <header className="bg-band text-white">
        <div className="mx-auto flex max-w-6xl flex-wrap items-center gap-x-8 gap-y-2 px-5 py-3">
          <NavLink to="/" className="flex items-center gap-2 font-bold tracking-tight text-white">
            <img src="/favicon.svg" alt="" width={26} height={26} />On-call agent
          </NavLink>
          <nav aria-label="Main" className="flex flex-wrap gap-1">
            {links.map((l) => (
              <NavLink key={l.to} to={l.to} end={l.to === '/'}
                className={({ isActive }) => `rounded px-3 py-1.5 text-sm ${isActive ? 'bg-white text-ink' : 'text-white/75 hover:bg-white/10 hover:text-white'}`}>
                {l.label}
              </NavLink>
            ))}
          </nav>
        </div>
      </header>
      <main id="main" className="mx-auto w-full max-w-6xl flex-1 px-5 pb-20 pt-8">
        <Routes>
          <Route path="/" element={<HomePage />} />
          <Route path="/incidents/:id" element={<IncidentPage />} />
          <Route path="/audit" element={<AuditPage />} />
          <Route path="/evaluation" element={<EvalPage />} />
          <Route path="/safety" element={<SafetyPage />} />
          <Route path="/admin" element={<AdminPage />} />
        </Routes>
      </main>
      <footer className="border-t border-rule py-6 text-center text-xs text-ink-2">
        Public runs use a simulated production system. Source on <a className="underline" href="https://github.com/Dimple9812/AI-agent-takes-actions-safely-">GitHub</a>.
      </footer>
    </div>
  )
}
