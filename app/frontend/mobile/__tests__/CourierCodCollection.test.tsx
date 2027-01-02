import { mockDb, mockKeys } from '../test-support/encryptedSqlite';
import { deliveryReceiptJournal } from '../src/platform/secure-storage/deliveryReceiptJournal';
import { courierCodJournal } from '../src/platform/secure-storage/courierCodJournal';
import React from 'react';
import type { CourierCompletionDetail } from '../src/features/delivery/courierDeliveryCompletion';
import { CourierCollectionFlow } from '../src/features/delivery/CourierCollectionFlow';
import type { CourierDeliveryCompletionService } from '../src/features/delivery/courierDeliveryCompletionService';
import type { CourierDeliveryReleaseService } from '../src/features/delivery/courierDeliveryReleaseService';
import { CourierDeliveryAssignmentsPanel } from '../src/features/delivery/CourierDeliveryAssignmentsPanel';
import { CourierCodRecovery } from '../src/features/delivery/CourierCodRecovery';
import type { CodReceiptStore } from '../src/features/delivery/courierCodReceiptStore';
import { AppState } from 'react-native';
import { act, fireEvent, render, within } from '@testing-library/react-native';
import { CourierDeliveryCompletionPanel } from '../src/features/delivery/CourierDeliveryCompletionPanel';
import type { CodReviewSource } from '../src/features/delivery/CourierCodReview';
import { createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { checkCourierCash, checkCourierCodPending, checkCourierCollectionReceipt,
  originalCodRequest, parseCourierCodDetail, parseCourierCodReceipt, prepareCourierCodSubmission,
  reconcileCourierCod } from '../src/features/delivery/courierCodCollection';

const id = (n: number) => n.toString(16).padStart(8, '0') + '-0000-4000-8000-000000000001';
const shipmentId = id(1), courierId = id(2), siteId = id(3), movementId = id(4), key = id(5);
const reference = { assignmentId: id(6), assignmentVersion: 3 };
const assignment = { id: reference.assignmentId, version: 3 }, attempt = { id: id(7), version: 2 };
const collectedAt = '2026-12-16T12:02:00.000001Z';

function scenario(minorUnits = 125000) {
  const bookedParcelIds = [id(0xffffffff), id(11)];
  const pods = bookedParcelIds.map((parcelId,i) => ({ podId: id(i+20), parcelId, courierId, assignment: { ...assignment }, attempt: { ...attempt } }));
  const parcels = bookedParcelIds.map((parcelId,i) => ({ parcelId, movementId, custodyVersion: 4 + 2*i }));
  const terms = { obligation: { id: id(8), version: 1 }, shipmentId, policyVersion: 'BUSINESS_COD_CASH_V1',
    bookedParcelIds, expected: { minorUnits, currency: 'VND' as const } };
  const pending = { terms, delivery: { shipmentId, courierId, siteId, assignment: { ...assignment }, parcels },
    evidence: { attempt: { ...attempt }, pods }, method: 'SIMULATED_CASH' as const };
  const items = bookedParcelIds.map((parcelId,i) => ({ binding: { parcelId, shipmentId }, custodyVersion: 3 + 2*i }));
  items.push({ binding: { parcelId: id(15), shipmentId: id(16) }, custodyVersion: 5 });
  const release = { load: { reference: { ...reference }, courierId, siteId, items }, side: 'COURIER' as const,
    scans: { parcelIds: items.map(item => item.binding.parcelId) }, courierConfirmed: true, opsConfirmed: true,
    completed: { movementId, confirmedAt: '2026-12-16T12:00:00Z' }, canConfirm: false };
  const details = pods.map(({ parcelId, podId }) => ({ parcelId, ...reference, shipmentId, acceptedPodId: podId,
    completionVersion: 1 as const, state: 'NONE' as const, deliveredAt: null }));
  const receipt = { collectionId: id(30), collectedAt, original: { terms, delivery: pending.delivery,
    evidence: pending.evidence, key, cash: { confirmed: true, received: { ...terms.expected } } } };
  const check = (entered: string, confirmed: boolean) => checkCourierCash(pending, release, details, courierId, shipmentId, key, entered, confirmed);
  return { pending, release, details, receipt, check };
}

it('reads only Finance Pending for the exact released subset before POD without leaking private fields', () => {
  const { pending: { terms, delivery, method }, release } = scenario();
  delivery.parcels.reverse();
  const read = checkCourierCodPending({ terms, delivery, method }, release, courierId, shipmentId);
  terms.expected.minorUnits++;
  expect(read).toEqual({ minorUnits: 125000, currency: 'VND', method: 'SIMULATED_CASH' });
  expect(Object.isFrozen(read)).toBe(true);
  for (const missing of ['INCOMPLETE', 'SOURCE_UNAVAILABLE', 'OUTSIDE_POLICY_SCOPE'] as const)
    expect(checkCourierCodPending(missing, release, courierId, shipmentId)).toBeNull();
});

it('rejects wrong custody on each parcel, incomplete Release and stale or foreign Pending before read or confirmation', () => {
  for (const mutate of [
    (s: ReturnType<typeof scenario>) => { s.pending.delivery.parcels[0].custodyVersion--; },
    (s: ReturnType<typeof scenario>) => { s.pending.delivery.parcels[1].custodyVersion++; },
    (s: ReturnType<typeof scenario>) => { s.release.load.items[0].custodyVersion = 5; },
    (s: ReturnType<typeof scenario>) => { s.release.scans.parcelIds[0] = id(90); },
    (s: ReturnType<typeof scenario>) => { s.release.scans.parcelIds[0] = s.release.scans.parcelIds[1]; },
    (s: ReturnType<typeof scenario>) => { s.release.completed.movementId = id(90); },
    (s: ReturnType<typeof scenario>) => { s.release.courierConfirmed = false; },
    (s: ReturnType<typeof scenario>) => { s.release.opsConfirmed = false; },
    (s: ReturnType<typeof scenario>) => { s.release.canConfirm = true; },
    (s: ReturnType<typeof scenario>) => { s.pending.delivery.parcels[0].parcelId = id(15); },
    (s: ReturnType<typeof scenario>) => { s.pending.delivery.assignment.version++; },
    (s: ReturnType<typeof scenario>) => { s.pending.delivery.siteId = id(50); },
    (s: ReturnType<typeof scenario>) => { s.pending.delivery.courierId = id(51); },
    (s: ReturnType<typeof scenario>) => { s.pending.terms.bookedParcelIds.pop(); },
  ]) {
    const data = scenario();
    mutate(data);
    expect(() => checkCourierCodPending(data.pending, data.release, courierId, shipmentId)).toThrow();
    expect(() => data.check('125000', true)).toThrow();
  }
});

it.each([1,125000,10000000])('binds the exact shipment in a mixed released load and confirms only a separate receipt for %i VND', value => {
  const { receipt, check } = scenario(value);
  const intent = check(String(value), true);
  expect(intent).not.toHaveProperty('collectionId');
  receipt.original.evidence.pods.reverse();
  receipt.original.delivery.parcels.reverse();
  expect(checkCourierCollectionReceipt(receipt, intent, courierId)).toEqual({ collectionId: id(30), collectedAt });
});

it('POD alone, decimals, partial, overpaid or non-canonical input never confirm cash', () => {
  const { check } = scenario();
  expect(() => check('125000', false)).toThrow('COD_CASH_MISMATCH');
  for (const raw of ['','125.000','125,000','125000.0',' 125000','0125000','124999','125001','125e3','125000\n']) {
    expect(() => check(raw, true)).toThrow('COD_CASH_MISMATCH');
  }
  for (const n of [0,-1,1.5,10000001,NaN,Infinity]) expect(() => scenario(n).check(String(n),true)).toThrow();
});

it('rejects missing or duplicate evidence, stale custody and cross-actor, attempt, policy or release substitutions', () => {
  type Modify = (data: ReturnType<typeof scenario>) => void;
  const changes: Modify[] = [
    s => { Object.assign(s.pending.terms.expected, { currency: 'USD' }); },
    s => { Object.assign(s.pending, { method: 'CASH' }); },
    s => { s.pending.terms.policyVersion = ' '; },
    s => { s.pending.terms.bookedParcelIds.pop(); },
    s => { s.pending.delivery.parcels.pop(); },
    s => { s.pending.delivery.parcels[0].custodyVersion = 1; },
    s => { s.pending.delivery.parcels[1].movementId = id(41); },
    s => { s.pending.evidence.pods.pop(); },
    s => { s.pending.evidence.pods[0].podId = s.pending.evidence.pods[1].podId; },
    s => { s.pending.evidence.pods[0].attempt.version++; },
    s => { s.pending.evidence.pods[0].assignment.version++; },
    s => { s.pending.evidence.pods[0].courierId = id(42); },
    s => { s.release.load.courierId = id(43); },
    s => { s.release.load.siteId = id(44); },
    s => { s.release.load.items[0].binding.shipmentId = id(45); },
    s => { s.release.load.reference.assignmentVersion++; },
    s => { Object.assign(s.release, { completed: null, opsConfirmed: false }); },
    s => { s.details[0].acceptedPodId = id(46); },
    s => { s.details.pop(); },
    s => { Object.assign(s.details[0], { completionVersion: 2, state: 'DELIVERED', deliveredAt: collectedAt }); },
  ];
  for (const change of changes) {
    const data = scenario();
    change(data);
    expect(() => data.check('125000', true)).toThrow();
  }
});

const confirmation = { delivered: true, cashConfirmed: true, enteredVnd: '125000' };

it('prepares exactly the eight submission fields, separate versions and an immutable original for recovery', () => {
  const { pending, release, details, receipt } = scenario();
  pending.terms.obligation.version = 17;
  const extra = { ...confirmation, expected: 1, siteId: id(90), courierId: id(91), clean: true };
  const submit = () => prepareCourierCodSubmission(pending, release, details, courierId, shipmentId, key, extra);
  const { request, intent } = submit();
  const body = JSON.parse(request.body);
  expect(request).toStrictEqual({ assignmentId: assignment.id, shipmentId,
    headers: { 'Idempotency-Key': key, 'If-Match': '"17"' }, body: request.body });
  expect(body).toStrictEqual({ assignmentVersion: 3, obligationId: id(8), attemptId: attempt.id, attemptVersion: 2,
    receivedVnd: 125000, delivered: true, cashConfirmed: true,
    pods: [{ parcelId: id(11), podId: id(21) }, { parcelId: id(0xffffffff), podId: id(20) }] });
  pending.evidence.pods.reverse();
  expect(submit().request).toStrictEqual(request);
  expect(Object.isFrozen(request.headers)).toBe(true);
  expect(reconcileCourierCod('SOURCE_UNAVAILABLE', intent, courierId, siteId)).toEqual({ state: 'UNVERIFIED' });
  expect(reconcileCourierCod(receipt, intent, courierId, siteId)).toEqual({
    state: 'RECORDED', collectionId: receipt.collectionId, collectedAt,
  });
});

it('requires independent delivery and exact cash acknowledgements and the server attempt before preparing', () => {
  const { pending, release, details } = scenario();
  const prepare = (values = confirmation) =>
    prepareCourierCodSubmission(pending, release, details, courierId, shipmentId, key, values);
  for (const values of [{ ...confirmation, delivered: false }, { ...confirmation, cashConfirmed: false },
    { ...confirmation, enteredVnd: '125001' }, { ...confirmation, enteredVnd: '125000.0' }]) {
    expect(() => prepare(values)).toThrow();
  }
  pending.evidence.attempt.version++;
  expect(() => prepare()).toThrow('COD_EVIDENCE_INVALID');
});

it('refuses oversized submissions without truncating the shipment', () => {
  const { pending, release, details } = scenario();
  for (let i = 100; i < 800; i++) {
    const parcelId = id(i), podId = id(1000 + i);
    pending.terms.bookedParcelIds.push(parcelId);
    pending.delivery.parcels.push({ parcelId, movementId, custodyVersion: 4 });
    pending.evidence.pods.push({ ...pending.evidence.pods[0], parcelId, podId });
    details.push({ ...details[0], parcelId, acceptedPodId: podId });
    release.load.items.push({ binding: { shipmentId, parcelId }, custodyVersion: 3 });
    release.scans.parcelIds.push(parcelId);
  }
  expect(() => prepareCourierCodSubmission(pending, release, details, courierId, shipmentId, key, confirmation))
    .toThrow('COD_SUBMISSION_TOO_LARGE');
});

it('repeated missing originals stay unverified until the same key returns a verified Finance receipt', () => {
  const { check, receipt } = scenario();
  const intent = check('125000', true);
  for (let i = 0; i < 2; i++) {
    expect(reconcileCourierCod('SOURCE_UNAVAILABLE', intent, courierId, siteId)).toStrictEqual({ state: 'UNVERIFIED' });
  }
  expect(intent.key).toBe(key);
  expect(reconcileCourierCod(receipt, intent, courierId, siteId)).toStrictEqual({
    state: 'RECORDED', collectionId: receipt.collectionId, collectedAt,
  });
  receipt.original.key = id(81);
  expect(() => reconcileCourierCod(receipt, intent, courierId, siteId)).toThrow('COD_EVIDENCE_INVALID');
});

it('recovery rejects Pending, other operations, ambiguous results and a changed Courier or station', () => {
  const { check, receipt, pending } = scenario();
  const intent = check('125000', true);
  for (const result of [pending, 'INCOMPLETE', 'OUTSIDE_POLICY_SCOPE', { ...pending, ...receipt }] as const) {
    expect(() => reconcileCourierCod(result, intent, courierId, siteId)).toThrow('COD_EVIDENCE_INVALID');
  }
  for (const result of [receipt, 'SOURCE_UNAVAILABLE'] as const) {
    expect(() => reconcileCourierCod(result, intent, id(52), siteId)).toThrow('COD_EVIDENCE_INVALID');
    expect(() => reconcileCourierCod(result, intent, courierId, id(52))).toThrow('COD_EVIDENCE_INVALID');
  }
});

it('recovery checks the immutable original, explicit cash, UTC and a distinct Finance collection ID', () => {
  const { check, receipt } = scenario();
  const intent = check('125000', true);
  const validate = () => checkCourierCollectionReceipt(receipt, intent, courierId);
  expect(() => checkCourierCollectionReceipt(receipt, intent, id(50))).toThrow();
  for (const invalid of [key,attempt.id,id(20),id(21)]) {
    expect(() => checkCourierCollectionReceipt({ ...receipt, collectionId: invalid }, intent, courierId)).toThrow();
  }
  expect(() => checkCourierCollectionReceipt({ ...receipt, collectedAt: '2026-02-30T12:00:00Z' }, intent, courierId)).toThrow();
  const { original } = receipt;
  original.cash.confirmed = false;
  expect(validate).toThrow();
  original.cash.confirmed = true;
  original.key = id(52);
  expect(validate).toThrow();
  original.key = key;
  original.cash.received.minorUnits--;
  expect(validate).toThrow();
  original.cash.received.minorUnits++;
  original.terms.obligation.version++;
  expect(validate).toThrow();
  original.terms.obligation.version--;
  original.evidence.pods[0].podId = id(53);
  expect(validate).toThrow();
});

function wire() {
  const { release, details, pending } = scenario();
  const headers = { cacheControl: 'no-store', etag: '"1"' };
  const common = { ...reference, shipmentId, obligationId: pending.terms.obligation.id, obligationVersion: 1,
    attemptId: attempt.id, attemptVersion: attempt.version, currency: 'VND', method: 'SIMULATED_CASH' };
  const detail = { ...common, parcelIds: [...pending.terms.bookedParcelIds].reverse(),
    expectedVnd: 125000, policyVersion: 'BUSINESS_COD_CASH_V1' };
  const receipt = { ...common, collectionId: id(30), collectedAt, receivedVnd: 125000 };
  const read = (body: unknown = detail, response = headers, station = siteId) =>
    parseCourierCodDetail(body, response, release, courierId, station, shipmentId, details);
  const submit = (originalKey = key) => {
    const parsed = read();
    if (parsed.state !== 'POD_BOUND') throw new Error('test requires accepted evidence');
    return prepareCourierCodSubmission(parsed.pending, release, details, courierId, shipmentId, originalKey,
      { delivered: true, cashConfirmed: true, enteredVnd: '125000' });
  };
  return { read, submit, detail, headers, receipt, details, release };
}

it.each([
  ['PERSONAL_COD_CASH_V1', 5_000_000],
  ['BUSINESS_COD_CASH_V1', 10_000_000],
] as const)('checks the shipment limit for %s against the authorized delivery detail', (policyVersion, limit) => {
  const { read, detail, release, details } = wire();
  for (const expectedVnd of [1, limit]) {
    const value = { ...detail, policyVersion, expectedVnd };
    expect(read({ ...value, attemptId: null, attemptVersion: null }).state).toBe('AWAITING_POD');
    const result = read(value);
    if (result.state !== 'POD_BOUND') throw new Error('Expected accepted POD');
    const original = prepareCourierCodSubmission(result.pending, release, details, courierId, shipmentId, key,
      { delivered: true, cashConfirmed: true, enteredVnd: String(expectedVnd) });
    expect(originalCodRequest({ origin: 'https://courier.example.test', requested: original.intent, original })).toBe(original.request);
  }
  for (const expectedVnd of [0, 1.5, limit + 1]) {
    expect(() => read({ ...detail, policyVersion, expectedVnd })).toThrow();
    const s = scenario(expectedVnd);
    s.pending.terms.policyVersion = policyVersion;
    expect(() => checkCourierCodPending(s.pending, s.release, courierId, shipmentId)).toThrow();
  }
});

function testStore(): CodReceiptStore {
  return { pending: jest.fn(async () => []), reserve: jest.fn(async () => {}),
    clearMatched: jest.fn(async () => {}), find: jest.fn(async () => null) };
}

function recovery(store = testStore()) {
  const { receipt, submit } = wire();
  const original = submit();
  const origin = 'https://courier.example.test';
  const lookup = { origin, requested: original.intent, original };
  const url = origin + '/api/v1/courier/delivery-assignments/' + assignment.id + '/shipments/' + shipmentId + '/cod/receipt';
  const response = (status = 200, cache = 'no-store', body: unknown = receipt) => ({
    status, url, headers: { get: (name: string) => name.toLowerCase() === 'cache-control' ? cache : null },
    json: jest.fn(async () => body),
  } as unknown as Response);
  const fetchImpl = jest.fn(async (_url: string, _init: RequestInit) => response());
  const api = createCourierNativeApiClient({ baseUrl: origin, fetchImpl: fetchImpl as typeof fetch });
  const snapshot: CourierAuthSnapshot = { status: 'AUTHENTICATED', accountId: courierId, notice: null,
    subject: { accountId: courierId, displayName: 'Courier', securityVersion: 1 },
    sites: [{ id: siteId, code: 'DEST', name: 'Destination', type: 'STATION', version: 1 }] };
  let publish = (_value: CourierAuthSnapshot) => {};
  const service = new CourierDeliveryAssignmentService(api, {
    getSnapshot: () => snapshot,
    subscribe: listener => { publish = listener; return () => {}; },
    runAuthenticated: async <T,>(request: (token: string) => Promise<T>) => request('native'),
  }, store);
  return { lookup, receipt, url, fetchImpl, response, service, snapshot, publish: () => publish(snapshot) };
}

it('looks up the immutable original at the Native read-only route without another delivery or cash write', async () => {
  const { service, lookup, receipt, fetchImpl, url } = recovery();
  await expect(service.recoverCodReceipt(lookup)).resolves.toStrictEqual({
    state: 'MATCHED', collectionId: receipt.collectionId, collectedAt,
  });
  expect(fetchImpl.mock.calls).toStrictEqual([[url, {
    method: 'POST', credentials: 'omit', redirect: 'error',
    headers: { Accept: 'application/json', 'Content-Type': 'application/json', Authorization: 'Bearer native',
      'Cache-Control': 'no-store', ...lookup.original.request.headers },
    body: lookup.original.request.body,
  }]]);
});

it('blocks mismatched origin, header, body, path, key, Courier and Station before transmitting evidence', async () => {
  const { service, lookup, fetchImpl, snapshot } = recovery();
  const { original } = lookup;
  const { request } = original;
  for (const altered of [{ ...request, body: request.body + ' ' }, { ...request, assignmentId: assignment.id + '?key=x' },
    { ...request, headers: Object.freeze({ ...request.headers, 'If-Match': '"2"' as const }) }]) {
    const changed = Object.freeze({ ...original, request: Object.freeze(altered) });
    await expect(service.recoverCodReceipt({ ...lookup, original: changed })).rejects.toThrow('VALIDATION_FAILED');
  }
  await expect(service.recoverCodReceipt({ ...lookup, origin: 'https://another.example.test' })).rejects.toThrow();
  await expect(service.recoverCodReceipt({ ...lookup, original: wire().submit(id(75)) })).rejects.toThrow();
  snapshot.accountId = snapshot.subject!.accountId = id(53);
  await expect(service.recoverCodReceipt(lookup)).rejects.toThrow();
  snapshot.accountId = snapshot.subject!.accountId = courierId;
  snapshot.sites = [];
  await expect(service.recoverCodReceipt(lookup)).rejects.toThrow();
  expect(fetchImpl).not.toHaveBeenCalled();
});

it('keeps the same lookup after conflict, denial, unknown, outage or lost response and never retries cash', async () => {
  const { service, lookup, fetchImpl, response } = recovery();
  for (const status of [400, 401, 403, 404, 409, 412, 428, 503]) {
    fetchImpl.mockResolvedValueOnce(response(status, 'no-store', { code: 'private' }));
    await expect(service.recoverCodReceipt(lookup)).rejects.toMatchObject({ status, code: expect.not.stringContaining('private') });
  }
  fetchImpl.mockRejectedValueOnce(new Error('private'));
  await expect(service.recoverCodReceipt(lookup)).rejects.toThrow('SOURCE_UNAVAILABLE');
  await expect(service.recoverCodReceipt(lookup)).resolves.toMatchObject({ state: 'MATCHED' });
  expect(fetchImpl).toHaveBeenCalledTimes(10);
  for (const call of fetchImpl.mock.calls) expect(call).toStrictEqual(fetchImpl.mock.calls[0]);
});

it('requires HTTP 200, exact no-store and a bound receipt, and suppresses results after transient revocation', async () => {
  const { service, lookup, fetchImpl, response, receipt, publish, snapshot } = recovery();
  for (const bad of [response(201), Object.assign(response(), { redirected: true }),
    Object.assign(response(), { url: 'https://another.example.test' }), response(200, 'public, no-store'), response(200, ''),
    response(200, 'no-store', { ...receipt, attemptVersion: 3 }),
    response(200, 'no-store', { ...receipt, receivedVnd: 1 }), response(200, 'no-store', null)]) {
    fetchImpl.mockResolvedValueOnce(bad);
    await expect(service.recoverCodReceipt(lookup)).rejects.toMatchObject({ status: 502 });
    if (bad.status !== 200 || bad.headers.get('Cache-Control') !== 'no-store') expect(bad.json).not.toHaveBeenCalled();
  }
  const result = service.recoverCodReceipt(lookup);
  const sites = snapshot.sites;
  snapshot.sites = [];
  publish();
  snapshot.sites = sites;
  publish();
  await expect(result).rejects.toThrow('SESSION_CHANGED');
});

function reviewSource() {
  const { detail, headers, details, release } = wire();
  return { state: 'CURRENT' as const, selected: { ...reference, shipmentId, parcelId: details[0].parcelId },
    actor: courierId, station: siteId, commandKey: key, body: detail, headers, release, details,
    onReview: jest.fn() };
}

const initialAppState = AppState.currentState;
beforeEach(() => { AppState.currentState = 'active'; });
afterEach(() => { AppState.currentState = initialAppState; });

const field = 'Số tiền đã nhận (VND)';
const button = 'Kiểm tra giao hàng và thu hộ';
function panel(cod: CodReviewSource) {
  return <CourierDeliveryCompletionPanel cod={cod} onClose={() => undefined} />;
}

async function fill(ui: Awaited<ReturnType<typeof render>>, cash = '125000') {
  await fireEvent.changeText(ui.getByLabelText(field), cash);
  for (const confirmation of ui.getAllByRole('checkbox')) await fireEvent.press(confirmation);
}

it('reads one shipment amount before POD without offering single-parcel completion or accepting money', async () => {
  const current = reviewSource();
  const ui = await render(panel({ ...current, body: { ...current.body, attemptId: null, attemptVersion: null }, details: [] }));
  expect(ui.getByText('125.000 VND')).toBeOnTheScreen();
  expect(ui.getByText(/2 kiện/)).toBeOnTheScreen();
  expect(ui.getByText(/Chờ máy chủ/)).toBeOnTheScreen();
  expect(ui.queryByLabelText(field)).toBeNull();
  expect(ui.queryByText('Xác nhận đã giao kiện')).toBeNull();
  expect(current.onReview).not.toHaveBeenCalled();
});

it('keeps exact VND, clears both consents on edits and hands off the original request once without reporting payment', async () => {
  const current = reviewSource();
  const ui = await render(panel(current));
  for (const amount of ['1250000', '125000.00', '125.000', '0125000', '125000 ']) {
    await fireEvent.changeText(ui.getByLabelText(field), amount);
    expect(ui.getByText(/chưa khớp/)).toBeOnTheScreen();
    expect(ui.getByRole('button', { name: button })).toBeDisabled();
  }
  await fill(ui);
  await fireEvent.changeText(ui.getByLabelText(field), '125001');
  await fireEvent.changeText(ui.getByLabelText(field), '125000');
  for (const item of ui.getAllByRole('checkbox')) expect(item).not.toBeChecked();
  expect(ui.getByRole('button', { name: button })).toBeDisabled();
  await fill(ui);
  // Pressability dispatches accessibility clicks synchronously, including two in the same frame.
  const press = ui.getByRole('button', { name: button }).props.onClick;
  await act(() => { press(); press(); });
  expect(current.onReview).toHaveBeenCalledTimes(1);
  expect(current.onReview).toHaveBeenCalledWith(wire().submit());
  expect(ui.getByText(/Chưa có biên nhận/)).toBeOnTheScreen();
  expect(ui.queryByLabelText(field)).toBeNull();
});

it.each(['amount', 'delivered', 'received'])('retires a queued COD review as soon as the Courier revises %s', async edit => {
  const current = reviewSource();
  const ui = await render(panel(current));
  await fill(ui);
  const review = ui.getByRole('button', { name: button }).props.onClick;
  const amount = ui.getByLabelText(field).props.onChangeText;
  const checks = ui.getAllByRole('checkbox');
  const index = edit === 'delivered' ? 0 : 1;
  const uncheck = checks[index].props.onClick;
  await act(() => {
    if (edit === 'amount') amount('125001');
    else uncheck();
    review();
  });
  expect(current.onReview).not.toHaveBeenCalled();
  expect(ui.getByRole('button', { name: button })).toBeDisabled();
  if (edit === 'amount') {
    expect(ui.getByDisplayValue('125001')).toBeOnTheScreen();
    for (const box of ui.getAllByRole('checkbox')) expect(box).not.toBeChecked();
    await fill(ui);
  } else {
    expect(ui.getAllByRole('checkbox')[index]).not.toBeChecked();
    await fireEvent.press(ui.getAllByRole('checkbox')[index]);
  }
  await fireEvent.press(ui.getByRole('button', { name: button }));
  expect(current.onReview).toHaveBeenCalledTimes(1);
  expect(current.onReview).toHaveBeenCalledWith(wire().submit());
});

it('requires fresh COD consent after correcting the amount even when it returns to the same value', async () => {
  const current = reviewSource();
  const ui = await render(panel(current));
  await fireEvent.changeText(ui.getByLabelText(field), '125000');
  const previous = ui.getAllByRole('checkbox').map(box => box.props.onClick);
  await fireEvent.changeText(ui.getByLabelText(field), '125001');
  await fireEvent.changeText(ui.getByLabelText(field), '125000');
  await act(() => { previous[0](); previous[1](); });
  for (const box of ui.getAllByRole('checkbox')) expect(box).not.toBeChecked();
  const fresh = ui.getAllByRole('checkbox').map(box => box.props.onClick);
  await act(() => { fresh[0](); fresh[1](); });
  await fireEvent.press(ui.getByRole('button', { name: button }));
  expect(current.onReview).toHaveBeenCalledTimes(1);
});

it('hides money and blocks review on a foreign parcel, stale selection, changed site, missing POD or invalid command', async () => {
  const data = reviewSource();
  const ui = await render(panel(data));
  for (const source of [
    { ...data, selected: { ...data.selected, parcelId: id(15) } },
    { ...data, selected: { ...data.selected, assignmentVersion: 4 } },
    { ...data, station: id(55) }, { ...data, actor: id(49) }, { ...data, details: data.details.slice(1) },
    { ...data, commandKey: '' }, { ...data, headers: { ...data.headers, etag: '"2"' } },
    { state: 'LOADING' }, { state: 'DENIED' }, { state: 'UNVERIFIED' },
  ] as const) {
    await ui.rerender(panel(source));
    expect(ui.queryByText('125.000 VND')).toBeNull();
    expect(ui.queryByLabelText(field)).toBeNull();
    expect(ui.queryByText('Xác nhận đã giao kiện')).toBeNull();
  }
  expect(data.onReview).not.toHaveBeenCalled();
});

it('drops confirmations on a fresh read and rejects stale actions or evidence changes before review', async () => {
  const first = reviewSource();
  const ui = await render(panel(first));
  await fill(ui);
  const oldPress = ui.getByRole('button', { name: button }).props.onClick;
  const next = reviewSource();
  await ui.rerender(panel(next));
  expect(ui.getByLabelText(field)).toHaveDisplayValue('');
  await act(() => oldPress());
  expect(first.onReview).not.toHaveBeenCalled();
  await fill(ui);
  next.details[0].acceptedPodId = id(40);
  await fireEvent.press(ui.getByText(button));
  expect(next.onReview).not.toHaveBeenCalled();
  expect(ui.getByText(/Chưa xác minh/)).toBeOnTheScreen();
});

it('retires the visible amount on loss of scope even if the transport object was reused', async () => {
  const data = reviewSource();
  const ui = await render(panel(data));
  await fill(ui);
  data.actor = id(49);
  await ui.rerender(panel(data));
  expect(ui.queryByText('125.000 VND')).toBeNull();
  expect(ui.queryByLabelText(field)).toBeNull();
  await ui.rerender(panel({ state: 'DENIED' }));
  expect(ui.getByText(/không còn quyền/)).toBeOnTheScreen();
  expect(data.onReview).not.toHaveBeenCalled();
});

it('does not display an amount when mounted outside the foreground', async () => {
  AppState.currentState = 'background';
  const ui = await render(panel(reviewSource()));
  expect(ui.queryByText('125.000 VND')).toBeNull();
  expect(ui.getByText(/Chưa xác minh/)).toBeOnTheScreen();
});

it('requires a new read after backgrounding and retires the old action even after foregrounding', async () => {
  const current = reviewSource();
  const listeners = jest.mocked(AppState.addEventListener);
  listeners.mockClear();
  const ui = await render(panel(current));
  await fill(ui);
  const press = ui.getByRole('button', { name: button }).props.onClick;
  const change = listeners.mock.calls.find(([type]) => type === 'change')![1];
  await act(() => { change('background'); change('active'); press(); });
  expect(ui.queryByText('125.000 VND')).toBeNull();
  expect(current.onReview).not.toHaveBeenCalled();
});

it('keeps the server attempt absent until assigned and ties each POD to the mixed release', () => {
  const { read, detail, submit, details } = wire();
  const partial = read({ ...detail, attemptId: null, attemptVersion: null });
  expect(partial.state).toBe('AWAITING_POD');
  expect(partial.pending).not.toHaveProperty('evidence');
  expect(partial.pending.terms.expected.minorUnits).toBe(125000);
  expect(JSON.parse(submit().request.body).pods).toEqual(details.map(({ parcelId, acceptedPodId }) =>
    ({ parcelId, podId: acceptedPodId })).reverse());
  details[0].acceptedPodId = details[1].acceptedPodId;
  expect(() => read()).toThrow();
  details.pop();
  expect(() => read()).toThrow();
});

it('rejects extra fields, mixed nulls, stale ETags, missing no-store, wrong Station and incomplete COD sets', () => {
  const { read, detail, headers, release } = wire();
  for (const patch of [{ attemptId: null }, { attemptVersion: null }, { attemptVersion: 0 }, { policyVersion: 'OTHER' },
    { privateData: true }, { assignmentVersion: 1 }, { shipmentId: id(15) }, { method: 'CASH' }, { currency: 'USD' },
    { expectedVnd: 1.1 }, { expectedVnd: 10000001 }, { parcelIds: [id(11)] }, { parcelIds: [id(11), id(11)] },
    { parcelIds: [id(15), id(11)] }]) expect(() => read({ ...detail, ...patch })).toThrow();
  for (const etag of ['1', 'W/"1"', '"2"', '']) expect(() => read(detail, { ...headers, etag })).toThrow();
  expect(() => read(detail, { ...headers, cacheControl: 'private' })).toThrow();
  expect(() => read(detail, headers, id(66))).toThrow();
  release.load.items.shift();
  release.scans.parcelIds = [];
  expect(() => read()).toThrow();
});

it('matches compact receipts only to a correlated original and never invents missing binding data', () => {
  const { submit, receipt, headers, details } = wire();
  const original = submit();
  const match = (sent: typeof original | null) =>
    parseCourierCodReceipt(receipt, headers, original.intent, sent, courierId, siteId);
  expect(match(null)).toEqual({ state: 'UNVERIFIED' });
  expect(match(submit(id(56)))).toEqual({ state: 'UNVERIFIED' });
  expect(match(submit())).toEqual({ state: 'MATCHED', collectionId: id(30), collectedAt });
  details[0].acceptedPodId = id(70);
  expect(match(submit())).toEqual({ state: 'UNVERIFIED' });
});

it('keeps a compact receipt unverified when the sent request differs from its intent', () => {
  const { submit, receipt, headers, details } = wire();
  const { intent, request } = submit();
  const otherKey = submit(id(56)).request;
  details[0].acceptedPodId = id(70);
  const otherProof = submit().request;
  const body = JSON.parse(request.body);
  for (const sent of [otherKey, otherProof,
    { ...request, assignmentId: id(51) }, { ...request, shipmentId: id(52) },
    { ...request, headers: { ...request.headers, 'If-Match': '"99"' as const } },
    { ...request, headers: { ...request.headers, 'idempotency-key': id(56) } },
    { ...request, body: JSON.stringify({ ...body, cashConfirmed: false }) },
    { ...request, body: JSON.stringify({ ...body, delivered: false }) },
    { ...request, body: JSON.stringify({ ...body, receivedVnd: 1 }) }]) {
    expect(parseCourierCodReceipt(receipt, headers, intent, { intent, request: sent }, courierId, siteId))
      .toEqual({ state: 'UNVERIFIED' });
  }
});

it('rejects altered receipts, impossible UTC, private fields and foreign reader context', () => {
  const { submit, receipt, headers } = wire();
  const sent = submit();
  const parse = (body: unknown, cacheControl = headers.cacheControl, actor = courierId, station = siteId) =>
    parseCourierCodReceipt(body, { cacheControl }, sent.intent, sent, actor, station);
  for (const patch of [{ receivedVnd: 125001 }, { receivedVnd: '125000' }, { obligationVersion: 2 },
    { attemptId: id(67) }, { assignmentVersion: 2 }, { currency: 'USD' }, { method: 'OTHER' },
    { collectedAt: '2026-02-30T00:00:00Z' }, { collectedAt: '2026-12-16T12:02:00+00:00' },
    { collectionId: key }, { collectionId: id(20) }, { collectionId: attempt.id }, { key }])
    expect(() => parse({ ...receipt, ...patch })).toThrow();
  expect(() => parse(receipt, '')).toThrow();
  expect(() => parse(receipt, 'no-store', id(71))).toThrow();
  expect(() => parse(receipt, 'no-store', courierId, id(72))).toThrow();
});

function mobileCod(store = testStore()) {
  const base = recovery(store);
  const { release, details, detail } = wire();
  const selected = { ...reference, shipmentId, parcelId: details[0].parcelId };
  const query = { origin: base.lookup.origin, selected, release, details };
  const collect = base.url.replace(/\/receipt$/, '');
  const get = collect + '?assignmentVersion=' + reference.assignmentVersion;
  const amount = (body: unknown = detail, etag = '"1"') => ({
    ...base.response(200, 'no-store', body), url: get,
    headers: { get: (name: string) => name === 'ETag' ? etag : 'no-store' },
  } as unknown as Response);
  return { ...base, query, collect, get, amount, detail };
}

it.each([0, 1, 2])('reads a committed two-parcel Release with %i scans in the current session', async count => {
  const { service, query, detail, amount, fetchImpl } = mobileCod();
  const { release } = query;
  release.load.items = release.load.items.filter(item => item.binding.shipmentId === shipmentId);
  expect(release.load.items).toHaveLength(2);
  release.scans.parcelIds = release.load.items.slice(0, count).map(item => item.binding.parcelId);
  fetchImpl.mockResolvedValueOnce(amount({ ...detail, attemptId: null, attemptVersion: null }))
    .mockResolvedValueOnce(amount());
  await expect(service.codDetail({ ...query, details: [] })).resolves.toMatchObject({ state: 'AWAITING_POD' });
  await expect(service.codDetail(query)).resolves.toMatchObject({ state: 'POD_BOUND' });
  expect(fetchImpl.mock.calls.map(([, init]) => init.method)).toEqual(['GET', 'GET']);
});

it('rejects a full scan set without a committed movement before reading the amount', async () => {
  const { service, query, fetchImpl } = mobileCod();
  Object.assign(query.release, { completed: null, opsConfirmed: false });
  await expect(service.codDetail(query)).rejects.toThrow('VALIDATION_FAILED');
  expect(fetchImpl).not.toHaveBeenCalled();
});

it('reads the released shipment with the exact version and withholds collection until every POD is bound', async () => {
  const { service, query, detail, amount, fetchImpl, get } = mobileCod();
  fetchImpl.mockResolvedValueOnce(amount({ ...detail, attemptId: null, attemptVersion: null }));
  await expect(service.codDetail({ ...query, details: [] })).resolves.toMatchObject({ state: 'AWAITING_POD' });
  expect(fetchImpl).toHaveBeenCalledWith(get, { method: 'GET', credentials: 'omit', redirect: 'error',
    headers: { Accept: 'application/json', Authorization: 'Bearer native', 'Cache-Control': 'no-store' } });
  fetchImpl.mockResolvedValueOnce(amount());
  await expect(service.codDetail(query)).resolves.toMatchObject({ state: 'POD_BOUND' });
  fetchImpl.mockResolvedValueOnce(amount());
  await expect(service.codDetail({ ...query, details: query.details.slice(1) })).rejects.toThrow('INVALID_RESPONSE');
});

it('rejects cross-shipment reads, changed authority, incomplete sets, weak ETags and mismatched URLs', async () => {
  const { service, query, detail, amount, fetchImpl, response } = mobileCod();
  await expect(service.codDetail({ ...query, selected: { ...query.selected, parcelId: id(15) } })).rejects.toThrow();
  await expect(service.codDetail({ ...query, origin: 'https://other.example.test' })).rejects.toThrow();
  expect(fetchImpl).not.toHaveBeenCalled();
  for (const invalid of [amount({ ...detail, parcelIds: detail.parcelIds.slice(1) }), amount(detail, 'W/"1"'), response()]) {
    fetchImpl.mockResolvedValueOnce(invalid);
    await expect(service.codDetail(query)).rejects.toThrow('INVALID_RESPONSE');
  }
});

it('stops before a reservation when the amount response has no URL', async () => {
  const { service, query, lookup, amount, fetchImpl, get } = mobileCod();
  const unbound = Object.assign(amount(), { url: '' });
  fetchImpl.mockResolvedValueOnce(unbound);
  await expect(service.collectCod(lookup, query)).rejects.toMatchObject({ status: 502 });
  expect(unbound.json).not.toHaveBeenCalled();
  expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([get]);
});

it('posts the eight-field original without query once and binds the compact receipt', async () => {
  const { service, fetchImpl, collect, lookup, response, receipt, query, amount } = mobileCod();
  fetchImpl.mockResolvedValueOnce(amount());
  fetchImpl.mockResolvedValueOnce({ ...response(), url: collect } as Response);
  await expect(service.collectCod(lookup, query)).resolves.toMatchObject({ state: 'MATCHED', collectionId: receipt.collectionId });
  expect(fetchImpl).toHaveBeenCalledWith(collect, { method: 'POST', credentials: 'omit', redirect: 'error',
    headers: { Accept: 'application/json', Authorization: 'Bearer native', 'Cache-Control': 'no-store',
      'Content-Type': 'application/json', ...lookup.original.request.headers }, body: lookup.original.request.body });
  await expect(service.collectCod(lookup, query)).rejects.toThrow('COD_RECEIPT_REQUIRED');
  expect(fetchImpl).toHaveBeenCalledTimes(2);
});

it('preserves the original after a lost POST response and allows only receipt recovery', async () => {
  const { service, fetchImpl, collect, lookup, url, get, query, amount } = mobileCod();
  fetchImpl.mockResolvedValueOnce(amount());
  fetchImpl.mockRejectedValueOnce(new Error('lost'));
  await expect(service.collectCod(lookup, query)).rejects.toThrow('SOURCE_UNAVAILABLE');
  const other = wire().submit(id(72));
  await expect(service.collectCod({ ...lookup, requested: other.intent, original: other }, query)).rejects.toThrow('COD_RECEIPT_REQUIRED');
  await expect(service.recoverCodReceipt(lookup)).resolves.toMatchObject({ state: 'MATCHED' });
  expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([get, collect, url]);
  for (const [, init] of fetchImpl.mock.calls.slice(1)) expect(init.body).toBe(lookup.original.request.body);
});

it('does not resubmit after a 401 refresh or overlapping confirmation', async () => {
  const { lookup, fetchImpl, snapshot, response, collect, query, amount } = mobileCod();
  fetchImpl.mockResolvedValueOnce(amount());
  const api = createCourierNativeApiClient({ baseUrl: lookup.origin, fetchImpl: fetchImpl as typeof fetch });
  fetchImpl.mockResolvedValueOnce({ ...response(401), url: collect } as Response);
  const session = {
    getSnapshot: () => snapshot, subscribe: () => () => {},
    runAuthenticated: async <T,>(request: (token: string) => Promise<T>) => {
      try { return await request('native'); }
      catch (error) {
        if ((error as { status: number }).status === 401) return request('refreshed');
        throw error;
      }
    },
  };
  const service = new CourierDeliveryAssignmentService(api, session, testStore());
  const attempts = await Promise.allSettled([service.collectCod(lookup, query), service.collectCod(lookup, query)]);
  for (const result of attempts) expect(result).toMatchObject({ status: 'rejected', reason: { code: 'COD_RECEIPT_REQUIRED' } });
  expect(fetchImpl).toHaveBeenCalledTimes(2);
});

it('drops a late collection receipt after station revocation and denies the next read', async () => {
  const { service, lookup, fetchImpl, snapshot, publish, response, collect, query, amount } = mobileCod();
  fetchImpl.mockResolvedValueOnce(amount());
  fetchImpl.mockImplementationOnce(async () => {
    snapshot.sites = [];
    publish();
    return { ...response(), url: collect } as Response;
  });
  await expect(service.collectCod(lookup, query)).rejects.toThrow('SESSION_CHANGED');
  await expect(service.codDetail(query)).rejects.toThrow('COD_CONTEXT_CHANGED');
  expect(fetchImpl).toHaveBeenCalledTimes(2);
});

describe('released shipment collection mode', () => {
  const { release, detail, details } = wire();
  const { items } = release.load;
  const binding = items[0].binding;
  const load = { assignment: { id: assignment.id, version: assignment.version, items, courierId, siteId,
    createdAt: collectedAt, updatedAt: collectedAt, state: 'ASSIGNED' as const },
    labels: items.map(({ binding: item }, index) => ({ ...item, barcode: 'label-' + index })) };
  const selected = { ...reference, ...binding };
  const path = '/api/v1/courier/delivery-assignments/' + assignment.id + '/shipments/' + shipmentId;
  const modePath = path + '/collection-mode?assignmentVersion=3&parcelId=' + binding.parcelId;
  const mode = { ...selected, mode: 'COD' };
  const confirm = 'Xác nhận giao hàng và thu hộ';

  function setup(failureRouting = false, refresh = false, handbackRouting = false, durable = false) {
    const { fetchImpl, response, amount, lookup, snapshot, get, collect } = mobileCod();
    const origin = lookup.origin;
    const api = createCourierNativeApiClient({ baseUrl: origin, collectionRouting: true, failureRouting, handbackRouting, fetchImpl: fetchImpl as typeof fetch });
    const assignments = new CourierDeliveryAssignmentService(api, {
      getSnapshot: () => snapshot, subscribe: () => () => {},
      runAuthenticated: async <T,>(request: (token: string) => Promise<T>) => {
        try { return await request('native'); }
        catch (error) { if (!refresh) throw error; return request('refreshed'); }
      },
    }, courierCodJournal, durable ? deliveryReceiptJournal : undefined);
    const status = (body: unknown = mode, code = 200, cache = 'no-store') =>
      ({ ...response(code, cache, body), url: origin + modePath } as Response);
    const reads = jest.fn(async (_load: unknown, item: typeof binding): Promise<CourierCompletionDetail | undefined> => details.find(p => p.parcelId === item.parcelId));
    const service = { detail: reads, pending: async () => null } as unknown as CourierDeliveryCompletionService;
    const releases = { detail: jest.fn(async () => release), labels: jest.fn(async () => load) };
    const panel = <CourierCollectionFlow assignments={assignments} releases={releases as unknown as CourierDeliveryReleaseService}
      service={service} load={load} binding={binding} onClose={jest.fn()} />;
    return { panel, service, assignments, status, reads, releases, fetchImpl, amount, response, origin, get, collect, snapshot };
  }

  afterEach(() => { mockDb.exec('DROP TABLE IF EXISTS originals'); mockKeys.clear(); });

  it('rejects an unbound non-COD decision before it can select the delivery workflow', async () => {
    const { assignments, status, fetchImpl } = setup();
    const unbound = Object.assign(status({ ...mode, mode: 'NON_COD' }), { url: '' });
    fetchImpl.mockResolvedValueOnce(unbound);
    await expect(assignments.collectionMode(load, selected)).rejects.toMatchObject({ status: 502 });
    expect(unbound.json).not.toHaveBeenCalled();
  });

  it('accepts only an explicit mode with the exact release and all four matching keys', async () => {
    const { assignments, status, fetchImpl, origin } = setup();
    for (const bad of [status({ ...mode, mode: 'UNKNOWN' }), status({ ...mode, mode: null }), status({ ...mode, extra: 1 }),
      status({ ...mode, parcelId: id(32) }), status({ ...mode, assignmentId: id(33) }), status({ ...mode, assignmentVersion: 1 }),
      status({ ...mode, shipmentId: id(34) }), status(selected), status(mode, 200, 'public'), status(mode, 403), status(mode, 503)]) {
      fetchImpl.mockResolvedValueOnce(bad);
      await expect(assignments.collectionMode(load, selected)).rejects.toThrow();
    }
    fetchImpl.mockResolvedValueOnce(status({ ...mode, mode: 'NON_COD' }));
    await expect(assignments.collectionMode(load, selected)).resolves.toMatchObject({ mode: 'NON_COD' });
    for (const [url, init] of fetchImpl.mock.calls) {
      expect(url).toBe(origin + modePath);
      expect(init.method).toBe('GET');
      expect(init.body).toBeUndefined();
    }
  });

  it.each([
    ['mode', 'phương thức thu hộ'],
    ['journal', 'biên nhận trên thiết bị'],
    ['release', 'bàn giao tại trạm'],
    ['labels', 'nhãn kiện'],
    ['parcel', 'trạng thái kiện'],
    ['amount', 'số tiền thu hộ'],
  ])('identifies the failed read at %s without exposing payloads or sending a command', async (step, caption) => {
    const { panel, status, fetchImpl, assignments, reads, releases } = setup();
    const failure = new Error('sensitive-debug-payload');
    fetchImpl.mockResolvedValueOnce(step === 'mode' ? status({}, 503) : status());
    if (step === 'journal') jest.spyOn(assignments, 'requireNoCodReceipt').mockRejectedValueOnce(failure);
    if (step === 'release') releases.detail.mockRejectedValueOnce(failure);
    if (step === 'labels') releases.labels.mockRejectedValueOnce(failure);
    if (step === 'parcel') reads.mockRejectedValueOnce(failure);
    if (step === 'amount') jest.spyOn(assignments, 'codDetail').mockRejectedValueOnce(failure);
    const ui = await render(panel);
    await ui.findByText('Kiểm tra lại đơn');
    expect(ui.getByRole('alert')).toHaveTextContent(`Chưa kiểm tra được ${caption}. Vui lòng thử lại.`);
    expect(ui.queryByText(/sensitive-debug-payload/)).toBeNull();
    expect(ui.queryByTestId('courier-delivery-completion')).toBeNull();
    expect(ui.queryByText(confirm)).toBeNull();
    expect(fetchImpl.mock.calls.map(([, init]) => init.method)).toEqual(['GET']);
  });

  it('explains an incomplete handover and stops before reading parcel details', async () => {
    const { panel, status, fetchImpl, releases, reads } = setup();
    fetchImpl.mockResolvedValueOnce(status());
    releases.detail.mockResolvedValueOnce({ ...release, completed: null } as unknown as typeof release);
    const ui = await render(panel);
    expect(await ui.findByText(/Chưa có biên nhận bàn giao/)).toBeOnTheScreen();
    expect(reads).not.toHaveBeenCalled();
    expect(releases.labels).not.toHaveBeenCalled();
  });

  it('keeps a read-only COD assignment out of cash collection and receipt recovery', async () => {
    const { snapshot, panel, fetchImpl, amount, status } = setup();
    const read = ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_CONFIRM', 'COD_COLLECTION_READ'];
    const station = { ...snapshot.sites[0], permissions: read };
    const other = { ...station, id: '99999999-9999-4999-8999-999999999999', permissions: [...read, 'COD_COLLECTION_CONFIRM'] };
    snapshot.sites = [station, other];
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount());
    const ui = await render(panel);
    expect(await ui.findByText(/Chưa có quyền xác nhận thu hộ tại trạm này/)).toBeOnTheScreen();
    expect(ui.queryByLabelText(field)).toBeNull();
    expect(fetchImpl.mock.calls.map(([, init]) => init.method)).toEqual(['GET', 'GET']);

    const direct = mobileCod();
    direct.snapshot.sites = [station, other];
    await expect(direct.service.collectCod(direct.lookup, direct.query)).rejects.toMatchObject({ status: 403 });
    await expect(direct.service.recoverCodReceipt(direct.lookup)).rejects.toMatchObject({ status: 403 });
    await expect(direct.service.pendingCod(courierId, siteId)).rejects.toMatchObject({ status: 403 });
    direct.snapshot.sites = [{ ...station, permissions: ['COD_COLLECTION_CONFIRM'] }];
    await expect(direct.service.codDetail(direct.query)).rejects.toMatchObject({ status: 403 });
    expect(direct.fetchImpl).not.toHaveBeenCalled();
  });

  it('keeps the cash form closed when a parcel has already been delivered', async () => {
    const { panel, status, fetchImpl, reads } = setup();
    fetchImpl.mockResolvedValueOnce(status());
    reads.mockResolvedValueOnce({ ...details[0], completionVersion: 2, state: 'DELIVERED', deliveredAt: collectedAt });
    const ui = await render(panel);
    expect(await ui.findByText(/Trạng thái kiện đã thay đổi/)).toBeOnTheScreen();
    expect(ui.queryByLabelText(field)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
  });

  it('keeps the cash form closed when the device cannot verify a pending delivery receipt', async () => {
    const { panel, status, fetchImpl, amount, service } = setup();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount());
    jest.spyOn(service, 'pending').mockRejectedValueOnce(new Error('private storage detail'));
    const ui = await render(panel);
    expect(await ui.findByText(/Chưa kiểm tra được biên nhận giao hàng/)).toBeOnTheScreen();
    expect(ui.queryByLabelText(field)).toBeNull();
    expect(fetchImpl.mock.calls.map(([, init]) => init.method)).toEqual(['GET', 'GET']);
  });

  it('blocks both workflows on mode denial without fetching a release or a POD', async () => {
    const { panel, status, fetchImpl, reads, releases } = setup();
    fetchImpl.mockResolvedValueOnce(status({}, 403));
    const ui = await render(panel);
    expect(await ui.findByText(/không còn quyền/)).toBeOnTheScreen();
    expect(reads).not.toHaveBeenCalled();
    expect(releases.detail).not.toHaveBeenCalled();
    expect(ui.queryByText('Xác nhận đã giao kiện')).toBeNull();
    expect(ui.queryByLabelText(field)).toBeNull();
  });

  const failurePath = '/api/v1/courier/delivery-assignments/' + assignment.id + '/parcels/' + binding.parcelId + '/failures';
  const reported = { attemptId: id(95), recordedAt: collectedAt };
  const observation = { reason: 'REFUSED', outcome: 'RECIPIENT_REFUSED', site: 'NOT_VERIFIED' } as const;
  const report = { key, observation, confirmed: true } as const;
  async function beforeCodPayment(partial = false) {
    const f = setup(true, false, true, true);
    const awaiting = f.amount({ ...detail, attemptId: null, attemptVersion: null });
    f.reads.mockImplementation(async (_, item) => {
      const current = details.find(row => row.parcelId === item.parcelId)!;
      return partial && item.parcelId !== binding.parcelId ? current : { ...current, acceptedPodId: null };
    });
    f.fetchImpl.mockResolvedValueOnce(f.status()).mockResolvedValueOnce(awaiting);
    const ui = await render(f.panel);
    await ui.findByText('Mở camera chụp ảnh POD');
    return { ...f, ui, awaiting };
  }

  async function reviewCodFailure() {
    const f = await beforeCodPayment();
    await fireEvent.press(f.ui.getByText('Không giao được kiện'));
    for (const name of ['Người nhận từ chối thanh toán COD', 'Người nhận xác nhận không đồng ý trả tiền', 'Chưa kiểm tra tại chỗ'])
      await fireEvent.press(f.ui.getByRole('radio', { name }));
    await fireEvent.press(f.ui.getByRole('checkbox', { name: /chưa giao cả 2 kiện và chưa thu tiền/ }));
    await fireEvent.press(f.ui.getByText('Kiểm tra trước khi gửi'));
    expect(f.ui.getByText(/Cả đơn COD · 2 kiện/)).toBeOnTheScreen();
    return f;
  }

  it('keeps the failure and cash forms closed if any parcel in a COD shipment has a POD', async () => {
    const { ui, fetchImpl } = await beforeCodPayment(true);
    expect(ui.queryByText('Không giao được kiện')).toBeNull();
    expect(ui.queryByLabelText(field)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it.each(['POD', 'pending', 'collection', 'mode'])('rechecks the whole COD shipment on a late %s change', async change => {
    const f = await reviewCodFailure();
    f.fetchImpl.mockResolvedValueOnce(f.status(change === 'mode' ? { ...mode, mode: 'NON_COD' } : mode));
    if (change === 'POD') f.reads.mockImplementation(async (_, item) => details.find(row => row.parcelId === item.parcelId));
    if (change === 'pending') jest.spyOn(f.service, 'pending').mockRejectedValueOnce(new Error('unreadable'));
    if (change === 'collection') jest.spyOn(f.assignments, 'requireNoCodReceipt').mockRejectedValueOnce(new Error('pending'));
    await fireEvent.press(f.ui.getByText('Xác nhận giao thất bại'));
    expect(await f.ui.findByText(/Không thể xác minh quyền/)).toBeOnTheScreen();
    expect(f.fetchImpl.mock.calls.every(([, init]) => init.method === 'GET')).toBe(true);
    expect(f.assignments.failureStatus(load, selected)).toBeNull();
  });

  it('recovers one COD refusal by original key after restart without POD, collection or automatic handback', async () => {
    const f = await reviewCodFailure();
    f.fetchImpl.mockResolvedValueOnce(f.status()).mockResolvedValueOnce(f.awaiting).mockRejectedValueOnce(new Error('lost'));
    const confirmFailure = f.ui.getByText('Xác nhận giao thất bại');
    await fireEvent.press(confirmFailure);
    await f.ui.findByText('Tra biên nhận');
    const posts = f.fetchImpl.mock.calls.filter(([, init]) => init.method === 'POST');
    expect(posts).toHaveLength(1);
    const [url, request] = posts[0];
    expect(url).toBe(f.origin + failurePath);
    expect(JSON.parse(String(request.body))).toEqual({ siteId, shipmentId, completionVersion: 1, reason: 'COD_PAYMENT_REFUSED',
      contactOutcome: 'RECIPIENT_REFUSED_COD', siteVerification: 'NOT_VERIFIED', confirmed: true });
    await f.ui.unmount();
    const next = setup(true, false, true, true);
    for (const changed of [[items[0]], [items[0], { ...items[1], binding: { shipmentId, parcelId: id(88) } }]]) {
      await expect(next.assignments.restoreFailure({ ...load, assignment: { ...load.assignment, items: changed } }, selected))
        .rejects.toMatchObject({ status: 409, code: 'FAILURE_CONTEXT_CHANGED' });
    }
    const sibling = await render(<CourierCollectionFlow assignments={next.assignments} service={next.service}
      load={load} binding={items[1].binding} onClose={jest.fn()} />);
    expect(await sibling.findByText(/Mở kiện đã báo/)).toBeOnTheScreen();
    expect(next.fetchImpl).not.toHaveBeenCalled();
    await sibling.unmount();
    const ui = await render(next.panel);
    next.fetchImpl.mockResolvedValueOnce({ ...next.response(200, 'no-store', reported), url: url + '/receipt' } as Response);
    await fireEvent.press(await ui.findByText('Tra biên nhận'));
    expect(await ui.findByText(/Cả đơn COD chưa giao/)).toBeOnTheScreen();
    expect(next.fetchImpl.mock.calls).toEqual([[url + '/receipt', request]]);
    const parcelIds = details.map(({ parcelId }) => parcelId);
    const parcels = parcelIds.map(parcelId => ({ parcelId, ...reference }));
    const grouped = { ...requestedHandback, parcels: parcels.slice().reverse() };
    const requestUrl = next.origin + handbackRequestPath;
    next.fetchImpl.mockResolvedValueOnce({ ...next.response(200, 'no-store', requestedHandback), url: requestUrl } as Response);
    await fireEvent.press(ui.getByText('Yêu cầu trả về trạm'));
    await ui.findByText('Tra yêu cầu trả trạm');
    expect(ui.queryByText('Đã ghi nhận yêu cầu trả trạm')).toBeNull();
    const original = next.fetchImpl.mock.calls[1][1];
    expect(JSON.parse(String(original.body))).toEqual({ siteId, shipmentId });
    for (const wrong of [[parcels[0], parcels[0]], [parcels[0], { ...parcels[1], assignmentVersion: 4 }],
      [parcels[0], { ...parcels[1], parcelId: items[2].binding.parcelId }]]) {
      next.fetchImpl.mockResolvedValueOnce({ ...next.response(200, 'no-store', { ...grouped, parcels: wrong }),
        url: requestUrl + '/receipt' } as Response);
      await fireEvent.press(ui.getByText('Tra yêu cầu trả trạm'));
      expect(ui.queryByText('Đã ghi nhận yêu cầu trả trạm')).toBeNull();
    }
    next.fetchImpl.mockResolvedValueOnce({ ...next.response(200, 'no-store', grouped), url: requestUrl + '/receipt' } as Response);
    await fireEvent.press(ui.getByText('Tra yêu cầu trả trạm'));
    expect(await ui.findByText('Đủ 2 kiện của đơn COD')).toBeOnTheScreen();
    expect(next.fetchImpl.mock.calls.slice(2)).toEqual(Array(4).fill([requestUrl + '/receipt', original]));
    await ui.unmount();
    next.assignments.dispose();
    const restarted = setup(true, false, true, true);
    await restarted.assignments.restoreFailure(load, selected);
    const lookup = () => restarted.assignments.requestHandback(load, selected, 'receipt', () => true);
    restarted.fetchImpl.mockResolvedValueOnce({ ...restarted.response(200, 'no-store', requestedHandback),
      url: requestUrl + '/receipt' } as Response).mockResolvedValueOnce({ ...restarted.response(200, 'no-store', grouped),
      url: requestUrl + '/receipt' } as Response);
    await expect(lookup()).rejects.toMatchObject({ status: 502 });
    await expect(lookup()).resolves.toEqual(grouped);
    expect(restarted.fetchImpl.mock.calls).toEqual(Array(2).fill([requestUrl + '/receipt', original]));
  });

  it('keeps normal non-COD delivery available without borrowing failure authority from another station', async () => {
    const f = setup(true, false, true, true);
    const site = { ...f.snapshot.sites[0], permissions: ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_CONFIRM'] };
    f.snapshot.sites = [site, { ...site, id: id(78), permissions: [...site.permissions, 'DELIVERY_FAILURE_CONFIRM'] }];
    f.reads.mockResolvedValue({ ...details[0], acceptedPodId: null });
    f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }));
    const ui = await render(f.panel);
    await ui.findByText('Bắt đầu giao');
    expect(ui.queryByText('Không giao được kiện')).toBeNull();
    await expect(f.assignments.submitFailure(load, selected, report, () => true)).rejects.toMatchObject({ status: 403 });
    expect(f.fetchImpl).toHaveBeenCalledTimes(1);
  });

  it('keeps an unresolved failure after revocation without offering another delivery or a receipt lookup', async () => {
    const first = setup(true, false, true, true);
    first.fetchImpl.mockResolvedValueOnce(first.status({ ...mode, mode: 'NON_COD' })).mockRejectedValueOnce(new Error('lost'));
    await expect(first.assignments.submitFailure(load, selected, report, () => true)).rejects.toThrow();
    first.assignments.dispose();
    const next = setup(true, false, true, true);
    next.snapshot.sites = [{ ...next.snapshot.sites[0], permissions: ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_CONFIRM'] }];
    const ui = await render(next.panel);
    await ui.findByText(/không còn quyền/);
    expect(ui.queryByText('Tra biên nhận')).toBeNull();
    expect(ui.queryByText('Bắt đầu giao')).toBeNull();
    await expect(next.assignments.submitFailure(load, selected, 'receipt', () => true)).rejects.toMatchObject({ status: 403 });
    expect(next.fetchImpl).not.toHaveBeenCalled();
    const restored = setup(true, false, true, true);
    await restored.assignments.restoreFailure(load, selected);
    expect(restored.assignments.failureStatus(load, selected)).toBe('unknown');
  });

  it('does not infer handback authority from a confirmed failure', async () => {
    const f = setup(true, false, true);
    const permissions = ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_CONFIRM', 'DELIVERY_FAILURE_CONFIRM'];
    f.snapshot.sites = [{ ...f.snapshot.sites[0], permissions }];
    f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }))
      .mockResolvedValueOnce({ ...f.response(200, 'no-store', reported), url: f.origin + failurePath } as Response)
      .mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }));
    await f.assignments.submitFailure(load, selected, report, () => true);
    const ui = await render(f.panel);
    await ui.findByText('Mã lần giao ' + reported.attemptId);
    expect(ui.queryByText(/Nếu không còn đủ điều kiện giao lại/)).toBeNull();
    await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true))
      .rejects.toMatchObject({ status: 403 });
    expect(f.fetchImpl).toHaveBeenCalledTimes(3);
  });

  async function reviewFailure(handbackRouting = false) {
    const f = setup(true, false, handbackRouting);
    f.reads.mockResolvedValue({ ...details[0], acceptedPodId: null });
    f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }));
    const ui = await render(f.panel);
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    for (const name of ['Người nhận từ chối nhận hàng', 'Người nhận xác nhận từ chối', 'Chưa kiểm tra tại chỗ'])
      await fireEvent.press(ui.getByRole('radio', { name }));
    await fireEvent.press(ui.getByRole('checkbox'));
    await fireEvent.press(ui.getByText('Kiểm tra trước khi gửi'));
    expect(f.fetchImpl).toHaveBeenCalledTimes(1);
    return { ...f, ui, confirm: ui.getByText('Xác nhận giao thất bại') };
  }

  const requestedHandback = { stationId: siteId, stationVersion: 1, requestId: id(126), requestVersion: 1,
    parcels: [{ parcelId: binding.parcelId, assignmentId: assignment.id, assignmentVersion: assignment.version }] };
  const handbackRequestPath = failurePath.replace('/failures', '/handback-request');
  it('restarts with the original failure and handback bindings, never repeating either command', async () => {
    const f = setup(true, false, true, true);
    f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }))
      .mockResolvedValueOnce({ ...f.response(200, 'no-store', reported), url: f.origin + failurePath } as Response)
      .mockRejectedValueOnce(new Error('lost'));
    await f.assignments.submitFailure(load, selected, report, () => true);
    await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true)).rejects.toThrow();
    expect(JSON.stringify(mockDb.prepare('SELECT * FROM originals').all())).not.toContain(selected.parcelId);
    f.assignments.dispose();
    const next = setup(true, false, true, true);
    await next.assignments.restoreFailure(load, selected);
    expect(next.assignments.failureStatus(load, selected)).toBe('unknown');
    expect(next.assignments.handbackRequestStatus(load, selected)).toBe('unknown');
    await expect(next.assignments.submitFailure(load, selected, report, () => true)).rejects.toThrow();
    expect(next.fetchImpl).not.toHaveBeenCalled();
    next.fetchImpl.mockResolvedValueOnce({ ...next.response(200, 'no-store', reported), url: next.origin + failurePath + '/receipt' } as Response)
      .mockResolvedValueOnce({ ...next.response(200, 'no-store', requestedHandback), url: next.origin + handbackRequestPath + '/receipt' } as Response);
    await expect(next.assignments.submitFailure(load, selected, 'receipt', () => true)).resolves.toEqual(reported);
    await expect(next.assignments.requestHandback(load, selected, 'receipt', () => true)).resolves.toEqual(requestedHandback);
    expect(next.fetchImpl.mock.calls).toEqual(f.fetchImpl.mock.calls.slice(1).map(([url, init]) => [url + '/receipt', init]));
  });
  async function failedForHandback(refresh = false) {
    const f = setup(true, refresh, true);
    f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }))
      .mockResolvedValueOnce({ ...f.response(200, 'no-store', reported), url: f.origin + failurePath } as Response);
    await f.assignments.submitFailure(load, selected, report, () => true);
    return f;
  }

  it('requests handback only after a matched failure and discloses no history or receiving destination input', async () => {
    const empty = setup(true, false, true);
    await expect(empty.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true)).rejects.toBeDefined();
    expect(empty.fetchImpl).not.toHaveBeenCalled();
    const f = await failedForHandback();
    f.fetchImpl.mockResolvedValueOnce({ ...f.response(200, 'no-store', requestedHandback), url: f.origin + handbackRequestPath } as Response);
    await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true)).resolves.toEqual(requestedHandback);
    const [url, init] = f.fetchImpl.mock.calls[2];
    expect(url).toBe(f.origin + handbackRequestPath);
    expect(JSON.parse(String(init.body))).toEqual({ siteId, shipmentId });
    expect(init).toMatchObject({ method: 'POST', credentials: 'omit', redirect: 'error',
      headers: { 'Idempotency-Key': id(127), 'If-Match': '"3"', 'Cache-Control': 'no-store' } });
    await expect(f.assignments.requestHandback(load, selected, { key: id(128), confirmed: true }, () => true)).rejects.toBeDefined();
    expect(f.fetchImpl).toHaveBeenCalledTimes(3);
  });

  it('retains the original handback request after response loss and only performs read-only recovery', async () => {
    const f = await failedForHandback();
    f.fetchImpl.mockRejectedValueOnce(new Error('lost'));
    await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true)).rejects.toBeDefined();
    expect(f.assignments.handbackRequestStatus(load, selected)).toBe('unknown');
    await expect(f.assignments.requestHandback(load, selected, { key: id(128), confirmed: true }, () => true)).rejects.toBeDefined();
    const url = f.origin + handbackRequestPath + '/receipt';
    f.fetchImpl.mockResolvedValueOnce({ ...f.response(200, 'no-store', requestedHandback), url } as Response);
    await expect(f.assignments.requestHandback(load, selected, 'receipt', () => true)).resolves.toEqual(requestedHandback);
    expect(f.fetchImpl.mock.calls[3]).toEqual([url, f.fetchImpl.mock.calls[2][1]]);
    expect(mockKeys.size).toBe(0);
  });

  it('refresh after the first handback request switches to the same-key receipt without resubmission', async () => {
    const f = await failedForHandback(true);
    f.fetchImpl.mockResolvedValueOnce({ ...f.response(401), url: f.origin + handbackRequestPath } as Response)
      .mockResolvedValueOnce({ ...f.response(200, 'no-store', requestedHandback), url: f.origin + handbackRequestPath + '/receipt' } as Response);
    await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true)).resolves.toEqual(requestedHandback);
    expect(f.fetchImpl.mock.calls.slice(2).map(([url]) => url)).toEqual([f.origin + handbackRequestPath, f.origin + handbackRequestPath + '/receipt']);
    expect(f.fetchImpl.mock.calls[2][1].body).toBe(f.fetchImpl.mock.calls[3][1].body);
  });

  it('rejects changed handback station parcel version and extra disclosure without retiring the original', async () => {
    for (const body of [{ ...requestedHandback, stationId: id(128) }, { ...requestedHandback, stationVersion: 2 },
      { ...requestedHandback, parcels: [...requestedHandback.parcels, { parcelId: items[1].binding.parcelId, ...reference }] },
      { ...requestedHandback, parcels: [{ ...requestedHandback.parcels[0], assignmentVersion: 4 }] },
      { ...requestedHandback, historyId: id(129) }, { ...requestedHandback, parcels: [] }]) {
      const f = await failedForHandback();
      f.fetchImpl.mockResolvedValueOnce({ ...f.response(200, 'no-store', body), url: f.origin + handbackRequestPath } as Response);
      await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true)).rejects.toMatchObject({ status: 502 });
      expect(f.assignments.handbackRequestStatus(load, selected)).toBe('unknown');
    }
  });

  it('cannot send a handback request from inactive UI or restore a receipt after scope loss', async () => {
    const f = await failedForHandback();
    await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => false)).rejects.toBeDefined();
    expect(f.fetchImpl).toHaveBeenCalledTimes(2);
    f.fetchImpl.mockImplementationOnce(async () => {
      f.snapshot.sites = [];
      return { ...f.response(200, 'no-store', requestedHandback), url: f.origin + handbackRequestPath } as Response;
    });
    await expect(f.assignments.requestHandback(load, selected, { key: id(127), confirmed: true }, () => true)).rejects.toBeDefined();
    expect(() => f.assignments.handbackRequestStatus(load, selected)).toThrow();
  });

  it('shows a separate explicit handback action after failure and never confirms physical handover automatically', async () => {
    const f = await reviewFailure(true);
    f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }))
      .mockResolvedValueOnce({ ...f.response(200, 'no-store', reported), url: f.origin + failurePath } as Response);
    await fireEvent.press(f.confirm);
    await f.ui.findByText('Đã ghi nhận lần giao thất bại');
    f.fetchImpl.mockResolvedValueOnce({ ...f.response(200, 'no-store', requestedHandback), url: f.origin + handbackRequestPath } as Response);
    await fireEvent.press(f.ui.getByText('Yêu cầu trả về trạm'));
    expect(await f.ui.findByText('Đã ghi nhận yêu cầu trả trạm')).toBeOnTheScreen();
    expect(f.fetchImpl.mock.calls[3][0]).toBe(f.origin + handbackRequestPath);
    expect(f.fetchImpl).toHaveBeenCalledTimes(4);
  });

  it('retires the final failure action on Android blur without recording or resuming a write', async () => {
    const listeners = jest.mocked(AppState.addEventListener);
    listeners.mockClear();
    const f = await reviewFailure();
    const press = f.ui.getByRole('button', { name: 'Xác nhận giao thất bại' }).props.onClick;
    const event = (type: 'blur' | 'focus') => listeners.mock.calls.filter(([name]) => name === type);
    await act(() => { event('blur').forEach(([, callback]) => callback('active')); });
    await act(() => { event('focus').forEach(([, callback]) => callback('active')); press(); });
    expect(f.ui.queryByText('Xác nhận giao thất bại')).toBeNull();
    expect(f.fetchImpl).toHaveBeenCalledTimes(1);
    expect(f.assignments.failureStatus(load, selected)).toBeNull();
  });

  it('rejects a stale binding and keeps a matched attempt closed in this session', async () => {
    const { assignments, fetchImpl, status, origin, response } = setup(true);
    for (const ref of [{ ...selected, assignmentVersion: 4 }, { ...selected, shipmentId: id(123) },
      { ...selected, parcelId: id(125) }]) {
      await expect(assignments.submitFailure(load, ref, report, () => true)).rejects.toBeDefined();
    }
    expect(fetchImpl).not.toHaveBeenCalled();
    fetchImpl.mockResolvedValueOnce(status({ ...mode, mode: 'NON_COD' }))
      .mockResolvedValueOnce({ ...response(200, 'no-store', reported), url: origin + failurePath } as Response);
    const first = assignments.submitFailure(load, selected, report, () => true);
    await expect(assignments.submitFailure(load, selected, report, () => true)).rejects.toBeDefined();
    await expect(first).resolves.toEqual(reported);
    await expect(assignments.submitFailure(load, selected, report, () => true)).rejects.toBeDefined();
    await expect(assignments.submitFailure(load, selected, 'receipt', () => true)).rejects.toBeDefined();
    expect(assignments.failureStatus(load, selected)).toEqual(reported);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('requires a fresh non-COD decision for the same parcel on a successor assignment', async () => {
    const { assignments, fetchImpl, status, origin, response, service, reads } = setup(true);
    const initial = { ...selected, mode: 'NON_COD' };
    fetchImpl.mockResolvedValueOnce(status(initial))
      .mockResolvedValueOnce({ ...response(200, 'no-store', reported), url: origin + failurePath } as Response);
    await assignments.submitFailure(load, selected, { ...report, observation: {
      reason: 'RECIPIENT_RESCHEDULED', outcome: 'RECIPIENT_REQUESTED_RESCHEDULE', site: 'NOT_VERIFIED',
    } }, () => true);

    const next = { ...binding, assignmentId: id(123), assignmentVersion: 1 };
    const successor = { assignment: { ...load.assignment, id: next.assignmentId, version: next.assignmentVersion,
      items: [{ binding, custodyVersion: items[0].custodyVersion + 1 }] }, labels: [load.labels[0]] };
    const url = origin + '/api/v1/courier/delivery-assignments/' + next.assignmentId + '/shipments/' + shipmentId
      + '/collection-mode?assignmentVersion=1&parcelId=' + binding.parcelId;
    const decision = (body: unknown, code = 200) => ({ ...response(code, 'no-store', body), url } as Response);
    expect(assignments.failureStatus(load, selected)).toEqual(reported);
    expect(assignments.failureStatus(successor, next)).toBeNull();
    await expect(assignments.submitFailure(successor, next, 'receipt', () => true))
      .rejects.toMatchObject({ status: 409, code: 'FAILURE_RECEIPT_REQUIRED' });
    fetchImpl.mockResolvedValueOnce(decision(initial));
    await expect(assignments.collectionMode(successor, next)).rejects.toMatchObject({ status: 502, code: 'INVALID_RESPONSE' });

    reads.mockResolvedValue({ ...details[0], ...next, acceptedPodId: null });
    fetchImpl.mockResolvedValueOnce(decision({ ...next, mode: 'NON_COD' }));
    const ui = await render(<CourierCollectionFlow assignments={assignments} service={service}
      load={successor} binding={binding} onClose={jest.fn()} />);
    expect(await ui.findByText('Không giao được kiện')).toBeOnTheScreen();
    expect(ui.queryByText('Mã lần giao ' + reported.attemptId)).toBeNull();
    fetchImpl.mockResolvedValueOnce(decision({}, 404));
    await expect(assignments.submitFailure(successor, next, { ...report, key: id(124) }, () => true))
      .rejects.toMatchObject({ status: 404 });
    expect(assignments.failureStatus(successor, next)).toBeNull();
    expect(fetchImpl.mock.calls.slice(2).map(([path, init]) => [path, init.method]))
      .toEqual([[url, 'GET'], [url, 'GET'], [url, 'GET']]);
  });

  it('hides the operation by default and whenever the selected parcel already has a POD', async () => {
    for (const enabled of [false, true]) {
      const f = setup(enabled);
      if (!enabled) f.reads.mockResolvedValue({ ...details[0], acceptedPodId: null });
      f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' }));
      const ui = await render(f.panel);
      await ui.findByText(load.labels[0].barcode);
      expect(ui.queryByText('Không giao được kiện')).toBeNull();
      expect(f.assignments.routesFailures).toBe(enabled);
      await ui.unmount();
    }
  });

  it('sends one observed failure then only checks the exact receipt after losing the response', async () => {
    const { ui, origin, status, fetchImpl, confirm: send, response } = await reviewFailure();
    fetchImpl.mockResolvedValueOnce(status({ ...mode, mode: 'NON_COD' })).mockRejectedValueOnce(new Error('lost'));
    await fireEvent.press(send);
    expect(ui.queryByText('Xác nhận giao thất bại')).toBeNull();
    const [path, original] = fetchImpl.mock.calls[2];
    expect(path).toBe(origin + failurePath);
    expect(original).toMatchObject({ method: 'POST', credentials: 'omit', redirect: 'error',
      headers: { 'If-Match': '"3"', 'Idempotency-Key': expect.any(String) } });
    expect(JSON.parse(String(original.body))).toEqual({ siteId, shipmentId, completionVersion: 1, reason: 'REFUSED',
      contactOutcome: 'RECIPIENT_REFUSED', siteVerification: 'NOT_VERIFIED', confirmed: true });
    fetchImpl.mockResolvedValueOnce({ ...response(200, 'no-store', reported), url: path + '/receipt' } as Response);
    await fireEvent.press(await ui.findByText('Tra biên nhận'));
    expect(fetchImpl.mock.calls[3]).toEqual([path + '/receipt', original]);
    expect(await ui.findByText('Đã ghi nhận lần giao thất bại')).toBeOnTheScreen();
    expect(ui.getByText('Mã lần giao ' + reported.attemptId)).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenCalledTimes(4);
    expect(mockKeys.size).toBe(0);
  });

  async function leaveUnresolved() {
    const f = await reviewFailure();
    f.fetchImpl.mockResolvedValueOnce(f.status({ ...mode, mode: 'NON_COD' })).mockRejectedValueOnce(new Error('lost'));
    await fireEvent.press(f.confirm);
    await f.ui.findByText('Tra biên nhận');
    await f.ui.unmount();
    return f;
  }

  it('reopens only the original lookup without depending on collection-mode or repeating a write', async () => {
    const f = await leaveUnresolved();
    f.reads.mockClear();
    const [path, original] = f.fetchImpl.mock.calls[2];
    const url = path + '/receipt';
    const ui = await render(f.panel);
    expect(f.fetchImpl).toHaveBeenCalledTimes(3);
    for (const code of [403, 404]) {
      f.fetchImpl.mockResolvedValueOnce({ ...f.response(code), url } as Response);
      await fireEvent.press(await ui.findByText('Tra biên nhận'));
      expect(f.assignments.failureStatus(load, selected)).toBe('unknown');
      expect(ui.queryByText('Không giao được kiện')).toBeNull();
      expect(ui.queryByText('Đã ghi nhận lần giao thất bại')).toBeNull();
    }
    f.fetchImpl.mockResolvedValueOnce({ ...f.response(200, 'no-store', reported), url } as Response);
    await fireEvent.press(await ui.findByText('Tra biên nhận'));
    expect(await ui.findByText('Mã lần giao ' + reported.attemptId)).toBeOnTheScreen();
    expect(f.fetchImpl.mock.calls.slice(3)).toEqual(Array(3).fill([url, original]));
    expect(f.reads).not.toHaveBeenCalled();
    expect(mockKeys.size).toBe(0);
  });

  it('never offers a pending lookup for the second parcel of the same shipment', async () => {
    const f = await leaveUnresolved();
    f.fetchImpl.mockRejectedValueOnce(new Error('unavailable'));
    const ui = await render(<CourierCollectionFlow assignments={f.assignments} service={f.service}
      load={load} binding={items[1].binding} onClose={jest.fn()} />);
    expect(f.fetchImpl.mock.calls[3][0]).toContain('parcelId=' + items[1].binding.parcelId);
    expect(ui.queryByText('Tra biên nhận')).toBeNull();
    expect(f.assignments.failureStatus(load, selected)).toBe('unknown');
  });

  it('fails closed if the original disappears between receipt routing and rendering', async () => {
    const f = await leaveUnresolved();
    const getStatus = f.assignments.failureStatus.bind(f.assignments);
    jest.spyOn(f.assignments, 'failureStatus').mockImplementationOnce((current, item) => {
      const saved = getStatus(current, item);
      f.assignments.dispose();
      return saved;
    });
    f.reads.mockClear();
    const ui = await render(f.panel);
    expect(await ui.findByText(/Không thể xác minh quyền/)).toBeOnTheScreen();
    expect(ui.queryByText('Tra biên nhận')).toBeNull();
    expect(f.reads).not.toHaveBeenCalled();
    expect(f.fetchImpl).toHaveBeenCalledTimes(3);
  });

  it('blocks an orphaned lookup after scope disposal without opening a fresh failure form', async () => {
    const f = await leaveUnresolved();
    const ui = await render(f.panel);
    const lookup = await ui.findByText('Tra biên nhận');
    f.assignments.dispose();
    await fireEvent.press(lookup);
    expect(await ui.findByText(/Không thể xác minh quyền/)).toBeOnTheScreen();
    expect(ui.queryByText('Không giao được kiện')).toBeNull();
    expect(f.fetchImpl).toHaveBeenCalledTimes(3);
  });

  it('never transmits an observation when mode changed to COD after review', async () => {
    const f = await reviewFailure();
    f.fetchImpl.mockResolvedValueOnce(f.status());
    await fireEvent.press(f.confirm);
    expect(f.fetchImpl.mock.calls.every(([, init]) => init.method === 'GET')).toBe(true);
    expect(f.assignments.failureStatus(load, selected)).toBeNull();
  });

  it('prevents the authenticated refresh callback from repeating a transmitted failure', async () => {
    const { assignments, fetchImpl, status, response, origin } = setup(true, true);
    fetchImpl.mockResolvedValueOnce(status({ ...mode, mode: 'NON_COD' }))
      .mockResolvedValueOnce({ ...response(401), url: origin + failurePath } as Response);
    await expect(assignments.submitFailure(load, selected, report, () => true)).rejects.toBeDefined();
    expect(assignments.failureStatus(load, selected)).toBe('unknown');
    await expect(assignments.submitFailure(load, selected, report, () => true)).rejects.toBeDefined();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('keeps a receipt-only operation on denial, wrong origin, private fields or unexpected timestamps', async () => {
    const { assignments, fetchImpl, status, response, origin } = setup(true);
    const receipt = () => assignments.submitFailure(load, selected, 'receipt', () => true);
    await expect(receipt()).rejects.toBeDefined();
    expect(fetchImpl).not.toHaveBeenCalled();
    fetchImpl.mockResolvedValueOnce(status({ ...mode, mode: 'NON_COD' })).mockRejectedValueOnce(new Error('lost'));
    await expect(assignments.submitFailure(load, selected, report, () => true)).rejects.toBeDefined();
    const url = origin + failurePath + '/receipt';
    for (const result of [
      { ...response(200, 'no-store', reported), url: '' },
      { ...response(200, 'no-store', reported), url: origin + '/other' },
      { ...response(403), url }, { ...response(404), url }, { ...response(200, 'public', reported), url },
      { ...response(200, 'no-store', { ...reported, key }), url },
      { ...response(200, 'no-store', { ...reported, attemptId: key }), url },
      { ...response(200, 'no-store', { ...reported, recordedAt: '2026-02-31T09:00:00Z' }), url },
    ]) {
      fetchImpl.mockResolvedValueOnce(result as Response);
      await expect(receipt()).rejects.toBeDefined();
      expect(assignments.failureStatus(load, selected)).toBe('unknown');
    }
    expect(fetchImpl.mock.calls.slice(2).every(([path]) => path === url)).toBe(true);
  });

  it('keeps single-parcel confirmation only for a positive non-COD result', async () => {
    const { panel, status, fetchImpl, releases } = setup();
    fetchImpl.mockResolvedValueOnce(status({ ...mode, mode: 'NON_COD' }));
    const ui = await render(panel);
    expect(await ui.findByText('Xác nhận đã giao kiện')).toBeOnTheScreen();
    expect(releases.detail).not.toHaveBeenCalled();
    expect(ui.queryByLabelText(field)).toBeNull();
  });

  it.each([200, 403])('rechecks the next parcel through the assignment screen before showing its photo controls (%i)', async code => {
    const { assignments, service, status, reads, releases, fetchImpl, amount, origin } = setup();
    const sites = [{ id: siteId, code: 'DEST', name: 'Destination', type: 'STATION' as const, version: 1 }];
    jest.spyOn(assignments, 'list').mockResolvedValue({
      items: [{ ...load.assignment, parcelCount: items.length }], nextAfter: null,
    });
    jest.spyOn(assignments, 'detail').mockResolvedValue(load);
    const missing = { ...details[1], acceptedPodId: null };
    reads.mockImplementation(async (_load, item) => item.parcelId === binding.parcelId ? details[0] : missing);
    const waiting = { ...detail, attemptId: null, attemptVersion: null };
    const nextUrl = origin + modePath.replace(binding.parcelId, missing.parcelId);
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount(waiting))
      .mockResolvedValueOnce({ ...status({ ...mode, parcelId: missing.parcelId }, code), url: nextUrl } as Response);
    if (code === 200) fetchImpl.mockResolvedValueOnce(amount(waiting));
    const ui = await render(<CourierDeliveryAssignmentsPanel accountId={courierId} securityVersion={1}
      service={assignments} sites={sites} refreshSequence={0} completionService={service}
      releaseService={{ ...releases, pending: async () => null } as unknown as CourierDeliveryReleaseService} />);
    await fireEvent.press(await ui.findByText('Xem danh sách kiện'));
    await fireEvent.press(await ui.findByText('Xem chi tiết kiện 1'));
    await fireEvent.press(await ui.findByText('Mở kiện tiếp theo cần ảnh'));
    if (code === 200) {
      await ui.findByText('Mở camera chụp ảnh POD');
      expect(ui.getByText('label-1')).toBeOnTheScreen();
      expect(ui.getByText('Đã nhận ảnh của 1/2 kiện')).toBeOnTheScreen();
      expect(ui.queryByText('Mở kiện tiếp theo cần ảnh')).toBeNull();
      expect(reads).toHaveBeenLastCalledWith(load, items[1].binding);
    } else {
      await ui.findByText(/không còn quyền thực hiện/);
      expect(ui.queryByText('Mở camera chụp ảnh POD')).toBeNull();
      expect(ui.queryByText('125.000 VND')).toBeNull();
      expect(reads).toHaveBeenCalledTimes(3);
    }
    expect(ui.queryByText('label-0')).toBeNull();
    expect(ui.queryByLabelText(field)).toBeNull();
    expect(fetchImpl.mock.calls[2][0]).toBe(nextUrl);
    expect(fetchImpl.mock.calls.every(([, init]) => init.method === 'GET')).toBe(true);
  });

  it('uses the latest selected POD and opens only the next missing parcel from this shipment', async () => {
    const { panel, status, fetchImpl, amount, reads } = setup();
    const open = jest.fn();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount({ ...detail, attemptId: null, attemptVersion: null }));
    // The selected parcel acquires an accepted POD between the group read and the panel read.
    reads.mockResolvedValueOnce({ ...details[0], acceptedPodId: null })
      .mockResolvedValueOnce({ ...details[1], acceptedPodId: null });
    const ui = await render(React.cloneElement(panel, { onOpenParcel: open }));
    const next = await ui.findByRole('button', { name: 'Mở kiện tiếp theo cần ảnh' });
    expect(ui.getByText('Đã nhận ảnh của 1/2 kiện')).toBeOnTheScreen();
    expect(ui.queryByText(/Còn 2 kiện cần ảnh/)).toBeNull();
    expect(ui.queryByLabelText(field)).toBeNull();
    const press = next.props.onClick;
    await fireEvent.press(next);
    await act(() => press());
    expect(open).toHaveBeenCalledTimes(1);
    expect(open).toHaveBeenCalledWith(details[1].parcelId);
    expect(reads.mock.calls.map(([, item]) => item.shipmentId)).toEqual([shipmentId, shipmentId, shipmentId]);
    expect(fetchImpl.mock.calls.every(([, init]) => init.method === 'GET')).toBe(true);
  });

  it('rejects a wrong parcel in the group photo read before giving directions', async () => {
    const { panel, status, fetchImpl, amount, reads } = setup();
    const open = jest.fn();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount({ ...detail, attemptId: null, attemptVersion: null }));
    reads.mockResolvedValueOnce(details[0]).mockResolvedValueOnce({ ...details[1], parcelId: id(15), acceptedPodId: null });
    const ui = await render(React.cloneElement(panel, { onOpenParcel: open }));
    await ui.findByText('Kiểm tra lại đơn');
    expect(ui.queryByText('Mở kiện tiếp theo cần ảnh')).toBeNull();
    expect(ui.queryByText('125.000 VND')).toBeNull();
    expect(open).not.toHaveBeenCalled();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
  });

  it('shows an amount before all PODs and does not offer a single-parcel completion', async () => {
    const { panel, status, fetchImpl, amount, reads } = setup();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount({ ...detail, attemptId: null, attemptVersion: null }));
    reads.mockResolvedValueOnce(details[0]).mockResolvedValueOnce({ ...details[1], acceptedPodId: null });
    const ui = await render(panel);
    expect(await ui.findByText('125.000 VND')).toBeOnTheScreen();
    expect(await ui.findByText('Kiểm tra ảnh của cả đơn')).toBeOnTheScreen();
    expect(ui.queryByText('Xác nhận đã giao kiện')).toBeNull();
    expect(ui.queryByLabelText(field)).toBeNull();
  });

  it('does not start a collection read or expose a due amount while mounted in the background', async () => {
    AppState.currentState = 'background';
    const { panel, fetchImpl } = setup();
    const ui = await render(panel);
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(ui.queryByLabelText(field)).toBeNull();
    expect(ui.getByText(/Kiểm tra lại đơn sau khi trở về/)).toBeOnTheScreen();
  });

  async function readyToConfirm() {
    const listeners = jest.mocked(AppState.addEventListener);
    listeners.mockClear();
    const fixture = setup();
    const { panel, status, fetchImpl, amount } = fixture;
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount());
    const ui = await render(panel);
    await ui.findByLabelText(field);
    await fill(ui);
    await fireEvent.press(ui.getByText(button));
    const press = ui.getByRole('button', { name: confirm }).props.onClick;
    const event = (type: 'blur' | 'focus' | 'change') => listeners.mock.calls.find(([name]) => name === type)![1];
    return { ...fixture, ui, press, event };
  }

  it('retires a queued COD submit immediately on return to the parcel list', async () => {
    const { ui, press, fetchImpl, status, amount, origin, panel } = await readyToConfirm();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount());
    const back = ui.getByRole('button', { name: 'Quay lại danh sách kiện' }).props.onClick;
    await act(async () => { back(); press(); });
    expect(panel.props.onClose).toHaveBeenCalledTimes(1);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(await courierCodJournal.pending({ origin, courierId, siteId })).toEqual([]);
  });

  it('keeps one receipt visible when a return press arrives after the COD submit', async () => {
    const { ui, press, fetchImpl, status, amount, response, collect, panel } = await readyToConfirm();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce({ ...response(), url: collect } as Response);
    const back = ui.getByRole('button', { name: 'Quay lại danh sách kiện' }).props.onClick;
    await act(async () => { press(); back(); });
    expect(panel.props.onClose).not.toHaveBeenCalled();
    expect(await ui.findByText(/Đã khớp biên nhận thu hộ cho cả đơn/)).toBeOnTheScreen();
    expect(fetchImpl.mock.calls.filter(([url]) => url === collect)).toHaveLength(1);
    await fireEvent.press(ui.getByText('Quay lại danh sách kiện'));
    expect(panel.props.onClose).toHaveBeenCalledTimes(1);
  });

  it('retires the final cash action on blur even when Android remains active', async () => {
    const { ui, press, event, fetchImpl } = await readyToConfirm();
    await act(() => { event('blur')('active'); press(); });
    expect(ui.queryByText('125.000 VND')).toBeNull();
    expect(ui.queryByText(confirm)).toBeNull();
    await fireEvent.press(ui.getByText('Kiểm tra lại đơn'));
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    await act(() => { event('focus')('active'); press(); });
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('cannot use an earlier final press after reopening the same amount and evidence', async () => {
    const { ui, press, status, amount, fetchImpl } = await readyToConfirm();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount());
    await fireEvent.press(ui.getByText('Kiểm tra lại số tiền'));
    await ui.findByLabelText(field);
    await fill(ui);
    await fireEvent.press(ui.getByText(button));
    await act(() => { press(); });
    expect(ui.getByText(confirm)).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenCalledTimes(4);
  });

  it('does not reserve or send cash when focus is lost during the final amount check', async () => {
    const { ui, event, fetchImpl, status, amount, origin } = await readyToConfirm();
    fetchImpl.mockResolvedValueOnce(status()).mockImplementationOnce(async () => {
      event('blur')('active');
      return amount();
    });
    await fireEvent.press(ui.getByText(confirm));
    await ui.findByText(/Kiểm tra lại đơn sau khi trở về/);
    expect(await courierCodJournal.pending({ origin, courierId, siteId })).toEqual([]);
    expect(fetchImpl.mock.calls.map(([, init]) => init.method)).toEqual(['GET', 'GET', 'GET', 'GET']);
  });

  it('stops before reading the amount when the mode response arrives behind the notification shade', async () => {
    const { ui, event, fetchImpl, status, origin } = await readyToConfirm();
    fetchImpl.mockImplementationOnce(async () => {
      event('blur')('active');
      return status();
    });
    await fireEvent.press(ui.getByText(confirm));
    await ui.findByText(/Kiểm tra lại đơn sau khi trở về/);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    expect(await courierCodJournal.pending({ origin, courierId, siteId })).toEqual([]);
  });

  it('keeps the durable envelope and only looks up its receipt if interrupted during reservation', async () => {
    const { ui, event, fetchImpl, status, amount, origin, collect } = await readyToConfirm();
    const owner = { origin, courierId, siteId };
    const reserve = courierCodJournal.reserve;
    const intercept = jest.spyOn(courierCodJournal, 'reserve').mockImplementationOnce(async (partition, request) => {
      await reserve(partition, request);
      event('blur')('active');
    });
    try {
      fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount());
      await fireEvent.press(ui.getByText(confirm));
      await ui.findByText(/Không thu lại tiền/);
      const original = intercept.mock.calls[0][1];
      expect(await courierCodJournal.find(owner, shipmentId)).toEqual(original);
      expect(fetchImpl.mock.calls.filter(([url]) => url === collect)).toHaveLength(0);
      const restored = mobileCod(courierCodJournal);
      restored.fetchImpl.mockResolvedValueOnce(restored.response(404));
      await expect(restored.service.recoverStoredCod(owner, shipmentId)).rejects.toMatchObject({ status: 404 });
      expect(restored.fetchImpl).toHaveBeenCalledTimes(1);
      expect(restored.fetchImpl.mock.calls[0][0]).toBe(collect + '/receipt');
      expect(restored.fetchImpl.mock.calls[0][1].body).toEqual(original.body);
      expect(await courierCodJournal.find(owner, shipmentId)).toEqual(original);
    } finally { intercept.mockRestore(); }
  });

  it('preserves the exact original on lost POST during blur without automatically retrying on focus', async () => {
    const { ui, event, fetchImpl, status, amount, origin, collect } = await readyToConfirm();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount()).mockImplementationOnce(async () => {
      event('blur')('active');
      throw new Error('lost');
    });
    await fireEvent.press(ui.getByText(confirm));
    await ui.findByText(/Không thu lại tiền/);
    await act(() => { event('focus')('active'); });
    const saved = await courierCodJournal.find({ origin, siteId, courierId }, shipmentId);
    expect(saved?.body).toEqual(fetchImpl.mock.calls[4][1].body);
    expect(fetchImpl.mock.calls.filter(([url]) => url === collect)).toHaveLength(1);
    expect(fetchImpl).toHaveBeenCalledTimes(5);
    expect(ui.queryByText(confirm)).toBeNull();
  });

  it('keeps a late verified receipt on the same mounted screen when interrupted after POST', async () => {
    const { ui, event, fetchImpl, status, amount, response, collect, origin } = await readyToConfirm();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount()).mockImplementationOnce(async () => {
      event('change')('background');
      return { ...response(), url: collect } as Response;
    });
    await fireEvent.press(ui.getByText(confirm));
    await act(() => { event('change')('active'); });
    await ui.findByText(/Đã khớp biên nhận thu hộ cho cả đơn/);
    expect(ui.queryByText(id(30))).toBeNull();
    expect(ui.queryByText(/Giờ thu/)).toBeNull();
    expect(ui.queryByText(/Chưa xác minh được kết quả/)).toBeNull();
    expect(await courierCodJournal.pending({ origin, courierId, siteId })).toEqual([]);
    expect(fetchImpl.mock.calls.filter(([url]) => url === collect)).toHaveLength(1);
  });

  it('shows the matched collection reference only until Android loses focus', async () => {
    const { ui, event, fetchImpl, status, amount, response, collect } = await readyToConfirm();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce({ ...response(), url: collect } as Response);
    expect(ui.queryByText(id(30))).toBeNull();
    await fireEvent.press(ui.getByText(confirm));
    await ui.findByText(/Đã khớp biên nhận/);
    expect(ui.getByText(id(30))).toBeOnTheScreen();
    expect(ui.getByText(/Giờ thu.*19:02.*Việt Nam/)).toBeOnTheScreen();
    await act(() => { event('blur')('active'); event('focus')('active'); });
    expect(ui.queryByText(id(30))).toBeNull();
    expect(ui.queryByText(/Giờ thu/)).toBeNull();
    expect(ui.getByText(/Đã khớp biên nhận/)).toBeOnTheScreen();
    expect(fetchImpl.mock.calls.filter(([url]) => url === collect)).toHaveLength(1);
  });

  it('does not turn a matched receipt into uncertainty on background and resume', async () => {
    const listeners = jest.mocked(AppState.addEventListener);
    listeners.mockClear();
    const { panel, status, fetchImpl, response, amount, collect } = setup();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce({ ...response(), url: collect } as Response);
    const ui = await render(panel);
    await ui.findByLabelText(field);
    await fill(ui);
    await fireEvent.press(ui.getByText(button));
    await fireEvent.press(ui.getByText(confirm));
    await ui.findByText(/Đã khớp biên nhận/);
    const change = listeners.mock.calls.find(([type]) => type === 'change')![1];
    await act(() => { change('background'); change('active'); });
    expect(ui.getByText(/Đã khớp biên nhận/)).toBeOnTheScreen();
    expect(ui.queryByText(id(30))).toBeNull();
    expect(ui.queryByText(/Giờ thu/)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(5);
  });

  it('confirms the entire shipment once after rechecking mode, amount and both accepted PODs', async () => {
    const { panel, status, fetchImpl, response, amount, get, collect, reads, origin } = setup();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce({ ...response(), url: collect } as Response);
    const ui = await render(panel);
    await ui.findByLabelText(field);
    expect(reads.mock.calls.map(([, item]) => item.shipmentId)).toEqual([shipmentId, shipmentId]);
    await fill(ui);
    await fireEvent.press(ui.getByText(button));
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    await fireEvent.press(ui.getByText(confirm));
    expect(await ui.findByText(/Đã khớp biên nhận thu hộ cho cả đơn/)).toBeOnTheScreen();
    expect(fetchImpl.mock.calls.map(([url]) => url)).toEqual([origin + modePath, get, origin + modePath, get, collect]);
    expect(JSON.parse(String(fetchImpl.mock.calls[4][1].body)).pods).toHaveLength(2);
    expect(await courierCodJournal.pending({ origin, courierId, siteId })).toEqual([]);
  });

  it('keeps the durable original and shows an uncertain outcome only after a lost cash response', async () => {
    const { panel, status, fetchImpl, amount, origin, collect } = setup();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce(status()).mockResolvedValueOnce(amount()).mockRejectedValueOnce(new Error('lost'));
    const ui = await render(panel);
    await ui.findByLabelText(field);
    await fill(ui);
    await fireEvent.press(ui.getByText(button));
    await fireEvent.press(ui.getByText(confirm));
    expect(await ui.findByText(/Chưa xác minh được kết quả/)).toBeOnTheScreen();
    expect(ui.queryByText(confirm)).toBeNull();
    expect(fetchImpl.mock.calls.filter(([url]) => url === collect)).toHaveLength(1);
    const saved = await courierCodJournal.find({ origin, siteId, courierId }, shipmentId);
    expect(saved?.body).toEqual(fetchImpl.mock.calls[4][1].body);
  });

  it('never posts cash when the current mode changes after review', async () => {
    const { panel, status, fetchImpl, amount } = setup();
    fetchImpl.mockResolvedValueOnce(status()).mockResolvedValueOnce(amount())
      .mockResolvedValueOnce(status({ ...mode, mode: 'NON_COD' }));
    const ui = await render(panel);
    await ui.findByLabelText(field);
    await fill(ui);
    await fireEvent.press(ui.getByText(button));
    await fireEvent.press(ui.getByText(confirm));
    expect(await ui.findByText(/Chưa gửi lệnh thu/)).toBeOnTheScreen();
    expect(fetchImpl.mock.calls.every(([, init]) => init.method === 'GET')).toBe(true);
  });
});

describe('online collection with device-bound receipt recovery', () => {
  const owner = { courierId, siteId, origin: 'https://courier.example.test' };
  const dump = () => JSON.stringify(mockDb.prepare('SELECT * FROM originals').all());
  afterEach(() => { mockDb.exec('DROP TABLE IF EXISTS originals'); mockKeys.clear(); });
  afterAll(() => mockDb.close());

  it('keeps the encrypted original after a collection response without a URL, including across restart', async () => {
    const before = mobileCod(courierCodJournal);
    const original = before.lookup.original.request;
    const unbound = Object.assign(before.response(), { url: '' });
    before.fetchImpl.mockResolvedValueOnce(before.amount()).mockResolvedValueOnce(unbound);
    await expect(before.service.collectCod(before.lookup, before.query)).rejects.toMatchObject({ status: 502 });
    expect(unbound.json).not.toHaveBeenCalled();
    expect(before.fetchImpl.mock.calls.map(([path]) => path)).toEqual([before.get, before.collect]);
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(original);
    before.service.dispose();

    const next = mobileCod(courierCodJournal);
    await expect(next.service.collectCod(next.lookup, next.query)).rejects.toThrow('COD_RECEIPT_REQUIRED');
    expect(next.fetchImpl).not.toHaveBeenCalled();
    await expect(next.service.recoverStoredCod(owner)).resolves.toMatchObject({ state: 'MATCHED' });
    expect(next.fetchImpl).toHaveBeenCalledTimes(1);
    expect(next.fetchImpl).toHaveBeenCalledWith(next.url, expect.objectContaining({
      method: 'POST', body: original.body, headers: expect.objectContaining(original.headers),
    }));
    expect(await courierCodJournal.find(owner, shipmentId)).toBeNull();
  });

  it.each([200, 401, 404, 503])('preserves the original on receipt status %i without a URL', async status => {
    const { service, fetchImpl, lookup, response, url } = mobileCod(courierCodJournal);
    const original = lookup.original.request;
    await courierCodJournal.reserve(owner, original);
    const unbound = Object.assign(response(status), { url: '' });
    fetchImpl.mockResolvedValueOnce(unbound);
    await expect(service.recoverStoredCod(owner)).rejects.toMatchObject({ status: 502, code: 'INVALID_RESPONSE' });
    expect(unbound.json).not.toHaveBeenCalled();
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(original);
    expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([url]);
  });

  it('commits the encrypted original before POST, then reads only that receipt after restart', async () => {
    const before = mobileCod(courierCodJournal);
    const original = before.lookup.original.request;
    before.fetchImpl.mockResolvedValueOnce(before.amount()).mockImplementationOnce(async () => {
      expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(original);
      throw new Error('lost');
    });
    await expect(before.service.collectCod(before.lookup, before.query)).rejects.toThrow('SOURCE_UNAVAILABLE');
    expect(before.fetchImpl.mock.calls.map(([path]) => path)).toEqual([before.get, before.collect]);
    for (const text of [key, courierId, siteId, shipmentId, original.body, 'native', '125000', owner.origin])
      expect(dump()).not.toContain(text);
    before.service.dispose();
    const next = mobileCod(courierCodJournal);
    await expect(next.service.collectCod(next.lookup, next.query)).rejects.toThrow('COD_RECEIPT_REQUIRED');
    expect(next.fetchImpl).not.toHaveBeenCalled();
    next.fetchImpl.mockResolvedValueOnce(next.response(404));
    await expect(next.service.recoverStoredCod(owner, shipmentId)).rejects.toMatchObject({ status: 404 });
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(original);
    // After restart the released assignment may no longer be listed.
    await expect(next.service.recoverStoredCod(owner)).resolves.toMatchObject({ state: 'MATCHED' });
    for (const [path, init] of next.fetchImpl.mock.calls) {
      expect(path).toBe(next.url);
      expect(init.body).toBe(original.body);
      expect(init.headers).toMatchObject(original.headers);
    }
    expect(await courierCodJournal.find(owner, shipmentId)).toBeNull();
  });

  it('offers explicit receipt-only checks after restart without an open assignment', async () => {
    const { service, lookup, fetchImpl, snapshot, url } = mobileCod(courierCodJournal);
    jest.spyOn(service, 'list').mockResolvedValue({ items: [], nextAfter: null });
    await courierCodJournal.reserve(owner, lookup.original.request);
    const ui = await render(<CourierDeliveryAssignmentsPanel accountId={courierId} securityVersion={1}
      sites={snapshot.sites} service={service} refreshSequence={0} />);
    const button = await ui.findByRole('button', { name: 'Đối chiếu biên nhận tại Destination' });
    expect(ui.getByText('Chưa có nhiệm vụ được giao.')).toBeTruthy();
    expect(ui.queryByTestId('courier-cod-recovered')).toBeNull();
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(JSON.stringify(ui.toJSON())).not.toContain(shipmentId);
    expect(JSON.stringify(ui.toJSON())).not.toContain('125000');
    await fireEvent.press(button);
    expect(await ui.findByText('Đã khớp 1 biên nhận thu hộ. Không thu lại tiền.')).toBeTruthy();
    const recovered = within(ui.getByTestId('courier-cod-recovered'));
    expect(recovered.getByText('Đã khớp 1 biên nhận thu hộ. Không thu lại tiền.')).toBeOnTheScreen();
    expect(recovered.getByText(id(30))).toBeOnTheScreen();
    expect(recovered.getByText(/Giờ thu.*19:02.*Việt Nam/)).toBeOnTheScreen();
    expect(JSON.stringify(ui.toJSON())).not.toContain(shipmentId);
    expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([url]);
    expect(await courierCodJournal.pending(owner)).toEqual([]);
    await ui.rerender(<CourierDeliveryAssignmentsPanel accountId={id(44)} securityVersion={2}
      sites={[]} service={service} refreshSequence={0} />);
    expect(ui.queryByText(/biên nhận thu hộ/)).toBeNull();
    expect(ui.queryByTestId('courier-cod-recovered')).toBeNull();
    expect(ui.queryByText(id(30))).toBeNull();
    expect(ui.queryByText(/Giờ thu/)).toBeNull();
  });

  it.each(['ready', 'checking', 'matched'])('retires COD recovery on a transient Station loss while %s', async phase => {
    const { service, lookup, fetchImpl, snapshot, publish, response } = mobileCod(courierCodJournal);
    jest.spyOn(service, 'list').mockResolvedValue({ items: [], nextAfter: null });
    await courierCodJournal.reserve(owner, lookup.original.request);
    const sites = snapshot.sites;
    const ui = await render(<CourierDeliveryAssignmentsPanel accountId={courierId} securityVersion={1}
      sites={sites} service={service} refreshSequence={0} />);
    const action = { name: 'Đối chiếu biên nhận tại Destination' };
    const button = await ui.findByRole('button', action);
    const retired = button.props.onClick;
    let finish!: (receipt: Response) => void;
    const late = new Promise<Response>(resolve => { finish = resolve; });
    if (phase === 'checking') fetchImpl.mockImplementationOnce(() => late);
    if (phase !== 'ready') {
      await fireEvent.press(button);
      await ui.findByText(phase === 'matched' ? /Đã khớp 1 biên nhận/ : /Đang đối chiếu biên nhận/);
    }
    await act(() => {
      snapshot.sites = [];
      publish();
      snapshot.sites = sites;
      publish();
    });
    expect(ui.queryByText(/Thu hộ · Destination/)).toBeNull();
    expect(ui.queryByRole('button', action)).toBeNull();
    await act(async () => { finish(response()); await late; retired(); });
    expect(ui.queryByText(/Đã khớp 1 biên nhận/)).toBeNull();
    expect(ui.queryByText(id(30))).toBeNull();
    expect(ui.queryByText(/Giờ thu/)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(phase === 'ready' ? 0 : 1);
    expect(await courierCodJournal.pending(owner)).toHaveLength(phase === 'matched' ? 0 : 1);
    await fireEvent.press(ui.getByText('Tải lại nhiệm vụ giao hàng'));
    if (phase !== 'matched') expect(await ui.findByRole('button', action)).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenCalledTimes(phase === 'ready' ? 0 : 1);
  });

  async function pendingStation(two = false) {
    const listeners = jest.mocked(AppState.addEventListener);
    listeners.mockClear();
    const fixture = mobileCod(courierCodJournal);
    const { service, lookup, snapshot } = fixture;
    await courierCodJournal.reserve(owner, lookup.original.request);
    if (two) await courierCodJournal.reserve(owner, { ...wire().submit(id(71)).request, shipmentId: id(72) });
    const ui = await render(<CourierCodRecovery courierId={courierId} station={snapshot.sites[0]} service={service} />);
    const action = { name: 'Đối chiếu biên nhận tại Destination' };
    const previous = (await ui.findByRole('button', action)).props.onClick;
    const event = (type: 'blur' | 'focus' | 'change') => listeners.mock.calls.find(([name]) => name === type)?.[1];
    return { ...fixture, event, ui, previous, action };
  }

  it('hides a recovered collection on blur and does not look it up again', async () => {
    const { ui, event, fetchImpl, action, url } = await pendingStation();
    await fireEvent.press(ui.getByRole('button', action));
    await ui.findByText(/Đã khớp 1 biên nhận/);
    expect(ui.getByText(id(30))).toBeOnTheScreen();
    await act(() => { event('blur')!('active'); event('focus')!('active'); });
    expect(ui.queryByText(id(30))).toBeNull();
    expect(ui.queryByText(/Giờ thu/)).toBeNull();
    expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([url]);
  });

  it('retires a receipt button across an active-background-active cycle', async () => {
    const { previous, event, ui, fetchImpl, action } = await pendingStation();
    await act(() => { event('change')!('background'); event('change')!('active'); });
    await ui.findByRole('button', action);
    await act(() => previous());
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(await courierCodJournal.pending(owner)).toHaveLength(1);
    await fireEvent.press(ui.getByRole('button', action));
    expect(fetchImpl).toHaveBeenCalledTimes(1);
  });

  it('requires focus as well as foreground before a Station receipt check', async () => {
    const { previous, event, ui, fetchImpl, action } = await pendingStation();
    await act(() => { event('blur')?.('active'); event('change')!('active'); });
    expect(ui.queryByText(/lệnh chưa rõ kết quả/)).toBeNull();
    await act(() => { event('focus')?.('active'); });
    await ui.findByRole('button', action);
    await act(() => previous());
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(await courierCodJournal.pending(owner)).toHaveLength(1);
  });

  it('stops a receipt batch at Android blur and never resumes the second lookup on focus', async () => {
    const { event, ui, fetchImpl, action, response } = await pendingStation(true);
    fetchImpl.mockImplementationOnce(async () => { event('blur')?.('active'); return response(); });
    await fireEvent.press(ui.getByRole('button', action));
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(ui.queryByText(/biên nhận/)).toBeNull();
    await act(() => { event('focus')?.('active'); });
    expect(await ui.findByText(/Còn 1 lệnh chưa rõ kết quả/)).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect((await courierCodJournal.pending(owner))[0].shipmentId).toBe(id(72));
  });

  it('reopens the local list after a late match without offering a duplicate lookup', async () => {
    const { event, ui, fetchImpl, action, response } = await pendingStation(true);
    let finish!: (receipt: Response) => void;
    const late = new Promise<Response>(resolve => { finish = resolve; });
    fetchImpl.mockImplementationOnce(() => late);
    await fireEvent.press(ui.getByRole('button', action));
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    await act(() => { event('blur')!('active'); event('focus')!('active'); });
    expect(ui.queryByRole('button', action)).toBeNull();
    await act(async () => { finish(response()); await late; });
    expect(await ui.findByText(/Còn 1 lệnh chưa rõ kết quả/)).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.pending(owner)).toHaveLength(1);
  });

  it('keeps an unknown command and reloads local state without a second network request', async () => {
    const { service, lookup, fetchImpl, snapshot, response } = mobileCod(courierCodJournal);
    await courierCodJournal.reserve(owner, lookup.original.request);
    fetchImpl.mockResolvedValueOnce(response(404));
    const ui = await render(<CourierCodRecovery courierId={courierId} station={snapshot.sites[0]} service={service} />);
    await fireEvent.press(await ui.findByText('Đối chiếu biên nhận'));
    expect(await ui.findByText(/Chưa xác minh được biên nhận/)).toBeOnTheScreen();
    await fireEvent.press(ui.getByText('Đọc lại lệnh còn chờ'));
    expect(await ui.findByText('Đối chiếu biên nhận')).toBeTruthy();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(lookup.original.request);
  });

  it.each(['assignment', 'version', 'amount', 'pod'])('refuses a replaced COD envelope with the same key and changed %s', async field => {
    const { service, lookup, fetchImpl } = mobileCod(courierCodJournal);
    const saved = lookup.original.request;
    await courierCodJournal.reserve(owner, saved);
    const pending = await service.pendingCod(courierId, siteId);
    const changed = JSON.parse(saved.body);
    if (field === 'amount') changed.receivedVnd++;
    if (field === 'pod') changed.pods[0].podId = id(93);
    const replacement: typeof saved = { ...saved, body: JSON.stringify(changed),
      assignmentId: field === 'assignment' ? id(94) : saved.assignmentId,
      headers: { ...saved.headers, 'If-Match': field === 'version' ? '"98"' : saved.headers['If-Match'] } };
    await courierCodJournal.clearMatched(owner, saved);
    await courierCodJournal.reserve(owner, replacement);
    await expect(pending.check(() => true)).rejects.toThrow('COD_RECEIPT_REQUIRED');
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(replacement);
  });

  it.each(['unchanged', 'same-key', 'new-key'])('binds receipt lookup across token rotation (%s)', async change => {
    const { lookup, fetchImpl, response, snapshot, url } = mobileCod(courierCodJournal);
    const saved = lookup.original.request;
    await courierCodJournal.reserve(owner, saved);
    const replacement: typeof saved = change === 'new-key' ? wire().submit(id(71)).request
      : { ...saved, headers: { ...saved.headers, 'If-Match': '"98"' } };
    const api = createCourierNativeApiClient({ baseUrl: owner.origin, fetchImpl: fetchImpl as typeof fetch });
    const service = new CourierDeliveryAssignmentService(api, {
      getSnapshot: () => snapshot, subscribe: () => () => {},
      runAuthenticated: async <T,>(request: (token: string) => Promise<T>) => {
        try { return await request('expired'); }
        catch (error) {
          if ((error as { status: number }).status !== 401) throw error;
          if (change !== 'unchanged') {
            await courierCodJournal.clearMatched(owner, saved);
            await courierCodJournal.reserve(owner, replacement);
          }
          return request('refreshed');
        }
      },
    }, courierCodJournal);
    fetchImpl.mockResolvedValueOnce(response(401));
    const result = service.recoverStoredCod(owner, shipmentId);
    if (change === 'unchanged') {
      await expect(result).resolves.toMatchObject({ state: 'MATCHED' });
      expect(await courierCodJournal.find(owner, shipmentId)).toBeNull();
    } else {
      await expect(result).resolves.toEqual({ state: 'UNVERIFIED' });
      expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(replacement);
    }
    expect(fetchImpl).toHaveBeenCalledTimes(change === 'unchanged' ? 2 : 1);
    for (const [path, init] of fetchImpl.mock.calls) {
      expect(path).toBe(url);
      expect(init.body).toBe(saved.body);
      expect(init.headers).toMatchObject(saved.headers);
    }
  });

  it('does not create a key to inspect a clean Station and never looks up a replacement key', async () => {
    const { service, lookup, fetchImpl } = mobileCod(courierCodJournal);
    expect((await service.pendingCod(courierId, siteId)).count).toBe(0);
    expect(mockKeys.size).toBe(0);
    await courierCodJournal.reserve(owner, lookup.original.request);
    const previous = await service.pendingCod(courierId, siteId);
    await courierCodJournal.clearMatched(owner, lookup.original.request);
    const replacement = wire().submit(id(71)).request;
    await courierCodJournal.reserve(owner, replacement);
    await expect(previous.check(() => true)).rejects.toThrow('COD_RECEIPT_REQUIRED');
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(replacement);
  });

  it.each([404, 503, 403, 401, 409])('pauses unknown receipts and never skips a denial or conflict (%i)', async status => {
    const { service, lookup, fetchImpl, response, snapshot, url } = mobileCod(courierCodJournal);
    const first = { ...wire().submit(id(71)).request, shipmentId: id(72) };
    await courierCodJournal.reserve(owner, first);
    await courierCodJournal.reserve(owner, lookup.original.request);
    const firstUrl = url.replace(shipmentId, first.shipmentId);
    fetchImpl.mockResolvedValueOnce({ ...response(status), url: firstUrl } as Response);
    const ui = await render(<CourierCodRecovery courierId={courierId} station={snapshot.sites[0]} service={service} />);
    await fireEvent.press(await ui.findByText('Đối chiếu biên nhận'));
    expect(ui.queryByText(/Mã khoản thu|Giờ thu/)).toBeNull();
    if (status === 404 || status === 503) {
      const next = await ui.findByRole('button', { name: 'Đối chiếu 1 lệnh còn lại tại Destination' });
      expect(ui.getByText(/1 lệnh chưa xác minh/)).toBeOnTheScreen();
      expect(ui.queryByText(/Chưa tìm thấy biên nhận/)).toBeNull();
      expect(fetchImpl).toHaveBeenCalledTimes(1);
      expect(await courierCodJournal.pending(owner)).toHaveLength(2);
      const previous = next.props.onClick;
      await fireEvent.press(next);
      expect(await ui.findByText(/Đã khớp 1 biên nhận. Còn 1 lệnh/)).toBeOnTheScreen();
      expect(ui.getAllByText('Mã khoản thu')).toHaveLength(1);
      expect(ui.getByText(id(30))).toBeOnTheScreen();
      expect(JSON.stringify(ui.toJSON())).not.toContain(first.shipmentId);
      await act(() => previous());
      expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([firstUrl, url]);
      expect(fetchImpl.mock.calls[1][1].body).toEqual(lookup.original.request.body);
      expect(await courierCodJournal.find(owner, shipmentId)).toBeNull();
    } else {
      await ui.findByText('Đọc lại lệnh còn chờ');
      if (status === 403) expect(ui.getByText(/không còn quyền tra/)).toBeOnTheScreen();
      expect(ui.queryByText(/Đối chiếu 1 lệnh còn lại/)).toBeNull();
      expect(fetchImpl).toHaveBeenCalledTimes(1);
      expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(lookup.original.request);
    }
    expect(await courierCodJournal.find(owner, first.shipmentId)).toStrictEqual(first);
  });

  it('does not offer continuation on a transport failure with no server response', async () => {
    const { ui, fetchImpl, action } = await pendingStation(true);
    fetchImpl.mockRejectedValueOnce(new Error('offline'));
    await fireEvent.press(ui.getByRole('button', action));
    await ui.findByText('Đọc lại lệnh còn chờ');
    expect(ui.queryByText(/Đối chiếu 1 lệnh còn lại/)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.pending(owner)).toHaveLength(2);
  });

  it('requires uninterrupted Station authority to continue a paused check', async () => {
    const { ui, fetchImpl, action, snapshot, publish, response } = await pendingStation(true);
    fetchImpl.mockResolvedValueOnce(response(503));
    await fireEvent.press(ui.getByRole('button', action));
    const next = await ui.findByText('Đối chiếu 1 lệnh còn lại');
    const sites = snapshot.sites;
    snapshot.sites = [];
    publish();
    snapshot.sites = sites;
    publish();
    await fireEvent.press(next);
    await ui.findByText(/không còn quyền tra/);
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.pending(owner)).toHaveLength(2);
  });

  it('keeps separate counts across consecutive pauses and never includes a later reservation', async () => {
    const { service, lookup, fetchImpl, response, snapshot, url } = mobileCod(courierCodJournal);
    const first = { ...wire().submit(id(71)).request, shipmentId: id(72) };
    const second = { ...wire().submit(id(73)).request, shipmentId: id(74) };
    const later = { ...wire().submit(id(75)).request, shipmentId: id(76) };
    for (const row of [first, second, lookup.original.request]) await courierCodJournal.reserve(owner, row);
    const firstUrl = url.replace(shipmentId, first.shipmentId);
    const secondUrl = url.replace(shipmentId, second.shipmentId);
    fetchImpl.mockResolvedValueOnce({ ...response(503), url: firstUrl } as Response);
    fetchImpl.mockResolvedValueOnce({ ...response(404), url: secondUrl } as Response);
    const ui = await render(<CourierCodRecovery courierId={courierId} station={snapshot.sites[0]} service={service} />);
    await fireEvent.press(await ui.findByText('Đối chiếu biên nhận'));
    await courierCodJournal.reserve(owner, later);
    await fireEvent.press(await ui.findByText('Đối chiếu 2 lệnh còn lại'));
    await ui.findByText(/2 lệnh chưa xác minh/);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    await fireEvent.press(await ui.findByText('Đối chiếu 1 lệnh còn lại'));
    await ui.findByText(/Đã khớp 1 biên nhận. Còn 2 lệnh/);
    expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([firstUrl, secondUrl, url]);
    for (const row of [first, second, later]) {
      expect(await courierCodJournal.find(owner, row.shipmentId)).toStrictEqual(row);
    }
    expect(await courierCodJournal.find(owner, shipmentId)).toBeNull();
  });

  it('invalidates a paused receipt action when the app loses focus', async () => {
    const { event, ui, fetchImpl, action, response } = await pendingStation(true);
    fetchImpl.mockResolvedValueOnce(response(503));
    await fireEvent.press(ui.getByRole('button', action));
    const next = (await ui.findByRole('button', { name: /Đối chiếu 1 lệnh còn lại/ })).props.onClick;
    await act(() => { event('blur')!('active'); event('focus')!('active'); });
    await ui.findByRole('button', action);
    await act(() => next());
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.pending(owner)).toHaveLength(2);
  });

  it('does not follow a failed lookup into an original replaced after the pause', async () => {
    const { ui, fetchImpl, action, response } = await pendingStation(true);
    fetchImpl.mockResolvedValueOnce(response(503));
    await fireEvent.press(ui.getByRole('button', action));
    const next = await ui.findByText('Đối chiếu 1 lệnh còn lại');
    const original = await courierCodJournal.find(owner, id(72));
    await courierCodJournal.clearMatched(owner, original!);
    const replacement = { ...wire().submit(id(73)).request, shipmentId: id(72) };
    await courierCodJournal.reserve(owner, replacement);
    await fireEvent.press(next);
    await ui.findByText('Đọc lại lệnh còn chờ');
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.find(owner, id(72))).toStrictEqual(replacement);
  });

  it('stops a Station batch after leaving the screen and retains the unverified original', async () => {
    const { service, lookup, fetchImpl, response } = mobileCod(courierCodJournal);
    const second = { ...wire().submit(id(71)).request, shipmentId: id(72) };
    await courierCodJournal.reserve(owner, lookup.original.request);
    await courierCodJournal.reserve(owner, second);
    const pending = await service.pendingCod(courierId, siteId);
    expect(pending.count).toBe(2);
    let active = true;
    fetchImpl.mockImplementationOnce(async () => { active = false; return response(); });
    await pending.check(() => active);
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.find(owner, second.shipmentId)).toStrictEqual(second);
  });

  it('does not choose between two unresolved shipments on behalf of the Courier', async () => {
    const { service, lookup, fetchImpl } = mobileCod(courierCodJournal);
    await courierCodJournal.reserve(owner, lookup.original.request);
    await courierCodJournal.reserve(owner, { ...wire().submit(id(71)).request, shipmentId: id(72) });
    await expect(service.recoverStoredCod(owner)).resolves.toEqual({ state: 'UNVERIFIED' });
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('keeps a mismatched receipt and rechecks the current Station before any lookup', async () => {
    const { service, fetchImpl, response, receipt, lookup, snapshot, publish } = mobileCod(courierCodJournal);
    await courierCodJournal.reserve(owner, lookup.original.request);
    fetchImpl.mockResolvedValueOnce(response(200, 'no-store', { ...receipt, receivedVnd: 9 }));
    await expect(service.recoverStoredCod(owner, shipmentId)).rejects.toThrow('INVALID_RESPONSE');
    snapshot.sites = [];
    publish();
    await expect(service.recoverStoredCod(owner, shipmentId)).rejects.toThrow('COD_CONTEXT_CHANGED');
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(lookup.original.request);
  });

  it('isolates partitions and rejects loss of the key or a change to ciphertext', async () => {
    const original = wire().submit().request;
    await courierCodJournal.reserve(owner, original);
    const secret = new Map(mockKeys);
    for (const changed of [{ courierId: id(33) }, { siteId: id(34) }, { origin: 'https://other.example.test' }])
      expect(await courierCodJournal.find({ ...owner, ...changed }, shipmentId)).toBeNull();
    mockKeys.clear();
    await expect(courierCodJournal.find(owner, shipmentId)).rejects.toThrow('COD_STORAGE_UNAVAILABLE');
    for (const [k, v] of secret) mockKeys.set(k, v);
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(original);
    mockDb.exec("UPDATE originals SET sealed=(CASE substr(sealed,1,1) WHEN 'A' THEN 'B' ELSE 'A' END)||substr(sealed,2)");
    await expect(courierCodJournal.find(owner, shipmentId)).rejects.toThrow('COD_STORAGE_UNAVAILABLE');
  });

  it('allows one durable reservation per shipment and never clears a different key', async () => {
    const first = wire().submit().request, second = wire().submit(id(70)).request;
    const results = await Promise.allSettled([first, second].map(request => courierCodJournal.reserve(owner, request)));
    expect(results.map(r => r.status)).toEqual(['fulfilled', 'rejected']);
    await expect(courierCodJournal.clearMatched(owner, second)).rejects.toThrow('COD_RECEIPT_REQUIRED');
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(first);
  });

  it('does not disclose a match to another session during journal cleanup', async () => {
    const store = { ...courierCodJournal };
    const { service, lookup, query, fetchImpl, amount, snapshot, publish, collect, response } = mobileCod(store);
    store.clearMatched = async (scope, request) => {
      await courierCodJournal.clearMatched(scope, request);
      snapshot.sites = [];
      publish();
    };
    fetchImpl.mockResolvedValueOnce(amount()).mockResolvedValueOnce({ ...response(), url: collect } as Response);
    await expect(service.collectCod(lookup, query)).rejects.toThrow('SESSION_CHANGED');
    expect(await courierCodJournal.find(owner, shipmentId)).toBeNull();
  });

  it('denies the wrong origin before touching storage and refuses collection without the store', async () => {
    const { service, fetchImpl, lookup, query, snapshot } = mobileCod(courierCodJournal);
    await expect(service.recoverStoredCod({ ...owner, origin: 'https://other.example.test' }, shipmentId))
      .rejects.toThrow('COD_CONTEXT_CHANGED');
    const api = createCourierNativeApiClient({ baseUrl: owner.origin, fetchImpl: fetchImpl as typeof fetch });
    const disabled = new CourierDeliveryAssignmentService(api, {
      getSnapshot: () => snapshot, subscribe: () => () => {},
      runAuthenticated: async <T,>(request: (token: string) => Promise<T>) => request('native'),
    });
    await expect(disabled.collectCod(lookup, query)).rejects.toThrow('SOURCE_UNAVAILABLE');
    expect(mockKeys.size).toBe(0);
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('does not treat missing SQLite state with a retained device key as an empty partition', async () => {
    await courierCodJournal.reserve(owner, wire().submit().request);
    mockDb.exec('DELETE FROM originals');
    const { service, lookup, query, fetchImpl } = mobileCod(courierCodJournal);
    await expect(service.collectCod(lookup, query)).rejects.toThrow('COD_STORAGE_UNAVAILABLE');
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(dump()).toBe('[]');
  });

  it('keeps an original if scope changes after the write and before transmission', async () => {
    const store = { ...courierCodJournal };
    const { service, lookup, query, fetchImpl, amount, snapshot, publish, get } = mobileCod(store);
    store.reserve = async (scope, request) => {
      await courierCodJournal.reserve(scope, request);
      snapshot.sites = [];
      publish();
    };
    fetchImpl.mockResolvedValueOnce(amount());
    await expect(service.collectCod(lookup, query)).rejects.toThrow('COD_CONTEXT_CHANGED');
    expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([get]);
    expect(await courierCodJournal.find(owner, shipmentId)).toStrictEqual(lookup.original.request);
  });

  it('requires a fresh online amount, complete evidence and a successful journal write', async () => {
    const { lookup, service, query, amount, detail, fetchImpl, get } = mobileCod(courierCodJournal);
    fetchImpl.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce(amount({ ...detail, expectedVnd: 55 }));
    await expect(service.collectCod(lookup, query)).rejects.toThrow('SOURCE_UNAVAILABLE');
    await expect(service.collectCod(lookup, query)).rejects.toThrow('COD_CONTEXT_CHANGED');
    expect(await courierCodJournal.find(owner, shipmentId)).toBeNull();
    fetchImpl.mockResolvedValueOnce(amount());
    mockDb.exec("CREATE TRIGGER fail_write BEFORE UPDATE ON originals BEGIN SELECT RAISE(ABORT, 'blocked'); END");
    await expect(service.collectCod(lookup, query)).rejects.toThrow('COD_STORAGE_UNAVAILABLE');
    expect(fetchImpl.mock.calls.map(([path]) => path)).toEqual([get, get, get]);
  });
});
