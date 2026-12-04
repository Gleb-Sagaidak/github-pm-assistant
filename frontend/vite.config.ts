import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// In development the browser talks to this server only, and the backend is reached through the proxy.
// `changeOrigin` makes the backend see itself as the host, so the redirect URL it gives GitHub at sign-in is the
// one registered in the GitHub App (http://localhost:8080/login/oauth2/code/github). Cookies belong to the host
// `localhost` whatever the port, so the session set on :8080 is also sent from :5173.
const backend = { target: 'http://localhost:8080', changeOrigin: true }

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': backend,
      '/oauth2': backend,
      '/login': backend,
      '/logout': backend,
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: './src/test-setup.ts',
    css: false,
  },
})
