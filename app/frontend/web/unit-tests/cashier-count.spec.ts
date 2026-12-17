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
