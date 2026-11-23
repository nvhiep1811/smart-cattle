import { defineConfig } from '@lingui/conf';

// Text owned by mobile-field. Shared text (errors, statuses) lives in @smartcattle/i18n and is merged at runtime.
export default defineConfig({
  sourceLocale: 'vi',
  locales: ['vi', 'en', 'pseudo'],
  pseudoLocale: 'pseudo',
  fallbackLocales: { default: 'vi' },
  catalogs: [
    {
      path: '<rootDir>/src/i18n/locales/{locale}',
      include: ['<rootDir>/src'],
      exclude: ['**/__tests__/**'],
    },
  ],
  compileNamespace: 'ts',
});
