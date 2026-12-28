import { test, expect } from '@playwright/test';
import { parseOperationsSites, hasOperationsAccess, initialSite } from '../src/customer/operations-access';
import { createStaffClient } from '../src/customer/staff-client';

const now = Date.parse('2027-01-01T00:00:00Z');
const first = {
  id: '11111111-0000-4000-8000-000000000001', code: 'FIRST', type: 'STATION', name: 'Trạm A',
  version: 1, state: 'ACTIVE', effectiveFrom: new Date(now).toISOString(), effectiveTo: null,
  capabilities: ['SITE_READ', 'STATION_INTAKE', 'LINEHAUL_RECEIVING'],
  permissions: ['SITE_READ', 'STATION_INTAKE', 'STATION_INVENTORY_READ'],
  permissionsUntil: new Date(now + 60000).toISOString(),
};
const second = {
  ...first, id: '11111111-0000-4000-8000-000000000002', code: 'SECOND', name: 'Trạm B',
  permissions: ['SITE_READ', 'DELIVERY_ELIGIBILITY_READ', 'RECEIVING_READ', 'DELIVERY_ASSIGNMENT_READ'],
};

test('site capabilities and exact current grants must coexist at the same site', () => {
  const [a, b] = parseOperationsSites({ sites: [first, second] }, now);
  expect(hasOperationsAccess(a, 'station', now)).toBe(true);
  expect(hasOperationsAccess(b, 'station', now)).toBe(false);
  expect(hasOperationsAccess(b, 'delivery-assignments', now)).toBe(true);
  expect(hasOperationsAccess(a, 'delivery-assignments', now)).toBe(false);
  expect(hasOperationsAccess({ ...a, type: 'HUB' }, 'station', now)).toBe(false);
  expect(hasOperationsAccess({ ...a, capabilities: ['SITE_READ'] }, 'station', now)).toBe(false);
  expect(hasOperationsAccess(a, 'counter', now)).toBe(false);
  expect([a, b].some(site => hasOperationsAccess(site, 'delivery-eligibility', now))).toBe(false);
  expect(hasOperationsAccess({ ...b, permissions: [...second.permissions, 'STATION_INVENTORY_READ'] }, 'delivery-eligibility', now)).toBe(true);
});

test('site selection is explicit for multiple grants and links must name exactly one visible site', () => {
  const rows = parseOperationsSites({ sites: [first, second] }, now);
  expect(initialSite(rows, '')).toBe('');
  expect(initialSite(rows.slice(0, 1), '')).toBe('FIRST');
  expect(initialSite(rows, '?site=SECOND')).toBe('SECOND');
  expect(initialSite(rows, '?site=UNKNOWN')).toBe('');
  expect(initialSite(rows, '?site=FIRST&site=SECOND')).toBe('');
});

test('site and permission expiry are exclusive and the earliest date wins', () => {
  const rows = parseOperationsSites({ sites: [first, { ...second, effectiveTo: new Date(now + 1000).toISOString() }] }, now);
  expect(hasOperationsAccess(rows[0], 'station', now + 59999)).toBe(true);
  expect(hasOperationsAccess(rows[0], 'station', now + 60000)).toBe(false);
  expect(hasOperationsAccess(rows[1], 'delivery-assignments', now + 1000)).toBe(false);
  expect(parseOperationsSites({ sites: [first] }, now - 1)).toEqual([]);
  expect(parseOperationsSites({ sites: [first] }, now + 60000)).toEqual([]);
});

test('no mixed directory or malformed grant can fall back to facility-only access', () => {
  const legacy: Partial<typeof second> = { ...second };
  delete legacy.permissions;
  delete legacy.permissionsUntil;
  expect(parseOperationsSites({ sites: [legacy] }, now)[0].permissions).toBeUndefined();
  for (const sites of [[first, legacy], [legacy, first], [first, first], [{ ...first, permissionsUntil: null }],
    [{ ...first, permissions: ['SITE_READ', 'SITE_READ'] }], [{ ...first, permissions: ['STATION_INTAKE'] }],
    [{ ...first, permissions: ['SITE_READ', ['STATION_INTAKE']] }], [{ ...first, unrecognized: true }]]) {
    expect(() => parseOperationsSites({ sites }, now)).toThrow('RESPONSE_INVALID');
  }
});

test('only the directory opts in to the operations v2 media type', async () => {
  const accept = 'application/vnd.argopost.ops-sites.v2+json';
  const transport: typeof fetch = async (url, init) => {
    const path = String(url);
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-ops-test-challenge' });
    if (path.endsWith('/refresh')) return Response.json({ accessToken: 'a'.repeat(128), accountId: first.id, expiresAt: new Date(now + 900000).toISOString() });
    if (path.endsWith('/me')) return Response.json({ accountId: first.id, displayName: 'Synthetic', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    const mime = path.endsWith('/sites') ? accept : 'application/vnd.argopost.station-cargo.v2+json';
    expect(new Headers(init?.headers).get('accept')).toBe(mime);
    return Response.json({ sites: [first] }, { headers: { 'content-type': mime } });
  };
  const client = createStaffClient({ fetch: transport, lock: run => run(), now: () => now }, 'OPERATIONS');
  await client.initialize();
  const parse = (v: unknown) => parseOperationsSites(v, now);
  expect(await client.operationsRequest('ops/sites', parse)).toHaveLength(1);
  await client.operationsRequest('ops/sites/' + first.id + '/inventory', parse);
});
