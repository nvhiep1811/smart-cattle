import lingui from 'eslint-plugin-lingui';

/**
 * Folders whose text is fully in Lingui. Add a folder here when its screens are migrated: from then on a
 * hard-coded Vietnamese string there is a lint error instead of a silent gap in the English app.
 */
export const TRANSLATED = [
  'src/App.tsx',
  'src/i18n.ts',
  'src/api/**',
  'src/components/**',
  'src/contexts/**',
  'src/hooks/**',
  'src/layouts/**',
  'src/modules/**',
  'src/routes/**',
  'src/utils/**',
];

// Source text is Vietnamese, so a string literal with Vietnamese letters is untranslated UI text; codes,
// class names, URLs and keys never contain them, which keeps the rule free of false alarms.
export const i18nRules = {
  files: TRANSLATED,
  // Sample data (dashboard fixtures, the demo tenant) for blocks the backend does not serve yet; not interface text.
  ignores: ['src/api/admin/fixtures/**', 'src/contexts/TenantContext.tsx'],
  plugins: { lingui },
  rules: {
    'lingui/no-unlocalized-strings': [
      'error',
      { ignore: ['^[^À-ỹ]*$'], ignoreFunctions: ['console.*', 'Error'] },
    ],
    // A warning: `${a.b}` still translates, only as {0}; prefer naming it for the translator.
    'lingui/no-expression-in-message': 'warn',
    'lingui/no-single-variables-to-translate': 'error',
    'lingui/t-call-in-function': 'error',
  },
};
