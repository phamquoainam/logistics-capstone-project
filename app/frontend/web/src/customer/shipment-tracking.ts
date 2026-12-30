export type LinehaulSchema = 'PRIVATE_LINEHAUL_TRACKING_1' | 'PRIVATE_LINEHAUL_TRACKING_2';
export type LinehaulMilestone = { id: string; type: 'HANDOVER_CONFIRMED' | 'DEPARTED' | 'ARRIVED' | 'RECEIVING_CONFIRMED'; occurredAt: string; siteCode: string; parcelIds: string[] };
export type LinehaulTimeline = { schemaVersion: LinehaulSchema; shipmentId: string; events: LinehaulMilestone[]; nextEventId: string | null };
export type ParcelActivities = {
  coverage: 'MORE_EVENTS' | 'HANDOVER_ONLY' | 'COMPLETE';
  items: { parcelNumber: number; latest?: LinehaulMilestone }[];
  sameLatest: boolean;
};
/** Display aggregation of retained facts, never a Shipment/custody state transition. */
export function summarizeParcelActivities(timeline: LinehaulTimeline, parcels: readonly { id: string; parcelNumber: number }[]): ParcelActivities {
  const known = new Set(parcels.map(p => p.id)), seen = new Set<string>(), latest = new Map<string, LinehaulMilestone>();
  if (!parcels.length || known.size !== parcels.length || new Set(parcels.map(p => p.parcelNumber)).size !== parcels.length) throw new Error('TRACKING_RESPONSE_INVALID');
  for (const event of timeline.events) {
    if (seen.has(event.id) || !event.parcelIds.length || event.parcelIds.some(p => !known.has(p)) || new Set(event.parcelIds).size !== event.parcelIds.length) throw new Error('TRACKING_RESPONSE_INVALID');
    seen.add(event.id);
    // Source order remains causal across clock skew and successive physical legs.
    for (const parcel of event.parcelIds) latest.set(parcel, event);
  }
  if (timeline.schemaVersion !== 'PRIVATE_LINEHAUL_TRACKING_2') return { coverage: 'HANDOVER_ONLY', items: [], sameLatest: false };
  if (timeline.nextEventId !== null) return { coverage: 'MORE_EVENTS', items: [], sameLatest: false };
  const items = parcels.map(p => ({ parcelNumber: p.parcelNumber, latest: latest.get(p.id) })), first = items[0].latest;
  return { coverage: 'COMPLETE', items, sameLatest: !!first && items.every(p => p.latest?.type === first.type && p.latest.siteCode === first.siteCode) };
}
const id = (v: unknown): v is string => typeof v === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
// Date.parse normalizes e.g. February 30 and 24:00. Reject any such rollover
// while preserving the original source precision for the completion anchor.
const instant = (v: unknown): v is string => typeof v === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(v) && Number.isFinite(Date.parse(v)) && new Date(v).toISOString().slice(0, 19) === v.slice(0, 19);
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const shape = (v: Record<string, unknown>, keys: string[]) => Object.keys(v).length === keys.length && keys.every(k => Object.hasOwn(v, k));
const milestones = ['DELIVERY_FAILED', 'REATTEMPT', 'HANDBACK', 'RETURNING', 'RETURNED', 'CANCELLED'] as const;
const freight = ['UNPAID', 'PAID', 'REFUNDED', 'CANCELLED'] as const;
export type AfterSales = {
  shipmentId: string;
  events: { parcelId: string | null; status: typeof milestones[number]; occurredAt: string }[];
  freightStatus: typeof freight[number] | null;
};
export function decodeAfterSales(value: unknown, shipment: string, parcels: readonly string[]): AfterSales {
  const invalid = (): never => { throw new Error('TRACKING_RESPONSE_INVALID'); };
  if (!id(shipment) || !object(value) || !shape(value, ['shipmentId', 'events', 'freightStatus'])
      || value.shipmentId !== shipment || !Array.isArray(value.events)
      || (value.freightStatus !== null && !freight.some(s => s === value.freightStatus))) return invalid();
  let last = -Infinity;
  for (const event of value.events) {
    if (!object(event) || !shape(event, ['parcelId', 'status', 'occurredAt'])
        || !milestones.some(s => s === event.status) || !instant(event.occurredAt)
        || Date.parse(event.occurredAt) < last
        || (event.parcelId !== null && (!id(event.parcelId) || !parcels.includes(event.parcelId)))) return invalid();
    last = Date.parse(event.occurredAt);
  }
  return value as AfterSales;
}
export function trackingQuery(afterEvent?: string, schema: LinehaulSchema = 'PRIVATE_LINEHAUL_TRACKING_1') {
  if (afterEvent !== undefined && !id(afterEvent) || !['PRIVATE_LINEHAUL_TRACKING_1', 'PRIVATE_LINEHAUL_TRACKING_2'].includes(schema)) throw new Error('TRACKING_QUERY_INVALID');
  const query = new URLSearchParams(afterEvent ? { afterEvent, limit: '20' } : { limit: '20' });
  if (schema === 'PRIVATE_LINEHAUL_TRACKING_2') query.set('schemaVersion', schema);
  return query.toString();
}
/** Exact private allowlist. Source order is causal, never re-sorted by wall clock. */
export function decodeLinehaulTimeline(v: unknown, shipment: string, parcels: readonly string[], afterEvent?: string, schema: LinehaulSchema = 'PRIVATE_LINEHAUL_TRACKING_1'): LinehaulTimeline {
  const invalid = () => { throw new Error('TRACKING_RESPONSE_INVALID'); };
  if (!id(shipment) || !parcels.length || parcels.some(p => !id(p)) || new Set(parcels).size !== parcels.length) invalid();
  if (!['PRIVATE_LINEHAUL_TRACKING_1', 'PRIVATE_LINEHAUL_TRACKING_2'].includes(schema) || !object(v) || !shape(v, ['schemaVersion', 'shipmentId', 'events', 'nextEventId']) || v.schemaVersion !== schema || v.shipmentId !== shipment || !Array.isArray(v.events) || v.events.length > 20) return invalid();
  const types = schema === 'PRIVATE_LINEHAUL_TRACKING_1' ? ['HANDOVER_CONFIRMED'] : ['HANDOVER_CONFIRMED', 'DEPARTED', 'ARRIVED', 'RECEIVING_CONFIRMED'];
  const seen = new Set<string>();
  for (const e of v.events) {
    if (!object(e) || !shape(e, ['id', 'type', 'occurredAt', 'siteCode', 'parcelIds']) || !id(e.id) || e.id === afterEvent || seen.has(e.id) || typeof e.type !== 'string' || !types.includes(e.type) || !instant(e.occurredAt) || typeof e.siteCode !== 'string' || !/^[A-Z0-9][A-Z0-9_-]{0,63}$/.test(e.siteCode) || !Array.isArray(e.parcelIds) || !e.parcelIds.length || e.parcelIds.some(p => !id(p) || !parcels.includes(p)) || new Set(e.parcelIds).size !== e.parcelIds.length) return invalid();
    seen.add(e.id);
  }
  if (v.nextEventId !== null && (!id(v.nextEventId) || v.events.length !== 20 || v.events.at(-1).id !== v.nextEventId || v.nextEventId === afterEvent)) return invalid();
  return v as LinehaulTimeline;
}


export type DeliveryMilestone = { id: string; type: 'DELIVERED'; occurredAt: string; parcelIds: string[] };
export type DeliveryTimeline = { schemaVersion: 'PRIVATE_DELIVERY_TRACKING_1'; shipmentId: string; events: DeliveryMilestone[]; nextEventId: string | null; completion: { complete: false; anchorEventId: null; occurredAt: null } | { complete: true; anchorEventId: string; occurredAt: string } };
export function deliveryTrackingQuery(afterEvent?: string) {
  const query = new URLSearchParams(trackingQuery(afterEvent)); query.set('schemaVersion', 'PRIVATE_DELIVERY_TRACKING_1'); return query.toString();
}
/** Separate retained-source cursor space and exact private allowlist. No POD or
 * operational fields; partial Parcel facts never establish whole delivery. */
export function decodeDeliveryTimeline(v: unknown, shipment: string, parcels: readonly string[], afterEvent?: string): DeliveryTimeline {
  const invalid = () => { throw new Error('TRACKING_RESPONSE_INVALID'); };
  if (!id(shipment) || !parcels.length || parcels.length > 200 || parcels.some(p => !id(p)) || new Set(parcels).size !== parcels.length || afterEvent !== undefined && !id(afterEvent)) invalid();
  if (!object(v) || !shape(v, ['schemaVersion', 'shipmentId', 'events', 'nextEventId', 'completion']) || v.schemaVersion !== 'PRIVATE_DELIVERY_TRACKING_1' || v.shipmentId !== shipment || !Array.isArray(v.events) || v.events.length > 20) return invalid();
  const seen = new Set<string>(), completed = new Set<string>();
  for (const e of v.events) {
    if (!object(e) || !shape(e, ['id', 'type', 'occurredAt', 'parcelIds']) || !id(e.id) || e.id === afterEvent || seen.has(e.id) || e.type !== 'DELIVERED' || !instant(e.occurredAt) || !Array.isArray(e.parcelIds) || e.parcelIds.length !== 1 || !id(e.parcelIds[0]) || !parcels.includes(e.parcelIds[0]) || completed.has(e.parcelIds[0])) return invalid();
    seen.add(e.id); completed.add(e.parcelIds[0]);
  }
  if (v.nextEventId !== null && (!id(v.nextEventId) || v.events.length !== 20 || v.events.at(-1).id !== v.nextEventId || v.nextEventId === afterEvent)) return invalid();
  if (v.nextEventId !== null && completed.size >= parcels.length) return invalid();
  const c = v.completion;
  if (!object(c) || !shape(c, ['complete', 'anchorEventId', 'occurredAt']) || typeof c.complete !== 'boolean') return invalid();
  if (!c.complete) { if (c.anchorEventId !== null || c.occurredAt !== null || completed.size === parcels.length) return invalid(); }
  else {
    if (!id(c.anchorEventId) || !instant(c.occurredAt)) return invalid();
    const anchor = v.events.find(e => e.id === c.anchorEventId);
    if (anchor && (anchor !== v.events.at(-1) || anchor.occurredAt !== c.occurredAt || v.nextEventId !== null)) return invalid();
    if (v.nextEventId === null && v.events.length > 0 && !anchor) return invalid();
    if (afterEvent === undefined && v.nextEventId === null && completed.size !== parcels.length) return invalid();
  }
  return v as DeliveryTimeline;
}

/** Each decoded page already belongs to this Shipment and its known Parcels.
 * Completion is global, so compare cardinality only after the last page. */
export function appendDeliveryPage(previous: DeliveryTimeline, next: DeliveryTimeline, parcelCount: number): DeliveryTimeline {
  const events = [...previous.events, ...next.events];
  const { completion } = next;
  const changedCompletion = previous.completion.complete && (!completion.complete
    || previous.completion.anchorEventId !== completion.anchorEventId
    || previous.completion.occurredAt !== completion.occurredAt);
  const exactSet = events.length === parcelCount;
  const invalidSize = events.length > parcelCount || (next.nextEventId !== null ? exactSet : completion.complete !== exactSet);
  if (previous.shipmentId !== next.shipmentId || !previous.nextEventId || !next.events.length || changedCompletion
    || new Set(events.map(e => e.id)).size !== events.length
    || new Set(events.map(e => e.parcelIds[0])).size !== events.length
    || invalidSize) {
    throw new Error('TRACKING_RESPONSE_INVALID');
  }
  return { ...next, events };
}
