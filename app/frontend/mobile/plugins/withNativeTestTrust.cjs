const { withDangerousMod } = require('expo/config-plugins');
const { applyDebugTrust } = require('./nativeTestTrust.cjs');

module.exports = (config) => withDangerousMod(config, ['android', async (mod) => {
  await applyDebugTrust(mod.modRequest.platformProjectRoot);
  return mod;
}]);
