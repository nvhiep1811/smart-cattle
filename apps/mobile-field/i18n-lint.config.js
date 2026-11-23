const lingui = require('eslint-plugin-lingui');

/**
 * Folders whose text is fully in Lingui. Add a folder here when its screens are migrated: from then on a
 * hard-coded Vietnamese string there is a lint error instead of a silent gap in the English app.
 */
const TRANSLATED = ['src/i18n/**', 'src/components/ui/**', 'src/providers/**', 'src/api/**'];

// Source text is Vietnamese, so a string literal with Vietnamese letters is untranslated UI text; codes,
// class names, URLs and keys never contain them, which keeps the rule free of false alarms.
module.exports = {
  files: TRANSLATED,
  plugins: { lingui },
  rules: {
    'lingui/no-unlocalized-strings': ['error', { ignore: ['^[^À-ỹ]*$'], ignoreFunctions: ['console.*', 'Error'] }],
    // A warning: `${a.b}` still translates, only as {0}; prefer naming it for the translator.
    'lingui/no-expression-in-message': 'warn',
    'lingui/no-single-variables-to-translate': 'error',
    'lingui/t-call-in-function': 'error',
  },
};
