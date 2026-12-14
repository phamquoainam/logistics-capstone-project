// Register even when disabled so a later prebuild removes only our stale debug outputs.
module.exports = ({ config }) => {
  if (process.env.ARGOPOST_NATIVE_SHARED_TRUST === '1' && process.env.ARGOPOST_NATIVE_TEST_TRUST === '1') {
    throw new Error('NATIVE_SHARED_TRUST_ENVIRONMENT');
  }
  return ({
  ...config,
  plugins: [...(config.plugins ?? []), './plugins/withNativeTestTrust.cjs', './plugins/withNativeSharedTrust.cjs'],
  });
};
