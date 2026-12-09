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
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const shape = (v: Record<string, unknown>, keys: string[]) => Object.keys(v).length === keys.length && keys.every(k => Object.hasOwn(v, k));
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
    if (!object(e) || !shape(e, ['id', 'type', 'occurredAt', 'siteCode', 'parcelIds']) || !id(e.id) || e.id === afterEvent || seen.has(e.id) || typeof e.type !== 'string' || !types.includes(e.type) || typeof e.occurredAt !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(e.occurredAt) || !Number.isFinite(Date.parse(e.occurredAt)) || typeof e.siteCode !== 'string' || !/^[A-Z0-9][A-Z0-9_-]{0,63}$/.test(e.siteCode) || !Array.isArray(e.parcelIds) || !e.parcelIds.length || e.parcelIds.some(p => !id(p) || !parcels.includes(p)) || new Set(e.parcelIds).size !== e.parcelIds.length) return invalid();
    seen.add(e.id);
  }
  if (v.nextEventId !== null && (!id(v.nextEventId) || v.events.length !== 20 || v.events.at(-1).id !== v.nextEventId || v.nextEventId === afterEvent)) return invalid();
  return v as LinehaulTimeline;
}
