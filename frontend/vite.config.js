import { env } from 'node:process'
import { fileURLToPath } from 'node:url'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

function resolveAuthOrigin({ command, mode, isPreview }) {
  if (isPreview) return null
  if (command === 'serve' && mode === 'development') {
    const port = env.DOCKER_NGINX_PORT
    if (port === undefined) return 'http://127.0.0.1:5174'
    if (!/^[1-9][0-9]{0,4}$/.test(port) || Number(port) > 65535) {
      throw new Error('DOCKER_NGINX_PORT must be a decimal port between 1 and 65535')
    }
    // Keep Docker's host-only cookies separate from those on standalone Vite.
    return new URL(`http://localhost:${port}`).origin
  }
  if (command !== 'build' || mode !== 'production') return null

  const origin = env.AUTH_PUBLIC_ORIGIN
  if (origin === undefined) return null

  const url = URL.parse(origin)
  if (url?.protocol !== 'https:' || url.origin !== origin || origin.includes('*') || origin.includes(',')) {
    throw new Error('AUTH_PUBLIC_ORIGIN must be a single canonical HTTPS origin without a trailing slash')
  }
  return origin
}

export default defineConfig(options => ({
  define: {
    'import.meta.env.AUTH_ORIGIN': JSON.stringify(resolveAuthOrigin(options)),
  },
  plugins: [react(), tailwindcss()],
  server: {
    proxy: env.DOCKER_NGINX_PORT === undefined ? {
      // Match Nginx's /api/ location and preserve the browser's Host and Origin.
      '^/api/': {
        target: env.DEV_API_PROXY_TARGET || 'http://127.0.0.1:28080',
        changeOrigin: false,
      },
    } : {},
  },
  preview: { proxy: {} },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
}))
