const path = require('node:path');
const { getDefaultConfig } = require('expo/metro-config');
const { withNativeWind } = require('nativewind/metro');

const config = getDefaultConfig(__dirname);

// @lingui/core imports its ICU message compiler statically and uses it only outside production. Web bundlers
// tree-shake it away; Metro does not, so release builds resolve it to a stub (about 30 KB less per bundle).
const LINGUI_COMPILER = '@lingui/message-utils/compileMessage';
const NO_COMPILER = path.join(__dirname, 'src/i18n/no-message-compiler.ts');
const resolveRequest = config.resolver.resolveRequest;
config.resolver.resolveRequest = (context, moduleName, platform) => {
  // Explicit local Expo Go fixture. Never substitute the entry on release builds.
  if (
    process.env.NODE_ENV === 'development' &&
    process.env.SMARTCATTLE_VISUAL_TEST === '1' &&
    platform === 'android' &&
    moduleName === 'expo-router/entry-classic'
  ) {
    return { type: 'sourceFile', filePath: path.join(__dirname, 'visual/index.tsx') };
  }
  if (moduleName === LINGUI_COMPILER && process.env.NODE_ENV === 'production') {
    return { type: 'sourceFile', filePath: NO_COMPILER };
  }
  return (resolveRequest ?? context.resolveRequest)(context, moduleName, platform);
};

module.exports = withNativeWind(config, { input: './global.css' });
