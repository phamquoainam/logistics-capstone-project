import { checkCourierCash, checkCourierCodPending, checkCourierCollectionReceipt,
  prepareCourierCodSubmission, reconcileCourierCod } from '../src/features/delivery/courierCodCollection';

const id = (n: number) => n.toString(16).padStart(8, '0') + '-0000-4000-8000-000000000001';
const shipmentId = id(1), courierId = id(2), siteId = id(3), movementId = id(4), key = id(5);
const reference = { assignmentId: id(6), assignmentVersion: 3 };
const assignment = { id: reference.assignmentId, version: 3 }, attempt = { id: id(7), version: 2 };
const collectedAt = '2026-12-16T12:02:00.000001Z';

function scenario(minorUnits = 125000) {
  const bookedParcelIds = [id(0xffffffff), id(11)];
  const pods = bookedParcelIds.map((parcelId,i) => ({ podId: id(i+20), parcelId, courierId, assignment: { ...assignment }, attempt: { ...attempt } }));
  const parcels = bookedParcelIds.map((parcelId,i) => ({ parcelId, movementId, custodyVersion: 4 + 2*i }));
  const terms = { obligation: { id: id(8), version: 1 }, shipmentId, policyVersion: 'TEST-1',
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
    (s: ReturnType<typeof scenario>) => { s.release.scans.parcelIds.pop(); },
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
