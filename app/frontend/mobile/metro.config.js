const { createHash } = require('node:crypto');
const { getDefaultConfig } = require('expo/metro-config');

const config = getDefaultConfig(__dirname);

// Expo inlines public build values into transformed modules. A cached App.tsx
// must not carry a previous API origin or Courier flags into another build.
const inputs = Object.keys(process.env)
  .filter(key => key.toUpperCase().startsWith('EXPO_PUBLIC_') || key.toUpperCase() === 'EXPO_NO_CLIENT_ENV_VARS')
  .sort()
  .map(key => [key, process.env[key]]);
const profile = createHash('sha256').update(JSON.stringify(inputs)).digest('hex');
config.cacheVersion = `${config.cacheVersion}:${profile}`;

module.exports = config;
