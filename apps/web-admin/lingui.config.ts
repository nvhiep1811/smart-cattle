import { defineConfig } from '@lingui/conf';

// Text owned by web-admin. Shared text (errors, statuses) lives in @smartcattle/i18n and is merged at runtime.
export default defineConfig({
  sourceLocale: 'vi',
  locales: ['vi', 'en', 'pseudo'],
  pseudoLocale: 'pseudo',
  fallbackLocales: { default: 'vi' },
  catalogs: [
    {
      path: '<rootDir>/src/locales/{locale}',
      include: ['<rootDir>/src'],
      exclude: ['**/generated/**'],
    },
  ],
  compileNamespace: 'ts',
});
