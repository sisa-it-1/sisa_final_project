import { env } from 'node:process'
import { fileURLToPath } from 'node:url'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

export default defineConfig(({ command, mode, isPreview }) => ({
  // Only the designated development server participates until production verification.
  define: {
    'import.meta.env.AUTH_ORIGIN': JSON.stringify(
      command === 'serve' && mode === 'development' && !isPreview ? 'http://127.0.0.1:5174' : null,
    ),
  },
  plugins: [react(), tailwindcss()],
  server: {
    proxy: {
      // Match Nginx's /api/ location and preserve the browser's Host and Origin.
      '^/api/': {
        target: env.DEV_API_PROXY_TARGET || 'http://127.0.0.1:28080',
        changeOrigin: false,
      },
    },
  },
  preview: { proxy: {} },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
}))
