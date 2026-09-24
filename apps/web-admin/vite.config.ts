import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

// https://vite.dev/config/
export default defineConfig({
  envDir: '../../',
  plugins: [react(), tailwindcss()],
  server: {
    host: true,
    allowedHosts: true,
    proxy: {
      '/api': {
        target: process.env.APP_BASE_URL || 'http://localhost:8080',
        changeOrigin: true,
        // The browser sees /api as same-origin (as behind NGINX in production), so drop Origin:
        // otherwise Core's CORS allowlist rejects dev hosts such as admin.localhost with 403.
        configure: (proxy) => {
          proxy.on('proxyReq', (proxyReq) => proxyReq.removeHeader('origin'));
        },
      },
    },
  },
});
