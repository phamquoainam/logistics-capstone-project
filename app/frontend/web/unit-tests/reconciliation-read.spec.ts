import { test, expect } from '@playwright/test';
import { historyBody, historyPage, previewSummary } from '../src/customer/reconciliation-data';
import { reconciliationSession } from '../src/customer/staff-client';

const org = '10000000-0000-4000-8000-000000000001';
const a = '10000000-0000-4000-8000-000000000023', b = 'f0000000-0000-4000-8000-000000000011';
const businessDate = '2026-12-17';
const first = { businessDate, limit: 2 };
const period = { periodId: org, businessDate, closedAt: '2026-12-18T01:01:05.123456Z', lineCount: 2, matchedVnd: '0' };
const pending = { shipmentId: a, expectedVnd: '1000', collectionId: org, collectedVnd: '1000',
  countReceiptId: null, acceptedVnd: null, outcome: 'COUNT_PENDING' };
const discrepancy = { ...pending, shipmentId: b, collectionId: a, countReceiptId: org, acceptedVnd: '0', outcome: 'DISCREPANCY' };
const data = { period, lines: [pending, discrepancy], nextShipment: null };

test('Finance keeps missing count and explicit zero distinct and validates exact totals', () => {
  const result = historyPage(data, 'history', first);
  expect(result.lines.map(x => x.acceptedVnd)).toEqual([null,'0']);
  const large = { ...data, period: { ...period, lineCount: 1000000000, matchedVnd: '9007199254740993' },
    nextShipment: b };
  expect(historyPage(large, 'history', first).period.matchedVnd).toBe('9007199254740993');
  const matched = { ...discrepancy, acceptedVnd: '1000', outcome: 'MATCHED' };
  const exact = { ...data, lines: [pending, matched], period: { ...period, matchedVnd: '1000' } };
  expect(historyPage(exact, 'history', first)).toEqual(exact);
  expect(() => historyPage(exact, 'exceptions', first)).toThrow();
  expect(() => historyPage({ ...exact, period }, 'history', first)).toThrow();
});
test('Finance rejects stale periods, unsafe disclosures, amounts and pagination', () => {
  for (const bad of [{ ...pending, actorId: org }, { ...pending, outcome: 'constructor' },
    { ...pending, acceptedVnd: '0' }, { ...pending, expectedVnd: 1000 }, { ...pending, collectedVnd: '-1' },
    { ...pending, expectedVnd: '9223372036854775808' }, { ...pending, countReceiptId: org, acceptedVnd: '1001' }]) {
    expect(() => historyPage({ ...data, lines: [bad,discrepancy] }, 'history', first)).toThrow();
  }
  for (const bad of [{ ...data, nextShipment: a }, { ...data, lines: [discrepancy,pending] },
    { ...data, lines: [pending,pending] }, { ...data, lines: [] }, { ...data, merchant: org }]) {
    expect(() => historyPage(bad, 'history', first)).toThrow();
  }
  const page = historyPage({ ...data, lines: [pending], nextShipment: a }, 'history', { ...first, limit: 1 });
  const query = { ...first, limit: 1, afterShipment: a };
  const second = { ...data, lines: [discrepancy] };
  expect(historyPage(second, 'history', query, page.period, page.continuation).lines[0]).toEqual(discrepancy);
  expect(() => historyPage(second, 'history', query, { ...period, periodId: b }, page.continuation)).toThrow();
  expect(() => historyPage({ ...second, lines: [pending] }, 'history', query, period, page.continuation)).toThrow();
  expect(historyPage({ ...data, lines: [] }, 'exceptions', first).lines).toEqual([]);
  expect(() => historyBody('close' as 'history', first)).toThrow();
  for (const bad of [{ ...first, limit: 51 }, { ...first, businessDate: '2026-02-29' }, { ...first, afterShipment: '../' }]) {
    expect(() => historyBody('history', bad)).toThrow();
  }
});

test('history reconciles the period across pages, including retries, totals and hidden last rows', () => {
  const query = { businessDate, limit: 1 };
  const firstLine = { ...pending, outcome: 'MATCHED', countReceiptId: org, acceptedVnd: '1000' };
  const secondLine = { ...discrepancy, outcome: 'MATCHED', acceptedVnd: '1000' };
  for (const matchedVnd of ['1000','2000','3000']) {
    const summary = { ...period, matchedVnd };
    const start = historyPage({ period: summary, lines: [firstLine], nextShipment: a }, 'history', query);
    const readLast = () => historyPage({ period: summary, lines: [secondLine], nextShipment: null },
      'history', { ...query, afterShipment: a }, start.period, start.continuation);
    if (matchedVnd === '2000') {
      expect(readLast().lines).toEqual([secondLine]);
      expect(readLast().lines).toEqual([secondLine]);
    } else expect(readLast).toThrow();
  }
  const summary = { ...period, lineCount: 3 };
  const start = historyPage({ period: summary, lines: [pending], nextShipment: a }, 'history', query);
  const end = { period: summary, lines: [discrepancy], nextShipment: null };
  const after = { ...query, afterShipment: a };
  expect(() => historyPage(end, 'history', after, summary, start.continuation)).toThrow();
  expect(() => historyPage(end, 'history', after, summary)).toThrow();
  const exceptions = historyPage({ period: summary, lines: [pending], nextShipment: a }, 'exceptions', query);
  expect(historyPage(end, 'exceptions', after, summary, exceptions.continuation).lines).toEqual([discrepancy]);
  expect(() => historyPage(end, 'exceptions', after, summary, start.continuation)).toThrow();
});

test('Finance rejects inconsistent cash evidence and non-canonical close times', () => {
  for (const bad of [
    { ...pending, outcome: 'COLLECTION_PENDING' },
    { ...pending, outcome: 'DISPUTE', collectedVnd: '999' },
    { ...pending, outcome: 'DISCREPANCY' },
    { ...pending, collectionId: null, collectedVnd: null },
    { ...discrepancy, outcome: 'SUBMISSION_PENDING' },
    { ...discrepancy, outcome: 'COUNT_PENDING' },
  ]) {
    expect(() => historyPage({ ...data, lines: [bad] }, 'exceptions', first)).toThrow();
  }
  expect(() => historyPage({ ...data, period: { ...period, closedAt: '2026-12-18T24:00:00Z' } }, 'history', first)).toThrow();
});

const summary = { businessDate, lineCount: 4, matchedCount: 2, matchedVnd: '9223372036854775807',
  snapshotDigest: '12'.repeat(32) };

test('preview refuses contradictory money, missing digest, stale day or extra evidence', () => {
  expect(previewSummary(summary, businessDate)).toEqual(summary);
  const pendingOnly = { ...summary, matchedCount: 0, matchedVnd: '0' };
  expect(previewSummary(pendingOnly, businessDate)).toEqual(pendingOnly);
  for (const edit of [{ businessDate: '2026-02-29' }, { actor: org }, { matchedVnd: 50000 }, { lineCount: 0 },
    { matchedVnd: '1' }, { matchedCount: -1 }, { matchedCount: 5 }, { matchedCount: 0 }, { matchedVnd: null },
    { matchedCount: 1.5 }, { matchedVnd: '9223372036854775808' }, { snapshotDigest: undefined }, { snapshotDigest: 'a' }]) {
    expect(() => previewSummary({ ...summary, ...edit }, businessDate)).toThrow('RESPONSE_INVALID');
  }
});

test('preview sends only the selected day and drops data after expiry or a cacheable response', async () => {
  const reply = () => Response.json(summary, { headers: { 'Cache-Control': 'no-store' } });
  const { calls, client } = transport(reply);
  await expect(client.preview(businessDate)).rejects.toMatchObject({ status: 401 });
  await client.start();
  expect(() => client.preview('0000-01-01')).toThrow('VALIDATION_FAILED');
  expect(await client.preview(businessDate)).toEqual(summary);
  const { path, init } = calls.at(-1)!;
  expect(path).toBe('/api/v1/finance-operations/organizations/' + org + '/reconciliation/preview');
  expect(init).toMatchObject({ method: 'POST', cache: 'no-store', mode: 'same-origin' });
  expect(JSON.parse(String(init.body))).toEqual({ businessDate });
  expect(new Headers(init.headers).has('Idempotency-Key')).toBe(false);
  const stale = transport(() => { stale.expire(); return reply(); });
  await stale.client.start();
  await expect(stale.client.preview(businessDate)).rejects.toMatchObject({ status: 401 });
  const cached = transport(() => Response.json(summary));
  await cached.client.start();
  await expect(cached.client.preview(businessDate)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
});

function transport(respond: () => Response = () => Response.json(data, { headers: { 'Cache-Control': 'no-store' } }),
  account: () => string = () => a) {
  const calls: { path: string; init: RequestInit }[] = [];
  let now = Date.parse('2026-12-18T08:00:00Z');
  const client = reconciliationSession(org, { now: () => now, lock: work => work(), fetch: async (input, init) => {
    const path = String(input);
    calls.push({ path, init: init! });
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 't'.repeat(24) });
    if (path.endsWith('/refresh')) return Response.json({ accountId: account(), accessToken: 'x'.repeat(120),
      expiresAt: new Date(now + 300000).toISOString() });
    if (path.endsWith('/logout')) return new Response(null, { status: 204 });
    return respond();
  } });
  return { client, calls, expire: () => { now += 300000; } };
}
test('R24 uses only a bound Finance session, exact read route and no command key or query', async () => {
  const { calls, client, expire } = transport();
  await expect(client.history('history', first)).rejects.toMatchObject({ status: 401 });
  expect(calls).toHaveLength(0);
  await client.start();
  const unsafe = { ...first, organizationId: a, actorId: b };
  expect(await client.history('exceptions', unsafe)).toEqual(data);
  const { path, init } = calls.at(-1)!;
  expect(path).toBe('/api/v1/finance-operations/organizations/' + org + '/reconciliation/exceptions');
  expect(init).toMatchObject({ method: 'POST', cache: 'no-store', credentials: 'same-origin', redirect: 'error' });
  expect(init.headers).toEqual({ Authorization: 'Bearer ' + 'x'.repeat(120), 'X-CSRF-Token': 't'.repeat(24), 'Content-Type': 'application/json' });
  expect(JSON.parse(String(init.body))).toEqual(first);
  expire();
  await expect(client.history('history', first)).rejects.toMatchObject({ status: 401 });
  expect(calls).toHaveLength(4);
});
test('R24 discards responses after logout or expiry and refuses cacheable reports', async () => {
  for (const status of [401,403]) {
    const denied = transport(() => new Response(null, { status }));
    await denied.client.start();
    await expect(denied.client.history('history', first)).rejects.toMatchObject({ status });
    if (status === 401) {
      await expect(denied.client.history('history', first)).rejects.toMatchObject({ status });
      expect(denied.calls.filter(call => call.path.endsWith('/history'))).toHaveLength(1);
    }
  }
  const cached = transport(() => Response.json(data));
  await cached.client.start();
  await expect(cached.client.history('history', first)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  const late = transport(() => {
    late.expire();
    return Response.json(data, { headers: { 'Cache-Control': 'no-store' } });
  });
  await late.client.start();
  await expect(late.client.history('history', first)).rejects.toMatchObject({ status: 401 });
  const revoked = transport(() => Response.json({ code: 'ACCESS_DENIED' }, { status: 403 }));
  await revoked.client.start();
  await expect(revoked.client.history('history', first)).rejects.toMatchObject({ status: 403 });
  await revoked.client.logout();
  await expect(revoked.client.history('history', first)).rejects.toMatchObject({ status: 401 });
  expect(revoked.calls.filter(x => x.path.endsWith('/history'))).toHaveLength(1);
});

const reviewed = { businessDate, lineCount: 2, matchedCount: 0, matchedVnd: '0', snapshotDigest: 'ab'.repeat(32) };
const safe = (value: unknown, status = 200) => Response.json(value, { status, headers: { 'Cache-Control': 'no-store' } });

test('close binds one reviewed snapshot and can only recover the same key after response loss', async () => {
  let phase = 0;
  const { client, calls } = transport(() => {
    if (++phase === 1) return safe(reviewed);
    if (phase === 2) throw new TypeError();
    if (phase === 3) return safe({ code: 'UNAVAILABLE' }, 503);
    return safe(period);
  });
  await client.start();
  const summary = await client.preview(businessDate);
  expect(Object.isFrozen(summary)).toBe(true);
  expect(() => client.close({ ...summary })).toThrow();
  const sent = client.close(summary);
  expect(() => client.close(summary)).toThrow();
  await expect(sent).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(client.pendingDate()).toBe(businessDate);
  await expect(client.recover()).rejects.toMatchObject({ status: 503 });
  expect(() => client.close(summary)).toThrow();
  expect(await client.recover()).toEqual(period);
  expect(client.pendingDate()).toBeUndefined();
  expect(() => client.recover()).toThrow();
  expect(() => client.close(summary)).toThrow();
  const commands = calls.filter(c => c.path.endsWith('/close') || c.path.endsWith('/receipt'));
  expect(commands.map(c => c.path.split('/').at(-1))).toEqual(['close','receipt','receipt']);
  const key = new Headers(commands[0].init.headers).get('Idempotency-Key');
  expect(key).toMatch(/^[a-f0-9-]{36}$/);
  for (const { init, path } of commands) {
    expect(path).not.toContain('?');
    expect(init.method).toBe('POST');
    expect(new Headers(init.headers).get('Idempotency-Key')).toBe(key);
    expect(JSON.parse(String(init.body))).toEqual({ businessDate, snapshotDigest: reviewed.snapshotDigest });
  }
});
test('untrusted close receipts cannot confirm a different day, count, total or extra field', async () => {
  for (const change of [{ businessDate: '2026-12-18' }, { lineCount: 1 }, { matchedVnd: '1' },
    { actorId: a }, { closedAt: 'not-a-date' }, { periodId: '' }]) {
    let firstRead = true;
    const { client } = transport(() => {
      if (firstRead) { firstRead = false; return safe(reviewed); }
      return safe({ ...period, ...change });
    });
    await client.start();
    await expect(client.close(await client.preview(businessDate))).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
    await expect(client.recover()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
    expect(client.pendingDate()).toBe(businessDate);
  }
});
test('a denied or conflicting command consumes the preview and never auto retries', async () => {
  for (const status of [400,403,409]) {
    let firstRead = true;
    const { client, calls } = transport(() => {
      if (firstRead) { firstRead = false; return safe(reviewed); }
      return safe({ code: 'REQUEST_REJECTED' },status);
    });
    await client.start();
    const summary = await client.preview(businessDate);
    await expect(client.close(summary)).rejects.toMatchObject({ status });
    expect(() => client.close(summary)).toThrow();
    expect(client.pendingDate()).toBeUndefined();
    expect(calls.filter(x => x.path.endsWith('/close'))).toHaveLength(1);
  }
});
test('does not expose a pending receipt to a different Finance account', async () => {
  let owner = a;
  const { client, calls } = transport(() => { throw new TypeError(); }, () => owner);
  await client.start();
  await expect(client.preview(businessDate)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(() => client.close(reviewed)).toThrow();
  expect(calls.filter(x => x.path.endsWith('/close'))).toHaveLength(0);
  let firstRead = true;
  const flow = transport(() => {
    if (firstRead) { firstRead = false; return safe(reviewed); }
    throw new TypeError();
  }, () => owner);
  await flow.client.start();
  await expect(flow.client.close(await flow.client.preview(businessDate))).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  await flow.client.logout();
  owner = b;
  await flow.client.start();
  expect(flow.client.pendingDate()).toBeUndefined();
  expect(() => flow.client.recover()).toThrow();
  expect(flow.calls.filter(x => x.path.endsWith('/receipt'))).toHaveLength(0);
  owner = a;
  await flow.client.start();
  expect(flow.client.pendingDate()).toBe(businessDate);
  await expect(flow.client.recover()).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  const lookup = flow.calls.filter(c => c.path.endsWith('/close') || c.path.endsWith('/receipt'));
  expect(lookup.map(x => x.path.split('/').at(-1))).toEqual(['close','receipt']);
  expect(new Headers(lookup[1].init.headers).get('Idempotency-Key'))
    .toBe(new Headers(lookup[0].init.headers).get('Idempotency-Key'));
});
