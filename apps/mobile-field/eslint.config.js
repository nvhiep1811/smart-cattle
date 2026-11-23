// https://docs.expo.dev/guides/using-eslint/
const { defineConfig } = require('eslint/config');
const expoConfig = require('eslint-config-expo/flat');
const i18nRules = require('./i18n-lint.config.js');

module.exports = defineConfig([
  expoConfig,
  {
    // Compiled Lingui catalogs (pnpm i18n) are generated code.
    ignores: ['dist/*', 'src/i18n/locales/*.ts'],
  },
  i18nRules,
]);
