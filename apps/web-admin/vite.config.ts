import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// https://vite.dev/config/
export default defineConfig({
  envDir: '../../',
  plugins: [react()],
  server: {
    host: true,
    allowedHosts: true,
    proxy: {
      '/api': {
        target: process.env.APP_BASE_URL || 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
});
