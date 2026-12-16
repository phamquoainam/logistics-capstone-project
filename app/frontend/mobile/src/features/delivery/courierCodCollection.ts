import { deliveryUuid } from './courierDeliveryAssignments';
import { parseCourierReleaseWorkspace, releaseVersion, type CourierReleaseWorkspace } from './courierDeliveryRelease';
import { completionInstant, parseCourierCompletionDetail, type CourierCompletionDetail } from './courierDeliveryCompletion';

// Internal Finance facts only. The server supplies the current attempt and each binding.
// No wire format, authorization, payment or terminal state follows from this local check.
type Reference = Readonly<{ id: string; version: number }>;
type Vnd = Readonly<{ minorUnits: number; currency: 'VND' }>;
type Pod = Readonly<{ parcelId: string; podId: string; attempt: Reference; assignment: Reference; courierId: string }>;
type Released = Readonly<{ parcelId: string; movementId: string; custodyVersion: number }>;
export interface CourierCodFacts {
  terms: { obligation: Reference; shipmentId: string; expected: Vnd; policyVersion: string; bookedParcelIds: readonly string[] };
  delivery: { shipmentId: string; assignment: Reference; siteId: string; courierId: string; parcels: readonly Released[] };
  evidence: { attempt: Reference; pods: readonly Pod[] };
}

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

// Compare by binding, independent of Java UUID sort order. Copy only the evidence needed for recovery.
function binding({ terms, delivery, evidence }: CourierCodFacts) {
  const { shipmentId, policyVersion } = terms;
  const { siteId, courierId } = delivery;
  requireFact(deliveryUuid(shipmentId) && delivery.shipmentId === shipmentId && deliveryUuid(siteId)
    && deliveryUuid(courierId) && typeof policyVersion === 'string' && policyVersion.length
    && policyVersion.trim() === policyVersion && !/\p{Cc}/u.test(policyVersion));
  const obligation = reference(terms.obligation), assignment = reference(delivery.assignment), attempt = reference(evidence.attempt);
  const ids = [...terms.bookedParcelIds].sort();
  requireFact(ids.length && new Set(ids).size === ids.length && ids.every(deliveryUuid));
  const released = byParcel(delivery.parcels, ids.length), pods = byParcel(evidence.pods, ids.length);
  const movementId = delivery.parcels[0].movementId;
  requireFact(deliveryUuid(movementId) && new Set(evidence.pods.map(pod => pod.podId)).size === ids.length);
  const parcels = ids.map(parcelId => {
    const item = released.get(parcelId), pod = pods.get(parcelId);
    requireFact(item && item.movementId === movementId && releaseVersion(item.custodyVersion) && item.custodyVersion >= 2
      && pod && deliveryUuid(pod.podId) && pod.courierId === courierId
      && same(pod.assignment, assignment) && same(pod.attempt, attempt));
    return Object.freeze({ parcelId, podId: pod.podId, custodyVersion: item.custodyVersion });
  });
  return Object.freeze({ shipmentId, policyVersion, siteId, courierId, obligation, assignment, attempt,
    movementId, parcels: Object.freeze(parcels), expected: amount(terms.expected) });
}

export function checkCourierCash(pending: CourierCodFacts & { method: 'SIMULATED_CASH' },
  release: CourierReleaseWorkspace, details: readonly CourierCompletionDetail[], actor: string, shipment: string,
  key: string, enteredVnd: string, explicitlyReceived: boolean) {
  const facts = binding(pending);
  requireFact(deliveryUuid(key) && actor === facts.courierId && shipment === facts.shipmentId && pending.method === 'SIMULATED_CASH');
  const { load, completed } = parseCourierReleaseWorkspace(release, facts.assignment.id);
  requireFact(load.reference.assignmentVersion === facts.assignment.version && load.siteId === facts.siteId
    && load.courierId === actor && completed?.movementId === facts.movementId);
  const selected = new Set(load.items.filter(item => item.binding.shipmentId === shipment).map(item => item.binding.parcelId));
  requireFact(selected.size === facts.parcels.length);
  const current = byParcel(details, selected.size);
  for (const parcel of facts.parcels) {
    requireFact(selected.has(parcel.parcelId));
    const detail = parseCourierCompletionDetail(current.get(parcel.parcelId), {
      ...load.reference, parcelId: parcel.parcelId, shipmentId: shipment,
    });
    requireFact(detail.state === 'NONE' && detail.acceptedPodId === parcel.podId);
  }
  if (explicitlyReceived !== true || enteredVnd !== String(facts.expected)) throw new Error('COD_CASH_MISMATCH');
  return Object.freeze({ key, facts });
}

type Original = CourierCodFacts & { key: string; cash: { confirmed: boolean; received: Vnd } };
function sameFacts(a: ReturnType<typeof binding>, b: ReturnType<typeof binding>) {
  return a.shipmentId === b.shipmentId && a.policyVersion === b.policyVersion && a.siteId === b.siteId
    && a.courierId === b.courierId && same(a.obligation, b.obligation) && same(a.assignment, b.assignment)
    && same(a.attempt, b.attempt) && a.movementId === b.movementId && a.expected === b.expected
    && a.parcels.length === b.parcels.length && a.parcels.every((parcel, index) => {
      const other = b.parcels[index];
      return parcel.parcelId === other.parcelId && parcel.podId === other.podId && parcel.custodyVersion === other.custodyVersion;
    });
}

export function checkCourierCollectionReceipt(saved: { collectionId: string; collectedAt: string; original: Original },
  requested: ReturnType<typeof checkCourierCash>, actor: string) {
  const { collectionId, collectedAt, original } = saved;
  const actual = binding(original);
  requireFact(actor === requested.facts.courierId && original.key === requested.key
    && deliveryUuid(collectionId) && collectionId !== requested.key && collectionId !== actual.attempt.id
    && !actual.parcels.some(p => p.podId === collectionId) && completionInstant(collectedAt)
    && original.cash.confirmed === true && amount(original.cash.received) === actual.expected
    && sameFacts(actual, requested.facts));
  return { collectionId, collectedAt };
}
