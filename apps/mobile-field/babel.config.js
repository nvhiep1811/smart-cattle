module.exports = function (api) {
  api.cache(true);
  return {
    // babel-preset-expo adds the react-native-worklets plugin (Reanimated 4) by itself.
    presets: [['babel-preset-expo', { jsxImportSource: 'nativewind' }], 'nativewind/babel'],
    // Lingui macros (t`…`, <Trans>) become catalog lookups at build time.
    plugins: ['@lingui/babel-plugin-lingui-macro'],
  };
};
