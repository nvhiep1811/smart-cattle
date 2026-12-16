// Some Hermes builds omit PluralRules. Lingui needs it even on a mounted,
// inactive screen when switching languages. Keep native support where available.
import '@formatjs/intl-pluralrules/polyfill.js';
import '@formatjs/intl-pluralrules/locale-data/en.js';
import '@formatjs/intl-pluralrules/locale-data/vi.js';
