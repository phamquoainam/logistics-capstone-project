import { cashierSession } from '../src/customer/staff-client';
import { correctionOffer, correctionReceipt } from '../src/customer/cashier-corrections';
import { matchesPage, matchesPending, type CashierScope } from '../src/customer/cashier-journal-data';
import { expect, test } from '@playwright/test';
import { deskBinding, matchesReadback, measure, totalVnd, usableDesk } from '../src/customer/cashier-count-data';
import type { CashDesk, CountOrder } from '../src/customer/cashier-count-data';

const id = (n: number) => '20000000-0000-4000-8000-' + String(n).padStart(12, '0');
const line = { collectionId: id(7), assignmentVersion: 3, dueVnd: 150001, declaredVnd: 150000 };
const second = { ...line, collectionId: id(8) };
const desk: CashDesk = {
  environment: 'LOCAL', stationId: id(1), stationName: 'Trạm thử', shiftId: id(2), shiftVersion: 3,
  shiftAssignmentId: id(3), shiftAssignmentVersion: 4, cashierId: id(4), courierId: id(5),
  requestId: id(6), policyVersion: 'SIMULATED_VND_1', lines: [line, second],
};
const notes = [1, 50000, 100000].map(denominationVnd => ({ denominationVnd, quantity: 1 }));
const first = { collectionId: line.collectionId, countedVnd: 150001, notes };
const empty = { collectionId: second.collectionId, countedVnd: 0, notes: [] };
const sent: CountOrder = { key: id(9), desk, counts: [first, empty] };
const matches = (patch: Partial<CountOrder>) => matchesReadback(sent, {
  receiptId: id(10), original: { ...sent, ...patch },
});

test('Only an admitted desk with a complete, unique collection selection is usable', () => {
  expect(usableDesk(desk)).toBe(true);
  for (const delta of [
    { cashierId: desk.courierId }, { policyVersion: '' }, { stationId: '' }, { requestId: '' },
    { lines: [] }, { lines: [line, line] }, { lines: [{ ...line, dueVnd: 0 }] },
    { lines: [{ ...line, declaredVnd: -1 }] }, { shiftVersion: 1.5 }, { shiftAssignmentVersion: 0 },
  ]) expect(usableDesk({ ...desk, ...delta })).toBe(false);
});

test('Exact simulated VND excludes malformed quantities, unsupported notes and overflow', () => {
  expect(totalVnd([100001, 125000])).toEqual(225001);
  expect(totalVnd([Number.MAX_SAFE_INTEGER, 1])).toBeNull();
  const count = (quantities: Record<number, string>, zero = false) => measure(line, { quantities, zero });
  for (const text of ['-1', '0.5', '1e3', ' 1', '+1', '1,2', '9007199254740992']) {
    expect(count({ 500000: text })).toHaveProperty('error');
  }
  expect(count({ 1: '1000' })).toHaveProperty('error');
  expect(count({ 500: '1' })).toHaveProperty('error');
  expect(count({ 1000: '0' })).toHaveProperty('error');
  expect(count({ 1000: '1' }, true)).toHaveProperty('error');
  expect(count({}, true)).toEqual({ observed: { ...empty, collectionId: line.collectionId } });
  expect(count({ 50000: '1', 100000: '1', 1: '1' })).toEqual({ observed: first });
  expect(count({ 1: '999', 2000: '2' })).toHaveProperty('observed.countedVnd', 4999);
});

test('Recovery binds the full original scope even when the projection changes order', () => {
  const reverse = { ...desk, lines: [second, line] };
  expect(deskBinding(reverse)).not.toEqual(deskBinding(desk));
  expect(matches({ desk: reverse, counts: [empty, { ...first, notes: [...notes].reverse() }] })).toBe(true);
  for (const delta of [
    { stationId: id(11) }, { shiftVersion: 6 }, { shiftId: id(12) }, { shiftAssignmentId: id(13) },
    { shiftAssignmentVersion: 5 }, { courierId: id(14) }, { cashierId: id(15) }, { requestId: id(16) },
    { lines: [{ ...line, declaredVnd: 150001 }, second] }, { lines: [{ ...line, assignmentVersion: 4 }, second] },
  ]) expect(matches({ desk: { ...desk, ...delta } })).toBe(false);
  expect(matches({ key: id(11) })).toBe(false);
  expect(matchesReadback(sent, { receiptId: '', original: sent })).toBe(false);
});

test('Recovery rejects omitted, duplicated, swapped or changed counts and denomination sets', () => {
  for (const counts of [
    [first], [first, first], [empty, empty, first], [{ ...first, countedVnd: 150000 }, empty],
    [{ ...first, collectionId: second.collectionId }, { ...empty, collectionId: line.collectionId }],
    [{ ...first, notes: [notes[0], notes[1], notes[1]] }, empty],
    [{ ...first, notes: [notes[0], { denominationVnd: 50000, quantity: 3 }] }, empty],
  ]) expect(matches({ counts })).toBe(false);
});

const scope: CashierScope = {
  state: 'OPEN',
  desk: { stationId: desk.stationId, shift: { id: desk.shiftId, version: desk.shiftVersion },
    assignment: { id: desk.shiftAssignmentId, version: desk.shiftAssignmentVersion },
    start: '2026-12-17T01:00:00Z', end: '2026-12-17T09:00:00Z' },
  stationName: desk.stationName, environment: desk.environment, timeZone: 'Asia/Ho_Chi_Minh',
  sessionVersion: 'first', cashierId: desk.cashierId, canCount: true,
};
const row = {
  requestId: desk.requestId, recordedAt: '2026-12-17T02:10:00.123456Z', courierId: desk.courierId,
  collections: 2, dueVnd: 300002, declaredVnd: 300000, count: null,
};
const query = { filter: 'ALL', courier: null, after: null, limit: 2 } as const;
const totals = { collections: 2, pending: 2, discrepancies: 0, dueVnd: 300002, declaredVnd: 300000,
  pendingVnd: 300002, countedVnd: 0, acceptedVnd: 0, shortageVnd: 0, excessVnd: 0 };
const page = { desk: scope.desk, requests: [row], nextAfter: null, totals };

test('Sổ đã lọc vẫn phải khớp tổng tiền nếu hiện đủ mọi khoản chờ đếm', () => {
  const filtered = { ...query, filter: 'PENDING' } as const;
  const shift = { ...totals, collections: 3, discrepancies: 1, dueVnd: 330002, declaredVnd: 330000,
    countedVnd: 21000, acceptedVnd: 21000, shortageVnd: 9000 };
  expect(matchesPage(scope, { ...page, totals: shift }, filtered)).toBe(true);
  expect(matchesPage(scope, { ...page, totals: { ...shift, pendingVnd: 300102, shortageVnd: 8900 } }, filtered)).toBe(false);
  expect(matchesPage(scope, { ...page, totals: shift, requests: [] }, filtered)).toBe(false);
  expect(matchesPage(scope, { ...page, totals: shift, requests: [] }, { ...query, filter: 'DISCREPANCY' })).toBe(false);
});

test('Ca chưa đếm không báo thiếu và không lấy tổng từ trang đã lọc', () => {
  expect(matchesPage(scope, page, query)).toBe(true);
  const filtered = { ...query, filter: 'MATCHED' } as const;
  expect(matchesPage(scope, { ...page, requests: [] }, filtered)).toBe(true);
  expect(matchesPage(scope, { ...page, requests: [] }, query)).toBe(false);
  for (const delta of [{ pending: 0 }, { pendingVnd: 0 }, { pending: 1 }, { dueVnd: -1 },
    { declaredVnd: Number.MAX_SAFE_INTEGER + 1 }, { pendingVnd: 1, shortageVnd: 300001 },
    { discrepancies: 1 }, { excessVnd: 1 }, { countedVnd: 1 }]) {
    expect(matchesPage(scope, { ...page, totals: { ...totals, ...delta } }, query)).toBe(false);
  }
});

test('Ca cần trạng thái tường minh, quyền đếm không thay cho mở ca', () => {
  const assigned = { ...scope, state: 'ASSIGNED' } as const;
  const closed = { ...scope, state: 'CLOSED' } as const;
  const unknown = { ...scope, state: undefined } as unknown as CashierScope;
  for (const invalid of [assigned, closed, unknown]) expect(matchesPending(invalid, row, desk)).toBe(false);
  expect(matchesPage(assigned, page, query)).toBe(false);
  expect(matchesPage(unknown, page, query)).toBe(false);
  expect(matchesPage(closed, page, query)).toBe(true);
});
test('Cashier journal binds current authorization, request and exact amounts', () => {
  expect(matchesPending(scope, row, desk)).toBe(true);
  expect(matchesPending({ ...scope, canCount: false }, row, desk)).toBe(false);
  for (const change of [{ cashierId: id(99) }, { courierId: id(99) }, { requestId: id(99) },
    { shiftVersion: 2 }, { shiftAssignmentVersion: 8 }, { lines: [second] },
    { lines: [line, { ...second, declaredVnd: 0 }] }]) {
    expect(matchesPending(scope, row, { ...desk, ...change })).toBe(false);
  }
  expect(matchesPage({ ...scope, timeZone: 'unknown' }, page, query)).toBe(false);
  expect(matchesPage(scope, page, { ...query, courier: id(99) })).toBe(false);
  expect(matchesPage(scope, page, { ...query, after: desk.requestId })).toBe(false);
});
test('Cashier pagination follows server time at microsecond precision then descending request ID', () => {
  const older = { ...row, requestId: id(98), recordedAt: '2026-12-17T02:10:00.123455Z' };
  const full = { ...page, requests: [row, older], nextAfter: older.requestId,
    totals: { ...totals, collections: 6, pending: 6, dueVnd: 900006, pendingVnd: 900006, declaredVnd: 900000 } };
  expect(matchesPage(scope, full, query)).toBe(true);
  expect(matchesPage(scope, { ...full, nextAfter: row.requestId }, query)).toBe(false);
  for (const requests of [[row, row], [older, row], [row, { ...older, recordedAt: row.recordedAt }],
    [{ ...row, recordedAt: scope.desk.end }]]) {
    expect(matchesPage(scope, { ...page, requests }, query)).toBe(false);
  }
});
test('Shortage and excess remain separate even when their totals offset', () => {
  const count = { receiptId: id(45), recordedAt: '2026-12-17T02:12:00Z', discrepancies: 2,
    acceptedVnd: 295002, countedVnd: 300002, outstandingVnd: 5000, excessVnd: 5000 };
  const reported = { ...page, requests: [{ ...row, count }], totals: { ...totals, pending: 0,
    pendingVnd: 0, discrepancies: 2, countedVnd: 300002, acceptedVnd: 295002, shortageVnd: 5000, excessVnd: 5000 } };
  expect(matchesPage(scope, reported, query)).toBe(true);
  expect(matchesPage(scope, { ...reported, totals: { ...reported.totals,
    shortageVnd: 0, excessVnd: 0, acceptedVnd: 300002 } }, query)).toBe(false);
  expect(matchesPage(scope, reported, { ...query, filter: 'DISCREPANCY' })).toBe(true);
  expect(matchesPage(scope, reported, { ...query, filter: 'MATCHED' })).toBe(false);
  for (const change of [{ outstandingVnd: 0 }, { excessVnd: 0 }, { acceptedVnd: 300002 },
    { discrepancies: 0 }, { discrepancies: 3 }, { recordedAt: scope.desk.start }]) {
    expect(matchesPage(scope, { ...reported, requests: [{ ...row, count: { ...count, ...change } }] }, query)).toBe(false);
  }
});

const offer = { caseId: id(21), caseRevision: 1, collectionId: id(22), differenceVnd: 5000, step: 'ISSUE_EXCESS' };
const correction = { item: offer, receiptId: id(23), recordedAt: '2026-12-18T08:00:00Z' };

test('Cashier correction binds the assigned step, price, collection, case and committed receipt', () => {
  const reviewed = correctionOffer(offer.caseId, offer);
  expect(correctionReceipt(reviewed, correction)).toEqual(correction);
  expect(correctionOffer(offer.caseId, { ...offer, step: 'ACCEPT_SHORTAGE' }).differenceVnd).toBe(5000);
  for (const bad of [{ caseRevision: 2 }, { caseId: id(25) }, { differenceVnd: 0 },
    { step: 'ACK_EXCESS' }, { step: 'SUBMIT_SHORTAGE' }, { actorId: id(24) }])
    expect(() => correctionOffer(offer.caseId, { ...offer, ...bad })).toThrow();
  for (const bad of [{ collectionId: id(25) }, { step: 'ACCEPT_SHORTAGE' }, { differenceVnd: 10000 }])
    expect(() => correctionReceipt(reviewed, { ...correction, item: { ...offer, ...bad } })).toThrow();
  for (const bad of [{ receiptId: null }, { recordedAt: '2026-02-30T11:11:11Z' }, { extra: true }])
    expect(() => correctionReceipt(reviewed, { ...correction, ...bad })).toThrow();
});

test('Cashier recovers an ambiguous correction by the same account, original key and preview only', async () => {
  let actor = id(4);
  const calls: string[] = [];
  const now = Date.now();
  const client = cashierSession(id(1), { now: () => now, lock: work => work(), fetch: async (input, init) => {
    const path = String(input);
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 't'.repeat(24) });
    if (path.endsWith('/refresh')) return Response.json({ accountId: actor, accessToken: 'x'.repeat(120),
      expiresAt: new Date(now + 300000).toISOString() });
    const action = path.split('/').at(-1)!;
    calls.push(action);
    expect(path).toBe('/api/v1/finance-operations/sites/' + id(1) + '/remittances/corrections/' + action);
    expect(JSON.parse(String(init?.body))).toEqual(action === 'preview' ? { caseId: offer.caseId, caseRevision: 1 } : offer);
    expect(new Headers(init?.headers).get('Idempotency-Key')).toBe(action === 'preview' ? null : id(27));
    if (action === 'confirm') throw new TypeError('connection lost');
    return Response.json(action === 'preview' ? offer : correction, { headers: { 'Cache-Control': 'no-store' } });
  } });
  await client.start();
  const selected = await client.previewCorrection(offer.caseId);
  expect(() => client.confirmCorrection({ ...selected }, id(27))).toThrow();
  await expect(client.confirmCorrection(selected, id(27))).rejects.toThrow('OUTCOME_UNKNOWN');
  await expect(client.previewCorrection(offer.caseId)).rejects.toThrow();
  expect(() => client.confirmCorrection(selected, id(28))).toThrow();
  actor = id(26); await client.start();
  expect(client.pendingCorrection()).toBeUndefined();
  expect(() => client.recoverCorrection()).toThrow();
  actor = id(4); await client.start();
  expect(await client.recoverCorrection()).toEqual(correction);
  expect(calls).toEqual(['preview','confirm','receipt']);
});
