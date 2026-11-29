import { test, expect } from '@playwright/test';
import { configurationKeys, parseStartupConfiguration } from '../src/admin/platform-configuration-data';
import { createAdminSession } from '../src/admin/session';
const result = { scope: 'CURRENT_DEPLOYMENT_STARTUP', environment: 'TEST', rollout: 'SANDBOX', capturedAt: '2026-11-27T00:00:00.123455Z', observedAt: '2026-11-27T00:00:00.123456Z', access: 'READ_ONLY_RESTART_REQUIRED', flags: configurationKeys.map(key => ({ key, owner: key.split('.')[0], schema: 'BOOLEAN', sensitivity: 'NON_SECRET_OPERATIONAL_METADATA', configuredEnabled: false })), coverage: { configurationVersions: 'SOURCE_NOT_IMPLEMENTED', changeApprovals: 'SOURCE_NOT_IMPLEMENTED', scheduledRollouts: 'SOURCE_NOT_IMPLEMENTED', runtimeHealth: 'NOT_INFERRED' } };
test('D8 decoder binds exact eight ordered flags owners booleans and missing-source coverage', () => {
  expect(parseStartupConfiguration(result, 'TEST').flags).toHaveLength(8);
  for (const change of [{ scope: 'ALL' }, { environment: 'LOCAL' }, { rollout: 'PRODUCTION' }, { access: 'WRITE' }, { flags: [] }, { flags: result.flags.slice(1) }, { flags: [...result.flags].reverse() }, { secret: 'private' }, { coverage: { ...result.coverage, runtimeHealth: 'UP' } }]) expect(() => parseStartupConfiguration({ ...result, ...change }, 'TEST')).toThrow('RESPONSE_INVALID');
  for (const change of [{ key: 'smtp.password' }, { owner: 'merchant' }, { configuredEnabled: 'false' }, { configuredEnabled: 0 }, { healthy: true }, { version: 'v1' }]) expect(() => parseStartupConfiguration({ ...result, flags: [{ ...result.flags[0], ...change }, ...result.flags.slice(1)] }, 'TEST')).toThrow('RESPONSE_INVALID');
});
test('D8 timestamps preserve microsecond ordering and reject invalid calendar offset and overprecision', () => {
  for (const change of [{ capturedAt: '2026-11-27T00:00:00.123457Z' }, { observedAt: '2026-02-30T00:00:00Z' }, { observedAt: '2026-11-27T07:00:00+07:00' }, { observedAt: '2026-11-27T00:00:00.1234567Z' }]) expect(() => parseStartupConfiguration({ ...result, ...change }, 'TEST')).toThrow('RESPONSE_INVALID');
  expect(parseStartupConfiguration({ ...result, capturedAt: '2026-11-27T00:00:00.1Z' }, 'TEST').capturedAt.endsWith('.1Z')).toBe(true);
});
test('D8 transport is private GET only rejects custom filters and checks response headers', async () => {
  const now = Date.now(), actor = '10000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';let privateHeaders = true;const calls: { path: string; init: RequestInit | undefined }[] = [];
  const user = { id: actor, username: 'synthetic', displayName: 'Synthetic', email: 'synthetic@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: ['ADMIN_DASHBOARD_READ', 'ADMIN_TECHNICAL_READ'].map(role => ({ role, scopeType: 'IDENTITY', scopeId: realm })) };
  const client = createAdminSession({ protocol: () => 'https:', now: () => now, lock: work => work(), fetch: async (url, init) => {
    const path = String(url);calls.push({ path, init });
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-d8-csrf-challenge-long' });
    if (path.endsWith('/me')) return Response.json(user);
    if (path.endsWith('/login')) return Response.json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(now + 28800000).toISOString(), user });
    return Response.json(result, { headers: privateHeaders ? { 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer', 'X-Content-Type-Options': 'nosniff', 'X-Request-Id': actor } : {} });
  } });
  await client.login('synthetic', 'Synthetic-only-password!42');await client.read('configuration', new URLSearchParams(), value => parseStartupConfiguration(value, 'TEST'));
  const request = calls.at(-1)!;expect(request.path).toBe('/api/v1/admin/platform/configuration');expect(request.init?.method).toBe('GET');expect(request.init?.cache).toBe('no-store');expect(request.init?.body).toBeUndefined();
  const count = calls.length;await expect(client.read('configuration', new URLSearchParams({ key: 'smtp.password' }), value => value)).rejects.toThrow('VALIDATION_FAILED');expect(calls).toHaveLength(count);
  privateHeaders = false;await expect(client.read('configuration', new URLSearchParams(), value => value)).rejects.toThrow('RESPONSE_INVALID');
});
