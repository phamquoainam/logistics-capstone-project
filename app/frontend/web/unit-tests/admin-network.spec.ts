import { test, expect } from '@playwright/test';
import { createAdminSession } from '../src/admin/session';
import { pickupInstant, parsePickupDay, validOperatingHours, parseCoveragePage, parseCoverageRevision, parseNetworkHistory, parseNetworkReceipt } from '../src/admin/network-data';
import type { NetworkWrite } from '../src/admin/network-data';

const actor = '10000000-0000-4000-8000-000000000001', target = '20000000-0000-4000-8000-000000000001', realm = '30000000-0000-4000-8000-000000000001', key = '40000000-0000-4000-8000-000000000001';
const now = Date.parse('2026-12-02T00:00:00Z'), roles = ['ADMIN_DASHBOARD_READ', 'ADMIN_MERCHANT_READ', 'ADMIN_NETWORK_READ', 'ADMIN_SHIPMENT_READ', 'ADMIN_FINANCE_READ', 'ADMIN_TECHNICAL_READ', 'ADMIN_NETWORK_WRITE'];
const command: NetworkWrite = { kind: 'site', key, target, version: 2, body: { reason: 'Synthetic network revision' } };
const receipt = { operationId: key, targetId: target, operation: 'SITE_VERSION', committedVersion: 3, outcome: 'COMMITTED', replayed: false };
const json = (value: unknown, extra: Record<string, string> = {}, status = 200) => Response.json(value, { status, headers: { 'Cache-Control': 'no-store', ...extra } });
function fixture(handle: (path: string, init: RequestInit) => Response | Promise<Response>, grants = roles) {
  let time = now;const calls: { path: string; init: RequestInit }[] = [], account = { id: actor, username: 'synthetic.network', displayName: 'Synthetic Network Admin', email: 'network@example.invalid', status: 'ACTIVE', emailVerified: true, version: 1, grants: grants.map(role => ({ role, scopeType: 'IDENTITY', scopeId: realm })) };
  const client = createAdminSession({ protocol: () => 'https:', now: () => time, lock: work => work(), fetch: async (url, init = {}) => {
    const path = String(url);calls.push({ path, init });if (path.endsWith('/csrf')) return json({ csrfToken: 'synthetic-csrf-challenge-network' });if (path.endsWith('/me')) return json(account);if (path.startsWith('/api/v1/auth/')) return json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(time + 28800000).toISOString(), user: account });return handle(path, init);
  } });return { client, calls, account, advance: (milliseconds: number) => { time += milliseconds; } };
}
test('explicit seventh Network grant admits only the Network write conjunction', async () => {
  const f = fixture(() => json(receipt, { ETag: '"v3"', Location: '/api/v1/admin/carrier-sites/' + target }, 201));await f.client.login('synthetic.network', 'synthetic-password');expect(f.client.hasNetworkWrite()).toBe(true);expect(f.client.hasIdentityManagement()).toBe(false);
  expect(await f.client.networkWrite(command, value => parseNetworkReceipt(value, command))).toEqual(receipt);expect(f.client.pendingNetwork()).toBeUndefined();expect(f.calls.at(-1)).toMatchObject({ path: '/api/v1/admin/carrier-sites/' + target + '/versions', init: { method: 'POST', body: JSON.stringify(command.body), headers: { 'If-Match': '"v2"', 'Idempotency-Key': key } } });
  await expect(f.client.workforceRead('list', value => value)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });
});
test('six READ roles and ordinary IAM never gain Network write', async () => {
  for (const roles of [['ADMIN_DASHBOARD_READ', 'ADMIN_NETWORK_READ'], ['IDENTITY_MANAGEMENT']]) {
    const f = fixture(() => { throw new Error('transport must not be called'); }, roles);await f.client.login('synthetic.network', 'synthetic-password');expect(f.client.hasNetworkWrite()).toBe(false);await expect(f.client.networkWrite(command, value => value)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });expect(f.calls.some(call => call.path.includes('/carrier-'))).toBe(false);
  }
  const malformed = fixture(() => json({}), ['ADMIN_DASHBOARD_READ', 'ADMIN_NETWORK_WRITE']);await expect(malformed.client.login('synthetic.network', 'synthetic-password')).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
});
test('lost outcome keeps exact command across remount and relogin, denies a new key and never auto retries', async () => {
  let writes = 0;const f = fixture(() => { if (++writes === 1) throw new Error('synthetic response loss');return json({ ...receipt, replayed: true }, { ETag: '"v3"', Location: '/api/v1/admin/carrier-sites/' + target }, 201); });await f.client.login('synthetic.network', 'synthetic-password');
  await expect(f.client.networkWrite(command, value => parseNetworkReceipt(value, command))).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });expect(writes).toBe(1);expect(f.client.pendingNetwork()).toEqual(command);
  f.client.discard();expect(f.client.pendingNetwork()).toBeUndefined();await f.client.login('synthetic.network', 'synthetic-password');expect(f.client.pendingNetwork()).toEqual(command);
  await expect(f.client.networkWrite({ ...command, key: realm }, value => value)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });expect(writes).toBe(1);
  expect((await f.client.networkWrite(f.client.pendingNetwork()!, value => parseNetworkReceipt(value, command))).replayed).toBe(true);expect(writes).toBe(2);expect(f.client.pendingNetwork()).toBeUndefined();
});
test('invalid success binding remains unknown; semantic open-work denial clears the pending command', async () => {
  const invalid = fixture(() => json(receipt, { ETag: '"v4"', Location: '/api/v1/admin/carrier-sites/' + target }, 201));await invalid.client.login('synthetic.network', 'synthetic-password');await expect(invalid.client.networkWrite(command, value => parseNetworkReceipt(value, command))).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });expect(invalid.client.pendingNetwork()).toEqual(command);
  const denied = fixture(() => json({ code: 'RESOURCE_IN_USE' }, {}, 409));await denied.client.login('synthetic.network', 'synthetic-password');await expect(denied.client.networkWrite(command, value => value)).rejects.toMatchObject({ code: 'RESOURCE_IN_USE' });expect(denied.client.pendingNetwork()).toBeUndefined();
});
test('actor generation change after dispatch preserves unknown outcome and its key', async () => {
  let release!: (response: Response) => void;const f = fixture(() => new Promise<Response>(resolve => { release = resolve; }));await f.client.login('synthetic.network', 'synthetic-password');const sent = f.client.networkWrite(command, value => parseNetworkReceipt(value, command));await expect.poll(() => typeof release).toBe('function');f.client.discard();release(json(receipt, { ETag: '"v3"', Location: '/api/v1/admin/carrier-sites/' + target }, 201));await expect(sent).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });await f.client.login('synthetic.network', 'synthetic-password');expect(f.client.pendingNetwork()).toEqual(command);
});
test('history refuses a foreign target, extra private fields and unordered versions', () => {
  const item = { id: target, version: 2, code: 'SYNTHETIC-A', type: 'STATION', provenance: 'SIMULATION', configuration: { name: 'Synthetic Station', locationText: 'Synthetic public address', areaCode: 'SIM-A1', latitude: null, longitude: null, timezone: 'Asia/Ho_Chi_Minh', operatingHours: { MON: ['08:00-17:00'] }, capabilities: ['SITE_READ'], state: 'ACTIVE', effectiveFrom: new Date(now).toISOString(), effectiveTo: null } };
  expect(parseNetworkHistory({ items: [item], nextBeforeVersion: null }, 'site', target).items).toHaveLength(1);
  for (const items of [[{ ...item, id: actor }], [{ ...item, staffEmail: 'forbidden@example.invalid' }], [item, item]]) expect(() => parseNetworkHistory({ items, nextBeforeVersion: null }, 'site', target)).toThrow();expect(() => parseNetworkHistory({ items: [item], nextBeforeVersion: 2 }, 'site', target)).toThrow();
});


test('refresh cannot transfer a queued privileged command to a different account', async () => {
  const f = fixture(() => { throw new Error('privileged transport must not run'); });await f.client.login('synthetic.network', 'synthetic-password');f.advance(880000);f.account.id = target;
  await expect(f.client.networkWrite(command, value => value)).rejects.toMatchObject({ code: 'SESSION_INVALID' });expect(f.calls.some(call => call.path.includes('/carrier-'))).toBe(false);expect(f.client.getSnapshot().status).toBe('guest');
  f.account.id = actor;await f.client.login('synthetic.network', 'synthetic-password');expect(f.client.pendingNetwork()).toEqual(command);
});

test('Coverage draft/publish share the pending command guard and retain their exact ETag', async () => {
  const create: NetworkWrite = { kind: 'coverage', key, body: { reason: 'Synthetic coverage draft' } };
  let writes = 0;const f = fixture(() => { if (++writes === 1) throw Error('synthetic response loss');return json({ ...receipt, operation: 'COVERAGE_CREATE', committedVersion: 1, replayed: true }, { ETag: '"v1"', Location: '/api/v1/admin/network-coverage/' + target }, 201); });
  await f.client.login('synthetic.network', 'synthetic-password');await expect(f.client.networkWrite(create, value => parseNetworkReceipt(value, create))).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  await expect(f.client.networkWrite(command, value => value)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });expect(writes).toBe(1);
  expect((await f.client.networkWrite(create, value => parseNetworkReceipt(value, create))).replayed).toBe(true);expect(f.calls.at(-1)?.path).toBe('/api/v1/admin/network-coverage');
  const publish: NetworkWrite = { kind: 'coverage', target, version: 1, key, body: { reason: 'Synthetic coverage publication' } };
  const publisher = fixture(() => json({ ...receipt, operation: 'COVERAGE_PUBLISH', committedVersion: 2 }, { ETag: '"v2"', Location: '/api/v1/admin/network-coverage/' + target }));await publisher.client.login('synthetic.network', 'synthetic-password');
  expect((await publisher.client.networkWrite(publish, value => parseNetworkReceipt(value, publish))).committedVersion).toBe(2);expect(publisher.calls.at(-1)).toMatchObject({ path: '/api/v1/admin/network-coverage/' + target + '/publish', init: { headers: { 'If-Match': '"v1"' } } });
});

test('Coverage admin projection rejects foreign target, state/version drift and leaked audit fields', () => {
  const row = { id: target, version: 1, state: 'DRAFT', provenance: 'LOCAL_TEST', configuration: { datasetVersion: 'ARGO-SIM-COVERAGE-1', serviceCode: 'ROAD_STANDARD', fromAreaCode: 'SIM-A1', toAreaCode: 'SIM-B1', originSiteId: actor, destinationSiteId: realm, linkId: key, effectiveFrom: new Date(now).toISOString(), effectiveTo: null } };
  expect(parseCoveragePage({ items: [row], nextCursor: null }).items).toHaveLength(1);
  for (const value of [{ ...row, id: actor }, { ...row, state: 'PUBLISHED' }, { ...row, reason: 'private audit reason' }]) expect(() => parseCoverageRevision(value, target)).toThrow();
  expect(() => parseCoveragePage({ items: [row, row], nextCursor: null })).toThrow();
});


test('Receiving-capable history preserves the accepted Hub and final Station catalog', () => {
  for (const [type, capabilities] of [['HUB', ['SITE_READ', 'LINEHAUL_RECEIVING']], ['STATION', ['SITE_READ', 'STATION_INTAKE', 'LINEHAUL_RECEIVING']]] as const) {
    const item = { id: target, version: 2, code: 'SYNTHETIC-A', type, provenance: 'SIMULATION', configuration: { name: 'Synthetic Receiving site', locationText: 'Synthetic public address', areaCode: 'SIM-A1', latitude: null, longitude: null, timezone: 'Asia/Ho_Chi_Minh', operatingHours: {}, capabilities, state: 'ACTIVE', effectiveFrom: new Date(now).toISOString(), effectiveTo: null } };
    expect(parseNetworkHistory({ items: [item], nextBeforeVersion: null }, 'site', target).items).toEqual([item]);
  }
});

test('Network history rejects coerced site fields, incompatible and malformed capabilities', () => {
  const item = { id: target, version: 2, code: 'SYNTHETIC-A', type: 'STATION', provenance: 'SIMULATION', configuration: { name: 'Synthetic Station', locationText: 'Synthetic public address', areaCode: 'SIM-A1', latitude: null, longitude: null, timezone: 'Asia/Ho_Chi_Minh', operatingHours: {}, capabilities: ['SITE_READ'], state: 'ACTIVE', effectiveFrom: new Date(now).toISOString(), effectiveTo: null } };
  for (const malformed of [
    { ...item, type: ['STATION'] },
    { ...item, type: [['HUB']] },
    { ...item, configuration: { ...item.configuration, state: ['INACTIVE'] } },
    { ...item, configuration: { ...item.configuration, state: [['ACTIVE']] } },
    { ...item, type: 'HUB', configuration: { ...item.configuration, capabilities: ['STATION_INTAKE'] } },
  ]) {
    expect.soft(() => parseNetworkHistory({ items: [malformed], nextBeforeVersion: null }, 'site', target)).toThrow('RESPONSE_INVALID');
  }
  for (const capabilities of [null, {}, ['UNKNOWN_CAPABILITY'], ['SITE_READ', 'SITE_READ'], [['SITE_READ']], [true], [12], ['SITE_READ', 'STATION_INTAKE', 'LINEHAUL_RECEIVING', 'UNKNOWN_CAPABILITY']]) {
    expect(() => parseNetworkHistory({ items: [{ ...item, configuration: { ...item.configuration, capabilities } }], nextBeforeVersion: null }, 'site', target)).toThrow('RESPONSE_INVALID');
  }
});

test('operating hours preserve working days and reject overlaps and malformed windows', () => {
  expect(validOperatingHours({ MON: ['08:00-12:00', '12:00-17:00'], SAT: [] })).toBe(true);
  expect(validOperatingHours({})).toBe(true);
  for (const invalid of [{ SUN: ['23:59-00:01'] }, { SUN: ['08:00-08:00'] }, { MON: ['08:00-13:00', '12:30-18:30'] },
    { XYZ: [] }, { TUE: ['00:00-10:00', '11:00-13:00', '14:00-17:00'] }, { WED: ['24:00-24:01'] }, null]) {
    expect(validOperatingHours(invalid)).toBe(false);
  }
});

test('pickup uses station date, rejects DST ambiguity and cross-day data', () => {
  expect(pickupInstant('2031-02-11', '06:30', 'Asia/Ho_Chi_Minh')).toBe('2031-02-10T23:30:00.000Z');
  expect(pickupInstant('2026-03-08', '02:30', 'America/New_York')).toBeUndefined();
  expect(pickupInstant('2026-11-01', '01:30', 'America/New_York')).toBeUndefined();
  const day = { stationId: target, stationVersion: 1, date: '2031-02-11', closed: false, closureVersion: 0,
    zoneId: 'Asia/Ho_Chi_Minh', slots: [{ id: realm, version: 1, datasetVersion: 'TEST', serviceCode: 'ROAD_ECO',
      areaCode: 'A1', capacity: 2, booked: 1, startsAt: '2031-02-10T23:30:00Z', endsAt: '2031-02-11T00:00:00Z' }] };
  expect(parsePickupDay(day, target, day.date)).toEqual(day);
  expect(() => parsePickupDay(day, realm, day.date)).toThrow();
  expect(() => parsePickupDay({ ...day, date: '2031-02-10' }, target, '2031-02-10')).toThrow();
  expect(() => parsePickupDay({ ...day, slots: [...day.slots, ...day.slots] }, target, day.date)).toThrow();
});

test('pickup requires network grants and preserves the exact request if the receipt cannot be verified', async () => {
  const request = { stationId: target, key, body: { operation: 'CLOSURE' as const, stationVersion: 2, date: '2031-02-11', expectedVersion: 1, reason: 'Synthetic reopening', closed: false } };
  for (const grants of [['ADMIN_DASHBOARD_READ'], ['ADMIN_DASHBOARD_READ', 'ADMIN_NETWORK_READ']]) {
    const f = fixture(() => { throw new Error('unexpected request'); }, grants);
    await f.client.login('synthetic.network', 'synthetic-password');
    if (grants.length === 1) await expect(f.client.pickupDay(target, request.body.date)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });
    await expect(f.client.writePickup(request)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });
    expect(f.calls.some(c => c.path.includes('pickup-calendar'))).toBe(false);
  }
  let count = 0;
  const f = fixture(() => json({ operationId: key, targetId: realm, committedVersion: 2, replayed: count > 0 },
    { ETag: ++count === 1 ? '"v1"' : '"v2"' }));
  await f.client.login('synthetic.network', 'synthetic-password');
  await expect(f.client.writePickup(request)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(f.client.pendingPickup(target)).toEqual(request);
  await expect(f.client.writePickup({ ...request, key: realm })).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(await f.client.writePickup(request)).toEqual({ version: 2, replayed: true });
  expect(count).toBe(2);
  expect(f.client.pendingPickup(target)).toBeUndefined();
});
