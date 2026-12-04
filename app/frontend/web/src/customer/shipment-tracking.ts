export type LinehaulMilestone = { id: string; type: 'HANDOVER_CONFIRMED'; occurredAt: string; siteCode: string; parcelIds: string[] };
export type LinehaulTimeline = { schemaVersion: 'PRIVATE_LINEHAUL_TRACKING_1'; shipmentId: string; events: LinehaulMilestone[]; nextEventId: string | null };
const id = (v: unknown): v is string => typeof v === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const shape = (v: Record<string, unknown>, keys: string[]) => Object.keys(v).length === keys.length && keys.every(k => Object.hasOwn(v, k));
export function trackingQuery(afterEvent?: string) {
  if (afterEvent !== undefined && !id(afterEvent)) throw new Error('TRACKING_QUERY_INVALID');
  return new URLSearchParams(afterEvent ? { afterEvent, limit: '20' } : { limit: '20' }).toString();
}
/** Exact private allowlist. Source order is causal, never re-sorted by wall clock. */
export function decodeLinehaulTimeline(v: unknown, shipment: string, parcels: readonly string[], afterEvent?: string): LinehaulTimeline {
  const invalid = () => { throw new Error('TRACKING_RESPONSE_INVALID'); };
  if (!id(shipment) || !parcels.length || parcels.some(p => !id(p)) || new Set(parcels).size !== parcels.length) invalid();
  if (!object(v) || !shape(v, ['schemaVersion', 'shipmentId', 'events', 'nextEventId']) || v.schemaVersion !== 'PRIVATE_LINEHAUL_TRACKING_1' || v.shipmentId !== shipment || !Array.isArray(v.events) || v.events.length > 20) return invalid();
  const seen = new Set<string>();
  for (const e of v.events) {
    if (!object(e) || !shape(e, ['id', 'type', 'occurredAt', 'siteCode', 'parcelIds']) || !id(e.id) || e.id === afterEvent || seen.has(e.id) || e.type !== 'HANDOVER_CONFIRMED' || typeof e.occurredAt !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(e.occurredAt) || !Number.isFinite(Date.parse(e.occurredAt)) || typeof e.siteCode !== 'string' || !/^[A-Z0-9][A-Z0-9_-]{0,63}$/.test(e.siteCode) || !Array.isArray(e.parcelIds) || !e.parcelIds.length || e.parcelIds.some(p => !id(p) || !parcels.includes(p)) || new Set(e.parcelIds).size !== e.parcelIds.length) return invalid();
    seen.add(e.id);
  }
  if (v.nextEventId !== null && (!id(v.nextEventId) || v.events.length !== 20 || v.events.at(-1).id !== v.nextEventId || v.nextEventId === afterEvent)) return invalid();
  return v as LinehaulTimeline;
}
