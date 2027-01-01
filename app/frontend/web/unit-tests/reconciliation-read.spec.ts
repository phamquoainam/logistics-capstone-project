import { test, expect } from '@playwright/test';
import { historyBody, historyPage, previewSummary } from '../src/customer/reconciliation-data';
import { reconciliationSession } from '../src/customer/staff-client';
import { settlementFreight, settlementHistory, settlementPreview } from '../src/customer/settlement-history';
import { reviewReceipt } from '../src/customer/finance-review-data';

const org = '10000000-0000-4000-8000-000000000001';
const a = '10000000-0000-4000-8000-000000000023', b = 'f0000000-0000-4000-8000-000000000011';
const businessDate = '2026-12-17';
const first = { businessDate, limit: 2 };
const period = { periodId: org, businessDate, closedAt: '2026-12-18T01:01:05.123456Z', lineCount: 2, matchedVnd: '0' };
const pending = { shipmentId: a, expectedVnd: '1000', collectionId: org, collectedVnd: '1000',
  countReceiptId: null, acceptedVnd: null, outcome: 'COUNT_PENDING' };
const discrepancy = { ...pending, shipmentId: b, collectionId: a, countReceiptId: org, acceptedVnd: '0', outcome: 'DISCREPANCY' };
const data = { period, lines: [pending, discrepancy], nextShipment: null };

const ref = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
test('resolving a discrepancy requires a correction receipt, revision 1 and bound revision 2 readback', async () => {
  const item = { kind: 'RESOLVE' as const, input: { caseId: a, caseRevision: 1 as const, correctingReceiptId: b } };
  const receipt = { caseId: a, revision: 2, receiptId: ref(55), recordedAt: period.closedAt };
  let response = { ...receipt, caseId: b };
  const { client, calls } = transport(() => safe(response));
  await client.start();
  expect(() => client.confirmReview({ ...item, input: { ...item.input, amount: 1 } as typeof item.input }, ref(44))).toThrow();
  await expect(client.confirmReview(item, ref(44))).rejects.toThrow('RESPONSE_INVALID');
  expect(() => client.confirmReview(item, ref(45))).toThrow();
  response = receipt;
  expect(await client.recoverReview()).toEqual({ id: receipt.receiptId, revision: 2 });
  const actions = calls.filter(c => c.path.includes('/exceptions/'));
  expect(actions.map(c => c.path.split('/').at(-1))).toEqual(['resolve', 'receipt']);
  for (const call of actions) {
    expect(JSON.parse(String(call.init.body))).toEqual(item.input);
    expect(new Headers(call.init.headers).get('Idempotency-Key')).toBe(ref(44));
  }
  for (const invalid of [{ ...receipt, revision: 1 }, { ...receipt, recordedAt: '' }, { ...receipt, amount: '0' }])
    expect(() => reviewReceipt(invalid, 'RESOLVE', a)).toThrow();
});

test('a failed standalone lookup leaves the actor free to correct a reference', async () => {
  const item = { kind: 'RESOLVE' as const, input: { caseId: a, caseRevision: 1 as const, correctingReceiptId: b } };
  const { client } = transport(() => Response.json({ code: 'ACCESS_DENIED' }, { status: 403 }));
  await client.start();
  await expect(client.lookupReview(item, ref(44))).rejects.toThrow();
  expect(client.pendingReview()).toBeUndefined();
});
test('review publication preserves the assigned key and only looks up after an uncertain write', async () => {
  let actor = a;
  let response: () => Response = () => { throw new TypeError('connection lost'); };
  const { client, calls } = transport(() => response(), () => actor);
  const instruction = { kind: 'REVIEW' as const, input: { caseId: ref(40), caseRevision: 1, evidenceId: ref(41), evidenceVersion: 1 } };
  const original = structuredClone(instruction.input);
  await client.start();
  await expect(client.confirmReview(instruction, ref(42))).rejects.toThrow('OUTCOME_UNKNOWN');
  instruction.input.caseRevision = 99;
  expect(() => client.confirmReview(instruction, ref(43))).toThrow();
  expect(client.pendingReview()?.input).toEqual(original);
  await client.logout(); actor = b; await client.start();
  expect(client.pendingReview()).toBeUndefined(); expect(() => client.recoverReview()).toThrow();
  actor = a; await client.start();
  response = () => safe({ id: ref(44), revision: 2 });
  expect(await client.recoverReview()).toEqual({ id: ref(44), revision: 2 });
  const operations = calls.filter(c => c.path.includes('/review-evidence/'));
  expect(operations.map(c => c.path.split('/').at(-1))).toEqual(['record','receipt']);
  for (const operation of operations) {
    expect(JSON.parse(String(operation.init.body))).toEqual(original);
    expect(new Headers(operation.init.headers).get('Idempotency-Key')).toBe(ref(42));
    expect(operation.path).not.toContain('?'); expect(operation.init.cache).toBe('no-store');
  }
});
test('freight approval and manual receipt lookup never send Organization, Shipment or money', async () => {
  const receipt = { id: ref(45), revision: 1, approvedVnd: '53000' };
  const { client, calls } = transport(() => safe(receipt));
  const input = { kind: 'FREIGHT' as const, input: { obligationId: ref(46), reviewId: ref(47), reviewRevision: 1 } };
  await client.start();
  expect(await client.confirmReview(input, ref(48))).toEqual(receipt);
  expect(await client.lookupReview(input, ref(48))).toEqual(receipt);
  const operations = calls.filter(c => c.path.includes('/freight/'));
  expect(operations.map(c => c.path.split('/').at(-1))).toEqual(['approve','receipt']);
  for (const operation of operations) {
    expect(JSON.parse(String(operation.init.body))).toEqual({ reviewId: ref(47), reviewRevision: 1 });
    expect(new Headers(operation.init.headers).get('Idempotency-Key')).toBe(ref(48));
  }
});
test('review receipts keep control results separate and reject cached or over-disclosed responses', async () => {
  expect(reviewReceipt({ id: ref(50), revision: 2 }, 'REVIEW')).toEqual({ id: ref(50), revision: 2 });
  expect(reviewReceipt({ id: ref(50), revision: 2, recordedAt: '2026-12-22T01:00:00Z', blocked: true }, 'CONTROL').blocked).toBe(true);
  expect(() => reviewReceipt({ id: ref(50), revision: 2, blocked: false }, 'REVIEW')).toThrow();
  const instruction = { kind: 'REVIEW' as const, input: { caseId: ref(40), caseRevision: 1, evidenceId: ref(41), evidenceVersion: 1 } };
  const { client, calls } = transport(() => Response.json({ id: ref(50), revision: 2 }));
  await client.start();
  await expect(client.confirmReview(instruction, ref(42))).rejects.toThrow('RESPONSE_INVALID');
  expect(client.pendingReview()).toBeDefined();
  await expect(client.recoverReview()).rejects.toThrow('RESPONSE_INVALID');
  expect(calls.filter(c => c.path.endsWith('/record'))).toHaveLength(1);
});
const stages = ['PREPARED', 'APPROVED', 'PAYOUT_REQUESTED', 'SUCCEEDED'];
const events = stages.map((stage, i) => ({ reference: ref(i + 10), stage,
  recordedAt: '2026-12-18T03:45:02.00000' + i + 'Z', resultReceipt: i === 3 ? ref(20) : null }));
const settlement = { periodId: ref(2), settlementId: ref(3), businessDate, events, sourceDigest: 'd'.repeat(64),
  grossVnd: '36000', deductionsVnd: '6000', netVnd: '30000',
  shipments: [{ shipmentId: a, amountVnd: '16000' }, { shipmentId: b, amountVnd: '20000' }],
  deductions: [{ chargeId: ref(4), evidenceId: ref(5), version: '1', amountVnd: '6000' }] };

test('settlement reads validate every allocation and distinguish waiting, failed, successful and zero payouts', () => {
  for (let count = 1; count <= 4; count++) {
    const row = { ...settlement, events: events.slice(0, count) };
    expect(settlementHistory(row, businessDate)).toEqual(row);
  }
  const failed = { ...settlement, events: [...events.slice(0,3), { ...events[3], stage: 'FAILED' }] };
  expect(settlementHistory(failed, businessDate)).toEqual(failed);
  const exact = { ...settlement, grossVnd: '9007199254740993', deductionsVnd: '0', netVnd: '9007199254740993',
    shipments: [{ shipmentId: a, amountVnd: '9007199254740993' }], deductions: [] };
  expect(settlementHistory(exact, businessDate)).toEqual(exact);
  const zero = { ...settlement, netVnd: '0', deductionsVnd: '36000',
    deductions: [{ ...settlement.deductions[0], amountVnd: '36000' }] };
  expect(settlementHistory({ ...zero, events: events.slice(0,2) }, businessDate).netVnd).toBe('0');
  expect(() => settlementHistory(zero, businessDate)).toThrow('RESPONSE_INVALID');
});

test('freight reservations stay in debt until a verified success or an approved zero net', () => {
  const { shipments, deductions, settlementId: id, events: chain, ...base } = settlement;
  const estimate = settlementPreview({ ...base, shipmentCount: shipments.length, deductionCount: deductions.length }, businessDate);
  expect(settlementFreight(estimate)).toEqual({ outstanding: '6000', reserved: '0', deducted: '0', available: '6000' });
  const held = { outstanding: '6000', reserved: '6000', deducted: '0', available: '0' };
  const view = (events: typeof chain) => settlementFreight(settlementHistory({ ...settlement, settlementId: id, events }, businessDate));
  for (const count of [1, 2, 3]) expect(view(chain.slice(0, count))).toEqual(held);
  expect(view([...chain.slice(0, 3), { ...chain[3], stage: 'FAILED' }])).toEqual(held);
  expect(view(chain)).toEqual({ outstanding: '0', reserved: '0', deducted: '6000', available: '0' });
  const zero = { ...settlement, grossVnd: '6000', netVnd: '0', shipments: [{ shipmentId: a, amountVnd: '6000' }] };
  expect(settlementFreight(settlementHistory({ ...zero, events: chain.slice(0, 1) }, businessDate))).toEqual(held);
  expect(settlementFreight(settlementHistory({ ...zero, events: chain.slice(0, 2) }, businessDate))).toEqual(view(chain));
});

test('settlement rejects stale or private data, invalid totals, duplicated evidence and unsupported events', () => {
  const deduction = settlement.deductions[0];
  const half = { ...deduction, amountVnd: '3000' };
  for (const edit of [{ actorId: a }, { businessDate: '2026-12-16' }, { netVnd: '30001' }, { netVnd: 30000 },
    { sourceDigest: undefined }, { sourceDigest: 'A'.repeat(64) }, { sourceDigest: '0'.repeat(63) },
    { periodId: 'invalid' }, { shipments: [{ shipmentId: a, amountVnd: '18000' },{ shipmentId: a, amountVnd: '18000' }] },
    { shipments: [{ shipmentId: a, amountVnd: '35999' }] }, { deductions: [] },
    { deductions: [{ ...deduction, version: '0' }] }, { deductions: [{ ...deduction, version: '9223372036854775808' }] },
    { deductions: [half,{ ...half, evidenceId: ref(30) }] }, { deductions: [half,{ ...half, chargeId: ref(30) }] },
    { events: [] }, { events: [events[0],events[2]] }, { events: [{ ...events[0], resultReceipt: ref(20) }] },
    { events: [{ ...events[0], recordedAt: '2026-02-29T03:45:02Z' }] },
    { events: [{ ...events[0], recordedAt: '2026-12-18T03:45:02.000002Z' }, events[1]] },
    ...[{ resultReceipt: null }, { stage: 'PAYOUT_REQUESTED' }, { reference: events[0].reference }, { key: a }]
      .map(patch => ({ events: [...events.slice(0,3), { ...events[3], ...patch }] })),
  ]) expect(() => settlementHistory({ ...settlement, ...edit }, businessDate)).toThrow('RESPONSE_INVALID');
});

const noStore = { 'Cache-Control': 'no-store' };
const prepared = { settlementId: ref(9), receiptId: ref(10), netVnd: '12000', stage: 'PREPARED', resultReceipt: null };
const estimate = { periodId: ref(2), businessDate, shipmentCount: 2, deductionCount: 1,
  grossVnd: '15000', deductionsVnd: '3000', netVnd: '12000', sourceDigest: 'c'.repeat(64) };

test('Finance prepares only the original reviewed period and never posts a client-side amount', async () => {
  let value: unknown = estimate;
  const { client, calls } = transport(() => Response.json(value, { headers: noStore }));
  await client.start();
  const stale = await client.settlementPreview(businessDate);
  const review = await client.settlementPreview(businessDate);
  expect(() => client.prepareSettlement(stale)).toThrow();
  expect(() => client.prepareSettlement({ ...review })).toThrow();
  value = prepared;
  const first = client.prepareSettlement(review);
  expect(() => client.prepareSettlement(review)).toThrow();
  expect(await first).toEqual({ businessDate, ...prepared });
  expect(client.pendingSettlement()?.date).toBeUndefined();
  expect(() => client.prepareSettlement(review)).toThrow();
  expect(() => client.recoverSettlement()).toThrow();
  const posted = calls.filter(c => c.path.endsWith('/prepare'));
  expect(posted).toHaveLength(1);
  expect(posted[0].path).toBe('/api/v1/finance-operations/organizations/' + org + '/settlements/prepare');
  expect(posted[0].init.method).toBe('POST');
  expect(JSON.parse(String(posted[0].init.body))).toEqual({ businessDate, periodId: ref(2), sourceDigest: estimate.sourceDigest });
  expect(new Headers(posted[0].init.headers).get('Idempotency-Key')).toMatch(/^[a-f0-9-]{36}$/);
});

test('uncertain preparation stays private to the original account and 204 only permits another lookup', async () => {
  let actor = a;
  let response = () => Response.json(estimate, { headers: noStore });
  const { client, calls } = transport(() => response(), () => actor);
  await client.start();
  const review = await client.settlementPreview(businessDate);
  response = () => { throw new Error('connection lost'); };
  await expect(client.prepareSettlement(review)).rejects.toThrow('OUTCOME_UNKNOWN');
  expect(client.pendingSettlement()?.date).toBe(businessDate);
  expect(client.pendingDate()).toBeUndefined();
  expect(() => client.recover()).toThrow();
  await client.logout();
  actor = b;
  await client.start();
  expect(client.pendingSettlement()?.date).toBeUndefined();
  expect(() => client.recoverSettlement()).toThrow();
  actor = a;
  await client.start();
  response = () => new Response(null, { status: 204, headers: noStore });
  expect(await client.recoverSettlement()).toBeNull();
  response = () => Response.json(estimate, { headers: noStore });
  const fresh = await client.settlementPreview(businessDate);
  expect(() => client.prepareSettlement(fresh)).toThrow();
  response = () => Response.json(prepared, { headers: noStore });
  expect(await client.recoverSettlement()).toMatchObject({ receiptId: prepared.receiptId });
  const requests = calls.filter(c => /settlements\/(prepare|receipt)$/.test(c.path));
  expect(requests.map(c => c.path.split('/').pop())).toEqual(['prepare','receipt','receipt']);
  expect(new Set(requests.map(c => new Headers(c.init.headers).get('Idempotency-Key'))).size).toBe(1);
  for (const call of requests.slice(1)) expect(JSON.parse(String(call.init.body))).toEqual({
    ...JSON.parse(String(requests[0].init.body)), action: 'PREPARE' });
  expect(client.pendingSettlement()?.date).toBeUndefined();
});

test('preparation refuses negative net or changed session and treats wrong or cacheable receipts as unresolved', async () => {
  let response = () => Response.json({ ...estimate, deductionsVnd: '15001', netVnd: '-1' }, { headers: noStore });
  const { client, calls } = transport(() => response());
  await client.start();
  const negative = await client.settlementPreview(businessDate);
  expect(() => client.prepareSettlement(negative)).toThrow();
  response = () => Response.json(estimate, { headers: noStore });
  const stale = await client.settlementPreview(businessDate);
  await client.start();
  expect(() => client.prepareSettlement(stale)).toThrow();
  const review = await client.settlementPreview(businessDate);
  response = () => Response.json(prepared);
  await expect(client.prepareSettlement(review)).rejects.toThrow('RESPONSE_INVALID');
  for (const edit of [{ stage: 'APPROVED' }, { netVnd: '1' }, { resultReceipt: a }, { private: true }, { receiptId: '' }]) {
    response = () => Response.json({ ...prepared, ...edit }, { headers: noStore });
    await expect(client.recoverSettlement()).rejects.toThrow('RESPONSE_INVALID');
    expect(client.pendingSettlement()?.date).toBe(businessDate);
  }
  expect(calls.filter(call => call.path.endsWith('/prepare'))).toHaveLength(1);
});

test('separate Finance sessions use the committed digest and recover a pending payout without another write', async () => {
  const { sourceDigest, settlementId, netVnd } = settlement;
  let payload: unknown = { ...settlement, events: events.slice(0,1) };
  const respond = () => Response.json(payload, { headers: noStore });
  const approval = transport(respond, () => a);
  await approval.client.start();
  const first = (await approval.client.settlement(businessDate))!;
  expect(() => approval.client.advanceSettlement('PAYOUT', first)).toThrow();
  expect(() => approval.client.advanceSettlement('APPROVE', { ...first, sourceDigest: 'e'.repeat(64) })).toThrow();
  expect(Object.isFrozen(first.events[0])).toBe(true);
  payload = { settlementId, receiptId: ref(11), netVnd, stage: 'APPROVED', resultReceipt: null };
  expect(await approval.client.advanceSettlement('APPROVE', first)).toMatchObject({ stage: 'APPROVED' });
  expect(JSON.parse(String(approval.calls.at(-1)!.init.body))).toEqual({
    settlementId, previousId: ref(10), revision: 1, sourceDigest });
  expect(approval.calls.at(-1)!.path.endsWith('/settlements/approve')).toBe(true);
  const payout = transport(respond, () => b);
  await payout.client.start();
  payload = { ...settlement, events: events.slice(0,2) };
  const second = (await payout.client.settlement(businessDate))!;
  expect(() => payout.client.advanceSettlement('APPROVE', second)).toThrow();
  payload = { settlementId, receiptId: ref(12), netVnd, stage: 'PAYOUT_REQUESTED', resultReceipt: null };
  expect(await payout.client.advanceSettlement('PAYOUT', second)).toMatchObject({ stage: 'PAYOUT_REQUESTED' });
  expect(payout.client.pendingSettlement()).toEqual({ date: businessDate, action: 'PAYOUT' });
  expect(() => payout.client.advanceSettlement('PAYOUT', second)).toThrow();
  const original = { settlementId, previousId: ref(11), revision: 2, sourceDigest };
  const posted = payout.calls.at(-1)!;
  expect(JSON.parse(String(posted.init.body))).toEqual(original);
  const success = { settlementId, receiptId: ref(12), netVnd, stage: 'SUCCEEDED', resultReceipt: ref(15) };
  for (const edit of [{ receiptId: a }, { resultReceipt: null }, { settlementId: b }, { stage: 'APPROVED' }]) {
    payload = { ...success, ...edit };
    await expect(payout.client.recoverSettlement()).rejects.toThrow('RESPONSE_INVALID');
  }
  payload = success;
  expect(await payout.client.recoverSettlement()).toEqual({ businessDate, ...success });
  expect(payout.client.pendingSettlement()).toBeUndefined();
  expect(payout.calls.filter(c => c.path.endsWith('/payout'))).toHaveLength(1);
  const last = payout.calls.at(-1)!;
  expect(last.path.endsWith('/settlements/receipt')).toBe(true);
  expect(JSON.parse(String(last.init.body))).toEqual({ ...original, action: 'PAYOUT' });
  expect(new Headers(last.init.headers).get('Idempotency-Key')).toBe(new Headers(posted.init.headers).get('Idempotency-Key'));
});

test('stale review, expired access, zero payout and denied approval cannot start or replay a payout', async () => {
  let answer = () => Response.json({ ...settlement, events: events.slice(0,1) }, { headers: noStore });
  const { client, calls, expire } = transport(() => answer());
  await client.start();
  const first = (await client.settlement(businessDate))!;
  await client.start();
  expect(() => client.advanceSettlement('APPROVE', first)).toThrow();
  const valid = (await client.settlement(businessDate))!;
  answer = () => Response.json({ code: 'REVOKED' }, { status: 403 });
  await expect(client.advanceSettlement('APPROVE', valid)).rejects.toMatchObject({ status: 403 });
  expect(client.pendingSettlement()).toBeUndefined();
  expect(() => client.advanceSettlement('APPROVE', valid)).toThrow();
  answer = () => Response.json({ ...settlement, netVnd: '0', deductionsVnd: '36000',
    deductions: [{ ...settlement.deductions[0], amountVnd: '36000' }], events: events.slice(0,2) }, { headers: noStore });
  const zero = (await client.settlement(businessDate))!;
  expect(() => client.advanceSettlement('PAYOUT', zero)).toThrow();
  answer = () => Response.json({ ...settlement, events: events.slice(0,2) }, { headers: noStore });
  const approved = (await client.settlement(businessDate))!;
  expire();
  expect(() => client.advanceSettlement('PAYOUT', approved)).toThrow('SESSION_INVALID');
  expect(calls.some(c => c.path.endsWith('/payout'))).toBe(false);
});

test('settlement preview uses current Finance access, a date only and exact signed VND totals', async () => {
  const headers = { 'Cache-Control': 'no-store' };
  const summary = { periodId: a, businessDate, shipmentCount: 2, deductionCount: 1,
    grossVnd: '9007199254740993', deductionsVnd: '9007199254740994', netVnd: '-1', sourceDigest: 'd'.repeat(64) };
  const { client, calls } = transport(() => Response.json(summary, { headers }));
  await expect(client.settlementPreview(businessDate)).rejects.toMatchObject({ status: 401 });
  await client.start();
  expect(() => client.settlementPreview('2026-02-29')).toThrow('VALIDATION_FAILED');
  expect(await client.settlementPreview(businessDate)).toEqual(summary);
  const { path, init } = calls.at(-1)!;
  expect(path).toBe('/api/v1/finance-operations/organizations/' + org + '/settlements/preview');
  expect(init).toMatchObject({ method: 'POST', cache: 'no-store', redirect: 'error', mode: 'same-origin' });
  expect(JSON.parse(String(init.body))).toEqual({ businessDate });
  const sent = new Headers(init.headers);
  expect(sent.has('Idempotency-Key')).toBe(false);
  expect(sent.has('Authorization') && sent.has('X-CSRF-Token')).toBe(true);
  for (const edit of [{ deductionsVnd: summary.grossVnd, netVnd: '0' },
    { deductionCount: 0, deductionsVnd: '0', netVnd: summary.grossVnd }]) {
    const row = { ...summary, ...edit };
    const good = transport(() => Response.json(row, { headers })).client;
    await good.start();
    expect(await good.settlementPreview(businessDate)).toEqual(row);
  }
  for (const response of [Response.json(summary), new Response(null, { status: 204, headers }),
    Response.json(summary, { status: 202, headers }),
    ...[{ actorId: b }, { businessDate: '2026-12-16' }, { periodId: '' }, { sourceDigest: 'x'.repeat(64) },
      { netVnd: '1' }, { netVnd: '-01' }, { grossVnd: 4 }, { shipmentCount: 0 }, { shipmentCount: 1.5 },
      { deductionCount: 0 }, { deductionCount: -1 }, { grossVnd: '1', netVnd: '-9007199254740993' }]
      .map(edit => Response.json({ ...summary, ...edit }, { headers }))]) {
    const bad = transport(() => response).client;
    await bad.start();
    await expect(bad.settlementPreview(businessDate)).rejects.toThrow('RESPONSE_INVALID');
  }
  for (const status of [401,403]) {
    const denied = transport(() => new Response('', { status })).client;
    await denied.start();
    await expect(denied.settlementPreview(businessDate)).rejects.toMatchObject({ status });
  }
});

test('Finance history is an organization-bound POST with no command key. Only no-store 204 proves absence', async () => {
  const headers = { 'Cache-Control': 'no-store' };
  const ok = () => Response.json(settlement, { headers });
  const { client, calls } = transport(ok);
  await expect(client.settlement(businessDate)).rejects.toMatchObject({ status: 401 });
  await client.start();
  expect(() => client.settlement('2026-02-29')).toThrow('VALIDATION_FAILED');
  expect(await client.settlement(businessDate)).toEqual(settlement);
  const { path, init } = calls.at(-1)!;
  expect(path).toBe('/api/v1/finance-operations/organizations/' + org + '/settlements/history');
  expect(init).toMatchObject({ method: 'POST', cache: 'no-store', redirect: 'error', mode: 'same-origin' });
  expect(JSON.parse(String(init.body))).toEqual({ businessDate });
  const sent = new Headers(init.headers);
  expect(sent.has('Idempotency-Key')).toBe(false);
  expect(sent.has('Authorization') && sent.has('X-CSRF-Token')).toBe(true);
  const empty = transport(() => new Response(null, { status: 204, headers }));
  await empty.client.start();
  expect(await empty.client.settlement(businessDate)).toBeNull();
  for (const response of [Response.json(settlement), new Response(null, { status: 204 }),
    Response.json(settlement, { status: 202, headers }), Response.json(null, { headers })]) {
    const invalid = transport(() => response);
    await invalid.client.start();
    await expect(invalid.client.settlement(businessDate)).rejects.toThrow('RESPONSE_INVALID');
  }
  for (const status of [401,403]) {
    const denied = transport(() => new Response('', { status }));
    await denied.client.start();
    await expect(denied.client.settlement(businessDate)).rejects.toMatchObject({ status });
  }
  const stale = transport(() => { stale.expire(); return ok(); });
  await stale.client.start();
  await expect(stale.client.settlement(businessDate)).rejects.toMatchObject({ status: 401 });
});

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

test('preview accepts a server DEMO cutoff only inside the selected Vietnam business day', () => {
  for (const demoCutoff of ['2026-12-16T17:00:01Z', '2026-12-17T16:59:59.999999Z']) {
    expect(previewSummary({ ...summary, demoCutoff }, businessDate).demoCutoff).toBe(demoCutoff);
  }
  for (const demoCutoff of [null, undefined, 0, '2026-12-16T16:59:59Z', '2026-12-17T17:00:00Z',
    '2026-12-17T01:00:00', '2026-12-17T25:00:00Z', '2026-12-17T01:00:00.1111111Z']) {
    expect(() => previewSummary({ ...summary, demoCutoff }, businessDate)).toThrow('RESPONSE_INVALID');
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
  account: () => string = () => a, personal = false) {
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
  } }, personal);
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

test('personal close binds the assigned key and the opaque beneficiary through recovery', async () => {
  let step = 0;
  const { client, calls } = transport(() => {
    if (++step === 1) return safe(reviewed);
    if (step === 2) throw new TypeError();
    return safe(period);
  }, () => a, true);
  await client.start();
  const preview = await client.preview(businessDate);
  expect(() => client.close(preview, '')).toThrow();
  await expect(client.close(preview, b)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(await client.recover()).toEqual(period);
  const actions = calls.filter(c => c.path.includes('finance-operations'));
  const base = '/api/v1/finance-operations/beneficiaries/' + org + '/reconciliation/';
  expect(actions.map(c => c.path)).toEqual(['preview', 'close', 'receipt'].map(s => base + s));
  for (const { init } of actions.slice(1)) {
    expect(new Headers(init.headers).get('Idempotency-Key')).toBe(b);
    expect(JSON.parse(String(init.body))).toEqual({ businessDate, snapshotDigest: reviewed.snapshotDigest });
  }
});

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
