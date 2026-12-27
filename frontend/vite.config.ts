import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// 开发代理：前端 5173 → 后端 8081，避免 CORS 与 cookie 问题
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8081',
        changeOrigin: true,
      },
    },
  },
})
