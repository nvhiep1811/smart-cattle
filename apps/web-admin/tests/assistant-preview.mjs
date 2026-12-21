// Local Playwright fixture only: real AssistantPage, query hooks and HTTP client; no real account.
import { createServer } from 'vite';

const entry = 'virtual:assistant-test';
const server = await createServer({
  envDir: false,
  server: { host: '127.0.0.1', port: 46217, strictPort: true, watch: null, hmr: false },
  plugins: [
    {
      name: 'assistant-preview',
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
        import AssistantPage from '/src/modules/tenant/assistant/pages/AssistantPage.tsx';
        import '/src/styles/index.css';
        const locale = location.hash === '#en' ? 'en' : 'vi';
        i18n.loadAndActivate({ locale, messages: locale === 'en' ? en : vi });
        const client = new QueryClient({defaultOptions:{queries:{retry:false}}});
        createRoot(document.getElementById('root')).render(
          h(BrowserRouter, null, h(I18nProvider, { i18n },
            h(QueryClientProvider, {client}, h(AssistantPage)))));
      `;
      },
      configureServer(instance) {
        instance.middlewares.use('/__assistant', async (_, response) => {
          response.setHeader('Content-Type', 'text/html; charset=utf-8');
          response.end(
            await instance.transformIndexHtml(
              '/__assistant',
              '<!doctype html><div id="root" style="height:100dvh"></div>' +
                '<script type="module" src="/@id/virtual:assistant-test"></script>',
            ),
          );
        });
      },
    },
  ],
});
await server.listen();
console.log('Ready for assistant tests');
