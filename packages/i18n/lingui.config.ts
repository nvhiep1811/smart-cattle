import { defineConfig } from '@lingui/conf';

// Text shared by web-admin and mobile-field, including support-core's ticket labels and task-core's task phases. Vietnamese is the source; `pseudo` stretches and accents every
// message so untranslated or clipped text stands out.
export default defineConfig({
  sourceLocale: 'vi',
  locales: ['vi', 'en', 'pseudo'],
  pseudoLocale: 'pseudo',
  fallbackLocales: { default: 'vi' },
  catalogs: [
    {
      path: '<rootDir>/locales/{locale}',
      include: ['<rootDir>/src', '<rootDir>/../support-core/src', '<rootDir>/../task-core/src'],
      exclude: ['**/generated/**', '**/*.test.ts'],
    },
  ],
  compileNamespace: 'ts',
});
