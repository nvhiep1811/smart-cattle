// https://docs.expo.dev/guides/using-eslint/
const { defineConfig } = require('eslint/config');
const expoConfig = require('eslint-config-expo/flat');
const i18nRules = require('./i18n-lint.config.js');

module.exports = defineConfig([
  expoConfig,
  {
    // Expo Router declarations and compiled Lingui catalogs are generated code.
    ignores: ['dist/*', '.expo/types/**', 'src/i18n/locales/*.ts'],
  },
  i18nRules,
]);
