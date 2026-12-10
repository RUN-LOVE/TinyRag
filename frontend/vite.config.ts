import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

const backend = process.env.TINYRAG_DEV_BACKEND ?? 'http://localhost:8083'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    proxy: {
      '/api': backend,
      '/ws/chat': { target: backend, ws: true },
    },
  },
})
