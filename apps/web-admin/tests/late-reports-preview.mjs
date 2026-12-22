// Local Playwright fixture only: real LateReports, query hooks and HTTP client; no real account.
import { createServer } from 'vite';

const entry = 'virtual:late-reports-test';
const server = await createServer({
  envDir: false,
  server: { host: '127.0.0.1', port: 46218, strictPort: true, watch: null, hmr: false },
  plugins: [
    {
      name: 'late-reports-preview',
      configResolved(config) {
        config.server.proxy = undefined;
      },
      resolveId(id) {
        if (id === entry) return '\0' + id;
      },
      load(id) {
        if (id !== '\0' + entry) return;
        return `
        import { createElement as h } from 'react';
        import { createRoot } from 'react-dom/client';
        import { BrowserRouter } from 'react-router-dom';
        import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
        import { I18nProvider } from '@lingui/react';
        import { i18n } from '@lingui/core';
        import { messages as vi } from '/src/locales/vi.ts';
        import { messages as en } from '/src/locales/en.ts';
        import { LateReports } from '/src/modules/tenant/health/components/LateReports.tsx';
        import '/src/styles/index.css';
        const locale = location.hash === '#en' ? 'en' : 'vi';
        i18n.loadAndActivate({ locale, messages: locale === 'en' ? en : vi });
        const client = new QueryClient({defaultOptions:{queries:{retry:false}}});
        createRoot(document.getElementById('root')).render(
          h(BrowserRouter, null, h(I18nProvider, { i18n },
            h(QueryClientProvider, {client}, h(LateReports,{farmId:"farm"})))));
      `;
      },
      configureServer(instance) {
        instance.middlewares.use('/__late-reports', async (_, response) => {
          response.setHeader('Content-Type', 'text/html; charset=utf-8');
          response.end(
            await instance.transformIndexHtml(
              '/__late-reports',
              '<!doctype html><div id="root" style="height:100dvh"></div>' +
                '<script type="module" src="/@id/virtual:late-reports-test"></script>',
            ),
          );
        });
      },
    },
  ],
});
await server.listen();
setTimeout(() => server.close(), 900000).unref();
console.log('Ready for late report tests');
