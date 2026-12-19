import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { handbackDetail, handbackPage } from '../src/customer/station-handback';

const id = (n: number) => '88888888-8888-4888-8888-' + String(n).padStart(12, '0');
const confirmedAt = '2026-12-17T15:00:00.123456Z';
const selected = { confirmation: id(1), shipment: id(2), count: 2, confirmedAt };
const first = { parcel: id(3), scan: id(12), scannedAt: '2026-12-17T15:02:00Z' };
const second = { parcel: id(4), scan: null, scannedAt: null };
const detail = { stationVersion: 5, summary: selected, parcels: [first, second] };

test('bound cursor advances across 20 rows without accepting stale or overlapping pages', () => {
  const items = Array.from({ length: 20 }, (_, index) => ({ ...selected, confirmation: id(index + 1) }));
  const cursor = { after: id(20), stationVersion: 5 };
  const page = { stationVersion: 5, items, next: cursor };
  expect(handbackPage(page)).toEqual(page);
  expect(handbackPage({ ...page, items: [{ ...selected, confirmation: id(21) }], next: null }, cursor).items).toHaveLength(1);
  for (const wrong of [{ ...page, next: { ...cursor, after: id(19) } }, { ...page, items: items.slice(1) },
    { ...page, items: [...items, selected] }, { ...page, items: [selected, selected], next: null },
    { ...page, items: [{ ...selected, courier: id(44) }], next: null }, { ...page, internal: true }])
    expect(() => handbackPage(wrong)).toThrow('RESPONSE_INVALID');
  expect(() => handbackPage(page, cursor)).toThrow('RESPONSE_INVALID');
  expect(() => handbackPage({ stationVersion: 6, items: [], next: null }, cursor)).toThrow('RESPONSE_INVALID');
});

test('detail matches the selected Station version, receipt summary and exact scan set', () => {
  expect(handbackDetail(detail, 5, selected)).toEqual(detail);
  for (const wrong of [{ ...detail, stationVersion: 6 }, { ...detail, summary: { ...selected, shipment: id(40) } },
    { ...detail, parcels: [first] }, { ...detail, parcels: [first, first] }, { ...detail, parcels: [second, first] },
    { ...detail, parcels: [first, { ...second, scan: first.scan, scannedAt: first.scannedAt }] },
    { ...detail, parcels: [first, { ...second, scan: first.scan }] },
    { ...detail, parcels: [{ ...first, scannedAt: '2026-12-17T14:00:00Z' }, second] },
    { ...detail, parcels: [{ ...first, label: 'private' }, second] }])
    expect(() => handbackDetail(wrong, 5, selected)).toThrow('RESPONSE_INVALID');
});

test('scan order follows the original confirmation to PostgreSQL precision', () => {
  const at = (scannedAt: string) => handbackDetail({ ...detail, parcels: [{ ...first, scannedAt }, second] }, 5, selected);
  expect(at(confirmedAt).parcels[0].scan).toBe(first.scan);
  expect(at('2026-12-17T15:00:00.123457Z').parcels[0].scan).toBe(first.scan);
  expect(() => at('2026-12-17T15:00:00.123455Z')).toThrow('RESPONSE_INVALID');
  expect(() => at('2026-12-17T15:00:00.1234560001Z')).toThrow('RESPONSE_INVALID');
});

test('only an authenticated TEST operator can read a canonical queue path without write headers', async () => {
  for (const environment of ['TEST', 'LOCAL']) {
    let policy: string | undefined = 'no-store';
    const calls: string[] = [];
    const client = createStaffClient({ now: () => Date.parse(confirmedAt), lock: async work => work(), fetch: async (url, init) => {
      const path = String(url);
      if (path.includes('/handbacks')) {
        calls.push(path);
        expect(init?.method).toBe('GET');
        expect(init?.cache).toBe('no-store');
        expect(init?.body).toBeUndefined();
        expect(Object.keys(init?.headers ?? {})).toEqual(['Authorization']);
      }
      const body = path.endsWith('/csrf') ? { csrfToken: 'synthetic-csrf-token' }
        : path.endsWith('/login') ? { accessToken: 'o'.repeat(128), accountId: id(7), expiresAt: new Date(Date.parse(confirmedAt) + 900000).toISOString() }
          : path.endsWith('/me') ? { accountId: id(7), displayName: 'Test Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment } : {};
      return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json', ...(policy ? { 'Cache-Control': policy } : {}) } });
    } }, 'OPERATIONS');
    await client.login('ops@example.invalid', 'synthetic-password');
    if (environment === 'TEST') {
      const root = '/api/v1/ops/sites/' + id(3) + '/handbacks';
      await client.handbackRead(id(3), undefined, v => v);
      await client.handbackRead(id(3), { after: id(4), stationVersion: 5 }, v => v);
      await client.handbackRead(id(3), id(4), v => v);
      await expect(client.handbackRead(id(3), id(4) + '/confirm', v => v)).rejects.toThrow('VALIDATION_FAILED');
      expect(calls).toEqual([root, root + '?after=' + id(4) + '&stationVersion=5', root + '/' + id(4)]);
      for (const invalid of [undefined, 'private', 'max-age=120', 'x-no-store']) {
        policy = invalid;
        let parsed = false;
        await expect(client.handbackRead(id(3), undefined, () => { parsed = true; })).rejects.toThrow('RESPONSE_INVALID');
        expect(parsed).toBe(false);
      }
      policy = 'private, no-store';
      await client.handbackRead(id(3), id(4), v => v);
    } else {
      await expect(client.handbackRead(id(3), undefined, v => v)).rejects.toThrow('AUTHORITY_REQUIRED');
      expect(calls).toEqual([]);
    }
  }
});

test('clerk scan recovery is bound to the TEST actor and accepts only a private receipt', async () => {
  const input = { station: id(8), operator: id(7), stationVersion: 5, confirmation: id(1), shipment: id(2),
    parcel: id(4), label: 'AP-P-' + id(4).replaceAll('-', ''), key: id(10) };
  for (const environment of ['LOCAL', 'TEST']) {
    const posts: string[] = [];
    let receipt: unknown = { scan: id(9) };
    let policy = 'no-store';
    const client = createStaffClient({ now: () => Date.parse(confirmedAt), lock: async work => work(), fetch: async (url, init) => {
      const path = String(url);
      if (path.includes('/handbacks/')) {
        posts.push(path);
        expect(init?.method).toBe('POST');
        expect(init?.cache).toBe('no-store');
        expect(init?.headers).toMatchObject({ 'Idempotency-Key': input.key, 'X-CSRF-Token': 'synthetic-csrf-token' });
        if (path.endsWith('/confirm') || JSON.parse(String(init?.body)).operation === 'CONFIRM') {
          expect(JSON.parse(String(init?.body))).toEqual({ operation: 'CONFIRM', stationVersion: 5,
            confirmation: id(1), shipment: id(2), confirmed: true, scanIds: [id(11), id(12)] });
        } else expect(JSON.parse(String(init?.body))).toEqual({ operation: 'SCAN', stationVersion: 5, confirmation: id(1),
          shipment: id(2), parcel: id(4), label: input.label });
      }
      const value = path.endsWith('/csrf') ? { csrfToken: 'synthetic-csrf-token' }
        : path.endsWith('/login') ? { accessToken: 'o'.repeat(128), accountId: id(7), expiresAt: new Date(Date.parse(confirmedAt) + 900000).toISOString() }
          : path.endsWith('/me') ? { accountId: id(7), displayName: 'Test Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment } : receipt;
      return new Response(JSON.stringify(value), { status: 200, headers: { 'Content-Type': 'application/json', 'Cache-Control': policy } });
    } }, 'OPERATIONS');
    await client.login('ops@example.invalid', 'synthetic-password');
    for (const action of ['scans', 'recovery'] as const) {
      await expect(client.handbackScan({ ...input, operator: id(8) }, action)).rejects.toThrow('AUTHORITY_REQUIRED');
      if (environment === 'LOCAL') {
        await expect(client.handbackScan(input, action)).rejects.toThrow('AUTHORITY_REQUIRED');
        expect(posts).toEqual([]);
        continue;
      }
      for (const wrong of [{ parcel: id(3) }, { label: input.label + ' ' }, { stationVersion: 0 }, { key: 'invalid' }])
        await expect(client.handbackScan({ ...input, ...wrong }, action)).rejects.toThrow('VALIDATION_FAILED');
      const count = posts.length;
      policy = 'no-store';
      receipt = { scan: id(9) };
      expect(await client.handbackScan(input, action)).toBe(id(9));
      receipt = { scan: id(9), clerk: id(7) };
      await expect(client.handbackScan(input, action)).rejects.toThrow('OUTCOME_UNKNOWN');
      policy = 'private';
      receipt = { scan: id(9) };
      await expect(client.handbackScan(input, action)).rejects.toThrow('RESPONSE_INVALID');
      expect(posts.slice(count)).toEqual(Array(3).fill('/api/v1/ops/sites/' + input.station + '/handbacks/' + action));
    }
    const original = { operator: id(7), station: id(8), stationVersion: 5, confirmation: id(1),
      shipment: id(2), key: input.key, confirmed: true as const, scanIds: [id(11), id(12)] };
    for (const action of ['confirm', 'recovery'] as const) {
      const start = posts.length;
      await expect(client.handbackConfirmation({ ...original, operator: id(8) }, action)).rejects.toThrow('AUTHORITY_REQUIRED');
      if (environment === 'LOCAL') {
        await expect(client.handbackConfirmation(original, action)).rejects.toThrow('AUTHORITY_REQUIRED');
        expect(posts).toEqual([]);
        continue;
      }
      for (const scanIds of [[], [id(11), id(11)], ['invalid']])
        await expect(client.handbackConfirmation({ ...original, scanIds }, action)).rejects.toThrow('VALIDATION_FAILED');
      policy = 'no-store';
      receipt = { receipt: id(15), count: 2 };
      expect(await client.handbackConfirmation(original, action)).toEqual(receipt);
      for (receipt of [{receipt:id(15),count:1}, {receipt:id(15),count:2,movement:id(7)}])
        await expect(client.handbackConfirmation(original, action)).rejects.toThrow('OUTCOME_UNKNOWN');
      expect(posts.slice(start)).toEqual(Array(3).fill('/api/v1/ops/sites/' + input.station + '/handbacks/' + action));
    }
  }
});
