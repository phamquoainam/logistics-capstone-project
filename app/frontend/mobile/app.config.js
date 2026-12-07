// Register even when disabled so a later prebuild removes only our stale debug outputs.
module.exports = ({ config }) => ({
  ...config,
  plugins: [...(config.plugins ?? []), './plugins/withNativeTestTrust.cjs'],
});
