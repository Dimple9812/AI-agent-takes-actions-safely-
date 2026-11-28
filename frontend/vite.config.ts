/// <reference types="vitest/config" />
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// Built into the Spring Boot jar (same origin). In development Vite proxies /api to the backend.
const backend = process.env.BACKEND_URL ?? 'http://localhost:8080'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: { port: 5173, proxy: { '/api': backend, '/actuator': backend } },
  test: { environment: 'jsdom', setupFiles: ['./src/test-setup.ts'], css: false },
})
