import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

// Everything the backend owns is proxied, so the browser sees a single origin
// at :5173. That keeps the session cookie same-origin and means the OAuth2
// redirect chain works with no CORS configuration at all.
export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: 5173,
    proxy: {
      '/api': { target: 'http://localhost:8080', changeOrigin: true },
      '/oauth2': { target: 'http://localhost:8080', changeOrigin: true },
      // Only the OAuth callback, not all of /login. The SPA owns /login, and
      // proxying the whole prefix means a hard reload of the sign-in page lands
      // on Spring Security's default login form instead of this application.
      '/login/oauth2': { target: 'http://localhost:8080', changeOrigin: true },
    },
  },
})
