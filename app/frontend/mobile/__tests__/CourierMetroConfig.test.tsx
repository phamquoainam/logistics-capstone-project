// Metro loads the config once per invocation. Exercise independent loads without
// starting a bundler or changing the machine environment.
jest.mock('expo/metro-config', () => ({
  getDefaultConfig: () => ({ cacheVersion: 'expo-default' }),
}));

function cacheVersion(env: Record<string, string | undefined>) {
  const original = jest.replaceProperty(process, 'env', { NODE_ENV: process.env.NODE_ENV, ...env });
  try {
    let version = '';
    jest.isolateModules(() => {
      version = jest.requireActual<{ cacheVersion: string }>('../metro.config.js').cacheVersion;
    });
    return version;
  } finally {
    original.restore();
  }
}

test('separates Android builds when the origin or an inlined Courier switch changes', () => {
  const base = { EXPO_PUBLIC_API_BASE_URL: 'https://localhost:5443', EXPO_PUBLIC_COURIER_HANDOVER_ROUTING_V2: '0' };
  const disabled = cacheVersion(base);
  expect(disabled).toMatch(/^expo-default:[a-f0-9]{64}$/);
  for (const change of [
    { EXPO_PUBLIC_COURIER_HANDOVER_ROUTING_V2: '1' },
    { EXPO_PUBLIC_COURIER_TRANSPORT_ROUTING_V2: '1' },
    { EXPO_PUBLIC_API_BASE_URL: 'https://localhost:5444' },
    { EXPO_NO_CLIENT_ENV_VARS: '1' },
  ]) {
    expect(cacheVersion({ ...base, ...change })).not.toEqual(disabled);
  }
  expect(cacheVersion(base)).toEqual(disabled);
});

test('ignores private environment changes and public variable order', () => {
  const pickup = { EXPO_PUBLIC_COURIER_PICKUP_READ: '1' };
  const offline = { EXPO_PUBLIC_COURIER_PICKUP_OFFLINE: '0' };
  expect(cacheVersion({ ...pickup, ...offline, PRIVATE_TEST_VALUE: 'one' }))
    .toBe(cacheVersion({ ...offline, ...pickup, PRIVATE_TEST_VALUE: 'two' }));
});
