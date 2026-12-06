import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ mode }) => {
  const { SERVER_PORT = '8080' } = loadEnv(mode, '..', 'SERVER_')

  return {
    plugins: [react()],
    server: {
      proxy: {
        '/api': `http://127.0.0.1:${SERVER_PORT}`,
      },
    },
  }
})
