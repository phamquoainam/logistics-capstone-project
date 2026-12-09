/**
 * NER-V1 contract preparation only (PR60/5de7dca), NOT a live reader.
 * No fetch, storage, authorization, state aggregation or UI imports. Connection
 * requires the effective producer/visibility contract and genuine source tests.
 */
const sources = {
  SORT_DECISION_RECORDED: 'SORT_DECISION',
  MANIFEST_SEALED: 'MANIFEST',
  TRANSFER_HANDED_OVER: 'TRANSFER',
  HUB_PARCELS_RECEIVED: 'TRANSFER',
  TRANSFER_RECONCILED: 'TRANSFER',
} as const;
type EventType = keyof typeof sources;
type Predecessor = Readonly<{ parcelId: string; sourceEventId: string }>;
export type CandidateNetworkEvent = Readonly<{
  sourceEventId: string; shipmentId: string; parcelIds: readonly string[];
  sourceKind: typeof sources[EventType]; type: EventType; occurredAt: string;
  siteId: string; previousMovementRefs: readonly Predecessor[];
}>;
export type CandidateNetworkPage = Readonly<{
  contractVersion: 'NER-V1'; shipmentId: string; items: readonly CandidateNetworkEvent[];
  nextCursor: string | null; hasNext: boolean; observedAt: string;
}>;
export type CandidateNetworkBinding = Readonly<{
  shipmentId: string; parcelIds: readonly string[]; size: number;
  /** Only already validated, same-Shipment S1 predecessor anchors. */
  anchors: readonly Predecessor[];
}>;

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const instant = (v: unknown): v is string => typeof v === 'string'
  && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(v)
  && Number.isFinite(Date.parse(v)) && new Date(v).toISOString().slice(0, 19) === v.slice(0, 19);
function fail(): never { throw new Error('CANDIDATE_NETWORK_RESPONSE_INVALID'); }
function check(v: unknown): asserts v { if (!v) fail(); }
function id(v: unknown): asserts v is string { check(typeof v === 'string' && uuid.test(v)); }
function object(v: unknown, fields: readonly string[]): asserts v is Record<string, unknown> {
  check(v !== null && typeof v === 'object' && !Array.isArray(v));
  const keys = Object.keys(v);
  check(keys.length === fields.length && keys.every(k => fields.includes(k)));
}
const refKey = (p: Predecessor) => p.sourceEventId + ':' + p.parcelId;

/**
 * Validates a single proposed page against canonical caller-known facts.
 * `earlier` is the validated preceding page history, NOT authorization or proof
 * that the server's events are genuine. Preserve source order, including skewed
 * timestamps; never infer state, missing predecessors, custody or payment.
 */
export function decodeCandidateNetworkPage(
  raw: unknown, binding: CandidateNetworkBinding, earlier: readonly CandidateNetworkEvent[] = [],
): CandidateNetworkPage {
  id(binding.shipmentId);
  check(Number.isInteger(binding.size) && binding.size >= 1 && binding.size <= 50);
  const parcels = new Set(binding.parcelIds);
  check(parcels.size > 0 && parcels.size === binding.parcelIds.length);
  for (const p of parcels) id(p);
  const seenIds = new Set<string>(), seenRefs = new Set<string>(), anchorIds = new Set<string>();
  for (const anchor of binding.anchors) {
    id(anchor.sourceEventId); id(anchor.parcelId); check(parcels.has(anchor.parcelId));
    const key = refKey(anchor); check(!seenRefs.has(key)); seenRefs.add(key);
    anchorIds.add(anchor.sourceEventId);
  }
  function event(value: unknown): CandidateNetworkEvent {
    object(value, ['sourceEventId', 'shipmentId', 'parcelIds', 'sourceKind', 'type', 'occurredAt', 'siteId', 'previousMovementRefs']);
    id(value.sourceEventId); id(value.siteId);
    check(value.shipmentId === binding.shipmentId && !seenIds.has(value.sourceEventId) && !anchorIds.has(value.sourceEventId));
    check(typeof value.type === 'string' && Object.hasOwn(sources, value.type));
    const type = value.type as EventType;
    check(value.sourceKind === sources[type] && instant(value.occurredAt));
    check(Array.isArray(value.parcelIds) && value.parcelIds.length > 0);
    const affected: string[] = [];
    for (const p of value.parcelIds) { id(p); check(parcels.has(p) && !affected.includes(p)); affected.push(p); }
    check(Array.isArray(value.previousMovementRefs));
    const refs: Predecessor[] = [], unique = new Set<string>();
    for (const p of value.previousMovementRefs) {
      object(p, ['parcelId', 'sourceEventId']); id(p.parcelId); id(p.sourceEventId);
      const ref = { parcelId: p.parcelId, sourceEventId: p.sourceEventId }, key = refKey(ref);
      check(affected.includes(ref.parcelId) && ref.sourceEventId !== value.sourceEventId
        && seenRefs.has(key) && !unique.has(key));
      unique.add(key); refs.push(Object.freeze(ref));
    }
    seenIds.add(value.sourceEventId);
    for (const parcelId of affected) seenRefs.add(refKey({ sourceEventId: value.sourceEventId, parcelId }));
    return Object.freeze({ sourceEventId: value.sourceEventId, shipmentId: binding.shipmentId,
      parcelIds: Object.freeze(affected), sourceKind: sources[type], type, occurredAt: value.occurredAt,
      siteId: value.siteId, previousMovementRefs: Object.freeze(refs) });
  }
  // Revalidate prior history as well: an arbitrary caller-created predecessor is
  // not accepted just because it appears in an earlier array.
  for (const previous of earlier) event(previous);
  object(raw, ['contractVersion', 'shipmentId', 'items', 'nextCursor', 'hasNext', 'observedAt']);
  check(raw.contractVersion === 'NER-V1' && raw.shipmentId === binding.shipmentId && instant(raw.observedAt));
  check(Array.isArray(raw.items) && raw.items.length <= binding.size && typeof raw.hasNext === 'boolean');
  check(raw.hasNext ? typeof raw.nextCursor === 'string' && raw.nextCursor.length > 0 && raw.items.length > 0 : raw.nextCursor === null);
  const items = raw.items.map(event);
  return Object.freeze({ contractVersion: 'NER-V1', shipmentId: binding.shipmentId, items: Object.freeze(items),
    nextCursor: raw.nextCursor as string | null, hasNext: raw.hasNext, observedAt: raw.observedAt });
}
