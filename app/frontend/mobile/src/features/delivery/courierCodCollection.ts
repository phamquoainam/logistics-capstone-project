import { deliveryUuid } from './courierDeliveryAssignments';
import { parseCourierReleaseWorkspace, releaseVersion, type CourierReleaseWorkspace } from './courierDeliveryRelease';
import { completionInstant, parseCourierCompletionDetail, type CourierCompletionDetail } from './courierDeliveryCompletion';

// Internal Finance facts only. The server supplies the current attempt and each binding.
// Local validation does not establish authorization, payment or terminal state.
type Reference = Readonly<{ id: string; version: number }>;
type Vnd = Readonly<{ minorUnits: number; currency: 'VND' }>;
type Pod = Readonly<{ parcelId: string; podId: string; attempt: Reference; assignment: Reference; courierId: string }>;
type Released = Readonly<{ parcelId: string; movementId: string; custodyVersion: number }>;
export interface CourierCodFacts {
  terms: { obligation: Reference; shipmentId: string; expected: Vnd; policyVersion: string; bookedParcelIds: readonly string[] };
  delivery: { shipmentId: string; assignment: Reference; siteId: string; courierId: string; parcels: readonly Released[] };
  evidence: { attempt: Reference; pods: readonly Pod[] };
}
type Pending = Pick<CourierCodFacts, 'terms' | 'delivery'> & { method: 'SIMULATED_CASH' };
type Unavailable = 'SOURCE_UNAVAILABLE' | 'INCOMPLETE' | 'OUTSIDE_POLICY_SCOPE';

function requireFact(valid: unknown): asserts valid {
  if (!valid) throw new Error('COD_EVIDENCE_INVALID');
}

function reference(value: Reference) {
  requireFact(deliveryUuid(value.id) && releaseVersion(value.version));
  return Object.freeze({ id: value.id, version: value.version });
}

function same(left: Reference, right: Reference) {
  return left.id === right.id && left.version === right.version;
}

function validPolicy(policy: unknown, expected: unknown): policy is string {
  return typeof expected === 'number' && Number.isSafeInteger(expected) && expected > 0
    && ((policy === 'BUSINESS_COD_CASH_V1' && expected <= 10_000_000)
      || (policy === 'PERSONAL_COD_CASH_V1' && expected <= 5_000_000));
}

function amount(value: Vnd) {
  requireFact(value.currency === 'VND' && Number.isSafeInteger(value.minorUnits)
    && value.minorUnits >= 1 && value.minorUnits <= 10_000_000);
  return value.minorUnits;
}

function byParcel<T extends { parcelId: string }>(rows: readonly T[], count: number) {
  const index = new Map(rows.map(row => [row.parcelId, row]));
  requireFact(rows.length === count && index.size === count);
  return index;
}

// Compare by binding, independent of Java UUID sort order. Pending does not include a POD or an attempt.
function loadBinding({ terms, delivery }: Pick<CourierCodFacts, 'terms' | 'delivery'>) {
  const { shipmentId, policyVersion } = terms;
  const { siteId, courierId } = delivery;
  requireFact(deliveryUuid(shipmentId) && delivery.shipmentId === shipmentId && deliveryUuid(siteId)
    && deliveryUuid(courierId) && validPolicy(policyVersion, terms.expected.minorUnits));
  const obligation = reference(terms.obligation), assignment = reference(delivery.assignment);
  const ids = [...terms.bookedParcelIds].sort();
  requireFact(ids.length && new Set(ids).size === ids.length && ids.every(deliveryUuid));
  const released = byParcel(delivery.parcels, ids.length);
  const movementId = delivery.parcels[0].movementId;
  requireFact(deliveryUuid(movementId));
  const parcels = ids.map(parcelId => {
    const item = released.get(parcelId);
    requireFact(item && item.movementId === movementId && releaseVersion(item.custodyVersion) && item.custodyVersion >= 2);
    return Object.freeze({ parcelId, custodyVersion: item.custodyVersion });
  });
  return Object.freeze({ shipmentId, policyVersion, siteId, courierId, obligation, assignment,
    movementId, parcels: Object.freeze(parcels), expected: amount(terms.expected) });
}

function releasedLoad(pending: Pending, release: CourierReleaseWorkspace, actor: string, shipment: string) {
  const facts = loadBinding(pending);
  requireFact(actor === facts.courierId && shipment === facts.shipmentId && pending.method === 'SIMULATED_CASH');
  // V73 scopes scans to the reading session. The committed movement survives a new login.
  const { load, completed } = parseCourierReleaseWorkspace(release, facts.assignment.id);
  requireFact(load.reference.assignmentVersion === facts.assignment.version && load.siteId === facts.siteId
    && load.courierId === actor && completed?.movementId === facts.movementId);
  // V73 RELEASED increments the pre-release version of each individual item, including mixed loads.
  const selected = new Map(load.items.filter(item => item.binding.shipmentId === shipment)
    .map(item => [item.binding.parcelId, item.custodyVersion + 1]));
  requireFact(selected.size === facts.parcels.length);
  for (const item of facts.parcels) requireFact(selected.get(item.parcelId) === item.custodyVersion);
  return facts;
}

/** Internal Finance projection. No amount fallback from Booking, declared value, shipping fee or a receipt. */
export function checkCourierCodPending(result: Pending | Unavailable, release: CourierReleaseWorkspace,
  actor: string, shipment: string) {
  if (result === 'SOURCE_UNAVAILABLE' || result === 'INCOMPLETE' || result === 'OUTSIDE_POLICY_SCOPE') return null;
  const facts = releasedLoad(result, release, actor, shipment);
  return Object.freeze({ minorUnits: facts.expected, currency: 'VND' as const, method: result.method });
}

function withEvidence(load: ReturnType<typeof loadBinding>, evidence: CourierCodFacts['evidence']) {
  const attempt = reference(evidence.attempt);
  const pods = byParcel(evidence.pods, load.parcels.length);
  requireFact(new Set(evidence.pods.map(pod => pod.podId)).size === load.parcels.length);
  const parcels = load.parcels.map(item => {
    const pod = pods.get(item.parcelId);
    requireFact(pod && deliveryUuid(pod.podId) && pod.courierId === load.courierId
      && same(pod.assignment, load.assignment) && same(pod.attempt, attempt));
    return Object.freeze({ ...item, podId: pod.podId });
  });
  return Object.freeze({ ...load, attempt, parcels: Object.freeze(parcels) });
}

export function checkCourierCash(pending: CourierCodFacts & Pending,
  release: CourierReleaseWorkspace, details: readonly CourierCompletionDetail[], actor: string, shipment: string,
  key: string, enteredVnd: string, explicitlyReceived: boolean) {
  requireFact(deliveryUuid(key));
  const facts = withEvidence(releasedLoad(pending, release, actor, shipment), pending.evidence);
  const current = byParcel(details, facts.parcels.length);
  for (const parcel of facts.parcels) {
    const detail = parseCourierCompletionDetail(current.get(parcel.parcelId), {
      assignmentId: facts.assignment.id, assignmentVersion: facts.assignment.version, parcelId: parcel.parcelId, shipmentId: shipment,
    });
    requireFact(detail.state === 'NONE' && detail.acceptedPodId === parcel.podId);
  }
  if (explicitlyReceived !== true || enteredVnd !== String(facts.expected)) throw new Error('COD_CASH_MISMATCH');
  return Object.freeze({ key, facts });
}

/** Spec017 CourierCodSubmission. Keep the receipt binding separate from the closed request body. */
export function prepareCourierCodSubmission(pending: CourierCodFacts & Pending,
  release: CourierReleaseWorkspace, details: readonly CourierCompletionDetail[], actor: string, shipment: string,
  key: string, input: { delivered: boolean; cashConfirmed: boolean; enteredVnd: string }) {
  const { delivered, cashConfirmed, enteredVnd } = input;
  if (delivered !== true) throw new Error('COD_DELIVERY_UNCONFIRMED');
  const intent = checkCourierCash(pending, release, details, actor, shipment, key, enteredVnd, cashConfirmed);
  return Object.freeze({ intent, request: collectionRequest(intent, Number(enteredVnd), delivered, cashConfirmed) });
}

function collectionRequest(intent: ReturnType<typeof checkCourierCash>, receivedVnd: number,
  delivered: boolean, cashConfirmed: boolean) {
  const { assignment, obligation, attempt, parcels } = intent.facts;
  const body = JSON.stringify({
    assignmentVersion: assignment.version, obligationId: obligation.id,
    attemptId: attempt.id, attemptVersion: attempt.version,
    receivedVnd, delivered, cashConfirmed,
    pods: parcels.map(({ parcelId, podId }) => ({ parcelId, podId })),
  });
  // Only canonical UUIDs, positive safe integers, booleans and fixed ASCII keys are serialized.
  if (body.length > 65_536) throw new Error('COD_SUBMISSION_TOO_LARGE');
  const headers = Object.freeze({ 'Idempotency-Key': intent.key, 'If-Match': `"${obligation.version}"` });
  return Object.freeze({ assignmentId: assignment.id, shipmentId: intent.facts.shipmentId, headers, body });
}

export type CourierCodLookup = Readonly<{
  origin: string;
  requested: ReturnType<typeof checkCourierCash>;
  original: ReturnType<typeof prepareCourierCodSubmission>;
}>;

// Only a previously prepared, immutable command can be used for this read.
// Never derive a replacement key, POD or amount from the current load.
export function originalCodRequest({ requested, original }: CourierCodLookup) {
  const { facts, key } = requested;
  requireFact(Object.isFrozen(requested) && Object.isFrozen(facts) && Object.isFrozen(original)
    && Object.isFrozen(original.request) && Object.isFrozen(original.request.headers)
    && deliveryUuid(facts.assignment.id) && deliveryUuid(facts.shipmentId) && deliveryUuid(key)
    && releaseVersion(facts.obligation.version) && validPolicy(facts.policyVersion, facts.expected)
    && matchesOriginal(requested, original));
  return original.request;
}

function matchesOriginal(requested: ReturnType<typeof checkCourierCash>,
  sent: ReturnType<typeof prepareCourierCodSubmission>) {
  if (requested.key !== sent.intent.key || !sameFacts(requested.facts, sent.intent.facts)) return false;
  // A compact receipt omits the key and PODs. Compare the actual transport envelope
  // to the only successful request shape. This comparison never submits a command.
  const expected = collectionRequest(requested, requested.facts.expected, true, true);
  const { request } = sent;
  return request?.assignmentId === expected.assignmentId && request.shipmentId === expected.shipmentId
    && request.body === expected.body && request.headers?.['Idempotency-Key'] === expected.headers['Idempotency-Key']
    && request.headers['If-Match'] === expected.headers['If-Match'] && Object.keys(request.headers).length === 2;
}

type Original = CourierCodFacts & { key: string; cash: { confirmed: boolean; received: Vnd } };
function sameFacts(a: ReturnType<typeof withEvidence>, b: ReturnType<typeof withEvidence>) {
  return a.shipmentId === b.shipmentId && a.policyVersion === b.policyVersion && a.siteId === b.siteId
    && a.courierId === b.courierId && same(a.obligation, b.obligation) && same(a.assignment, b.assignment)
    && same(a.attempt, b.attempt) && a.movementId === b.movementId && a.expected === b.expected
    && a.parcels.length === b.parcels.length && a.parcels.every((parcel, index) => {
      const other = b.parcels[index];
      return parcel.parcelId === other.parcelId && parcel.podId === other.podId && parcel.custodyVersion === other.custodyVersion;
    });
}

type Recorded = { collectionId: string; collectedAt: string; original: Original };

// OriginalReceipts is a read of an existing command. Only the server can recheck CONFIRM scope.
// Neither an unavailable receipt nor a Pending projection authorizes another collection.
export function reconcileCourierCod(result: Recorded | Pending | Unavailable,
  requested: ReturnType<typeof checkCourierCash>, actor: string, station: string) {
  requireFact(actor === requested.facts.courierId && station === requested.facts.siteId);
  if (result === 'SOURCE_UNAVAILABLE') return { state: 'UNVERIFIED' as const };
  requireFact(result && typeof result === 'object' && 'original' in result && !('method' in result));
  return { state: 'RECORDED' as const, ...checkCourierCollectionReceipt(result, requested, actor) };
}

function validCollectionIdentity(collectionId: unknown, requested: ReturnType<typeof checkCourierCash>): collectionId is string {
  return deliveryUuid(collectionId) && collectionId !== requested.key && collectionId !== requested.facts.attempt.id
    && !requested.facts.parcels.some(p => p.podId === collectionId);
}

export function checkCourierCollectionReceipt(saved: Recorded,
  requested: ReturnType<typeof checkCourierCash>, actor: string) {
  const { collectionId, collectedAt, original } = saved;
  const actual = withEvidence(loadBinding(original), original.evidence);
  requireFact(actor === requested.facts.courierId && original.key === requested.key
    && validCollectionIdentity(collectionId, requested) && completionInstant(collectedAt)
    && original.cash.confirmed === true && amount(original.cash.received) === actual.expected
    && sameFacts(actual, requested.facts));
  return { collectionId, collectedAt };
}

type ResponseHeaders = { cacheControl: string | null; etag?: string | null };
function responseFields(value: unknown, headers: ResponseHeaders, fields: string[]): asserts value is Record<string, unknown> {
  requireFact(headers.cacheControl?.trim().toLowerCase() === 'no-store'
    && value && typeof value === 'object' && !Array.isArray(value)
    && Object.keys(value).length === fields.length && fields.every(field => Object.hasOwn(value, field)));
}

const commonFields = ['assignmentId', 'assignmentVersion', 'shipmentId', 'obligationId',
  'obligationVersion', 'attemptId', 'attemptVersion', 'currency', 'method'];

/** FIN-02 detail never supplies custody or invents an attempt before all PODs are accepted. */
export function parseCourierCodDetail(value: unknown, headers: ResponseHeaders, release: CourierReleaseWorkspace,
  actor: string, station: string, shipment: string, details: readonly CourierCompletionDetail[]) {
  responseFields(value, headers, [...commonFields, 'parcelIds', 'expectedVnd', 'policyVersion']);
  requireFact(deliveryUuid(value.assignmentId) && releaseVersion(value.assignmentVersion)
    && value.shipmentId === shipment && deliveryUuid(value.obligationId) && releaseVersion(value.obligationVersion)
    && headers.etag === `"${value.obligationVersion}"` && validPolicy(value.policyVersion, value.expectedVnd)
    && value.currency === 'VND' && value.method === 'SIMULATED_CASH' && typeof value.expectedVnd === 'number'
    && Array.isArray(value.parcelIds) && value.parcelIds.every(deliveryUuid));
  const { load, completed } = parseCourierReleaseWorkspace(release, value.assignmentId);
  requireFact(completed && load.siteId === station && load.courierId === actor
    && load.reference.assignmentVersion === value.assignmentVersion);
  const assignment = reference({ id: value.assignmentId, version: value.assignmentVersion });
  const parcels = load.items.filter(item => item.binding.shipmentId === shipment).map(item => Object.freeze({
    parcelId: item.binding.parcelId, movementId: completed.movementId, custodyVersion: item.custodyVersion + 1,
  }));
  const pending = Object.freeze({
    method: 'SIMULATED_CASH' as const,
    terms: Object.freeze({ obligation: reference({ id: value.obligationId, version: value.obligationVersion }),
      shipmentId: shipment, policyVersion: value.policyVersion, bookedParcelIds: Object.freeze([...value.parcelIds]),
      expected: Object.freeze({ currency: 'VND' as const, minorUnits: value.expectedVnd }) }),
    delivery: Object.freeze({ shipmentId: shipment, assignment, siteId: station,
      courierId: actor, parcels: Object.freeze(parcels) }),
  });
  const facts = releasedLoad(pending, release, actor, shipment);
  if (value.attemptId === null && value.attemptVersion === null)
    return Object.freeze({ state: 'AWAITING_POD' as const, pending });
  requireFact(deliveryUuid(value.attemptId) && releaseVersion(value.attemptVersion));
  const attempt = reference({ id: value.attemptId, version: value.attemptVersion });
  const current = byParcel(details, facts.parcels.length);
  const pods = facts.parcels.map(({ parcelId }) => {
    const detail = parseCourierCompletionDetail(current.get(parcelId), { ...load.reference, parcelId, shipmentId: shipment });
    requireFact(detail.state === 'NONE' && detail.acceptedPodId !== null);
    return Object.freeze({ parcelId, podId: detail.acceptedPodId, assignment, attempt, courierId: actor });
  });
  const evidence = Object.freeze({ attempt, pods: Object.freeze(pods) });
  withEvidence(facts, evidence);
  return Object.freeze({ state: 'POD_BOUND' as const, pending: Object.freeze({ ...pending, evidence }) });
}

/** The compact receipt omits key, PODs and movement. Only consume a successful response
 * correlated to the complete original request. Never reconstruct proof from this body. */
export function parseCourierCodReceipt(value: unknown, headers: ResponseHeaders,
  requested: ReturnType<typeof checkCourierCash>, submission: ReturnType<typeof prepareCourierCodSubmission> | null,
  actor: string, station: string) {
  const { facts } = requested;
  requireFact(facts.courierId === actor && facts.siteId === station);
  if (!submission || !matchesOriginal(requested, submission))
    return { state: 'UNVERIFIED' as const };
  return parseOriginalCodReceipt(value, headers, submission.request);
}

export function matchesCodDetail(saved: CourierCodLookup, detail: ReturnType<typeof parseCourierCodDetail>) {
  return detail.state === 'POD_BOUND' && sameFacts(saved.requested.facts,
    withEvidence(loadBinding(detail.pending), detail.pending.evidence));
}

type OriginalRequest = ReturnType<typeof originalCodRequest>;

// Validate the closed wire format again after decryption. Never construct an assignment,
// movement, local financial state or new command from a stored receipt lookup.
export function codWireBinding(request: OriginalRequest) {
  try {
    const { assignmentId, shipmentId, headers, body } = request;
    const key = headers['Idempotency-Key'], version = headers['If-Match'];
    requireFact(deliveryUuid(assignmentId) && deliveryUuid(shipmentId) && deliveryUuid(key)
      && typeof version === 'string' && /^"[1-9][0-9]*"$/.test(version)
      && releaseVersion(Number(version.slice(1, -1))) && typeof body === 'string' && body.length <= 65536);
    const { assignmentVersion, obligationId, attemptId, attemptVersion, receivedVnd, delivered,
      cashConfirmed, pods } = JSON.parse(body);
    requireFact(releaseVersion(assignmentVersion) && deliveryUuid(obligationId)
      && deliveryUuid(attemptId) && releaseVersion(attemptVersion)
      && delivered === true && cashConfirmed === true && Array.isArray(pods) && pods.length > 0);
    amount({ currency: 'VND', minorUnits: receivedVnd });
    const parcelIds = new Set<string>(), podIds = new Set<string>();
    const exact = pods.map(({ parcelId, podId }) => {
      requireFact(deliveryUuid(parcelId) && deliveryUuid(podId) && !parcelIds.has(parcelId) && !podIds.has(podId));
      parcelIds.add(parcelId);
      podIds.add(podId);
      return { parcelId, podId };
    });
    requireFact(body === JSON.stringify({ assignmentVersion, obligationId, attemptId, attemptVersion,
      receivedVnd, delivered, cashConfirmed, pods: exact }));
    const original = Object.freeze({ assignmentId, shipmentId,
      headers: Object.freeze({ 'Idempotency-Key': key, 'If-Match': version }), body });
    return { original, assignmentVersion, obligationId, obligationVersion: Number(version.slice(1, -1)),
      attemptId, attemptVersion, receivedVnd, podIds, key };
  } catch { throw new Error('COD_EVIDENCE_INVALID'); }
}

export function parseOriginalCodReceipt(value: unknown, headers: ResponseHeaders, request: OriginalRequest) {
  const saved = codWireBinding(request);
  responseFields(value, headers, [...commonFields, 'collectionId', 'collectedAt', 'receivedVnd']);
  const { collectionId, collectedAt } = value;
  requireFact(value.assignmentId === saved.original.assignmentId && value.assignmentVersion === saved.assignmentVersion
    && value.shipmentId === saved.original.shipmentId && value.obligationId === saved.obligationId
    && value.obligationVersion === saved.obligationVersion && value.attemptId === saved.attemptId
    && value.attemptVersion === saved.attemptVersion && value.receivedVnd === saved.receivedVnd
    && value.currency === 'VND' && value.method === 'SIMULATED_CASH'
    && deliveryUuid(collectionId) && collectionId !== saved.key && collectionId !== saved.attemptId
    && !saved.podIds.has(collectionId) && completionInstant(collectedAt));
  return Object.freeze({ state: 'MATCHED' as const, collectionId, collectedAt });
}
