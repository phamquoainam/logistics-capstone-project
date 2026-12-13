export type PublicTrackingView = {
  schemaVersion: 'PUBLIC_TRACKING_1' | 'PUBLIC_TRACKING_2' | 'PUBLIC_TRACKING_3' | 'PUBLIC_TRACKING_4'; progress: 'BOOKED' | 'AT_STATION' | 'HANDOVER_RECORDED' | 'MOVEMENT_RECORDED' | 'DELIVERED';
  milestones: { type: 'BOOKING_CONFIRMED' | 'STATION_ACCEPTED' | 'HANDOVER_RECORDED' | 'DEPARTURE_RECORDED' | 'ARRIVAL_RECORDED' | 'RECEIVING_RECORDED' | 'DELIVERY_CONFIRMED'; occurredAt: string }[];
  simulation: true;
};
export const publicReference = (value: string) => /^APT-[0-9a-f]{64}$/.test(value);
export class PublicTrackingError extends Error {
  constructor(readonly code: 'LOOKUP_NOT_FOUND' | 'RATE_LIMITED' | 'SOURCE_UNAVAILABLE') { super(code); }
}
const object = (value: unknown): value is Record<string, unknown> => value !== null && typeof value === 'object' && !Array.isArray(value);
const exact = (value: Record<string, unknown>, fields: string[]) => Object.keys(value).length === fields.length && fields.every(k => Object.hasOwn(value, k));
const instant = (v: unknown): v is string => typeof v === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(v) && Number.isFinite(Date.parse(v)) && new Date(v).toISOString().slice(0, 19) === v.slice(0, 19);
export function decodePublicTracking(value: unknown): PublicTrackingView {
  const invalid = () => { throw new PublicTrackingError('SOURCE_UNAVAILABLE'); };
  if (!object(value) || !exact(value, ['schemaVersion', 'progress', 'milestones', 'simulation']) ||
    typeof value.schemaVersion !== 'string' || !['PUBLIC_TRACKING_1', 'PUBLIC_TRACKING_2', 'PUBLIC_TRACKING_3', 'PUBLIC_TRACKING_4'].includes(value.schemaVersion) ||
    typeof value.progress !== 'string' || value.simulation !== true || !Array.isArray(value.milestones)) return invalid();
  const delivery = value.schemaVersion === 'PUBLIC_TRACKING_4', lifecycle = value.schemaVersion === 'PUBLIC_TRACKING_3' || delivery, extended = value.schemaVersion === 'PUBLIC_TRACKING_2';
  if (delivery ? !['MOVEMENT_RECORDED', 'DELIVERED'].includes(value.progress) : lifecycle ? value.progress !== 'MOVEMENT_RECORDED' : extended ? value.progress !== 'HANDOVER_RECORDED' : !['BOOKED', 'AT_STATION'].includes(value.progress)) return invalid();
  const expected = lifecycle ? ['BOOKING_CONFIRMED', 'STATION_ACCEPTED'] : extended ? ['BOOKING_CONFIRMED', 'STATION_ACCEPTED', 'HANDOVER_RECORDED'] : value.progress === 'AT_STATION' ? ['BOOKING_CONFIRMED', 'STATION_ACCEPTED'] : ['BOOKING_CONFIRMED'];
  const activity = ['HANDOVER_RECORDED', 'DEPARTURE_RECORDED', 'ARRIVAL_RECORDED', 'RECEIVING_RECORDED', ...(delivery ? ['DELIVERY_CONFIRMED'] : [])];
  if (lifecycle ? value.milestones.length < 3 || value.milestones.length > (delivery ? 7 : 6) : value.milestones.length !== expected.length) return invalid();
  if (value.milestones.some((m, i) => !object(m) || !exact(m, ['type', 'occurredAt']) || !instant(m.occurredAt) ||
    typeof m.type !== 'string' || (i < expected.length ? m.type !== expected[i] : !activity.includes(m.type)))) return invalid();
  const milestones = value.milestones as PublicTrackingView['milestones'];
  if (new Set(milestones.map(m => m.type)).size !== milestones.length) return invalid();
  if (delivery && (value.progress === 'DELIVERED' ? milestones.at(-1)?.type !== 'DELIVERY_CONFIRMED' : milestones.some(m => m.type === 'DELIVERY_CONFIRMED'))) return invalid();
  if (lifecycle) {
    const accepted = Date.parse(milestones[1].occurredAt);
    if (accepted < Date.parse(milestones[0].occurredAt) || milestones.slice(2).some(m => Date.parse(m.occurredAt) < accepted)) return invalid();
    // Retained source order is causal; event clocks are not a cursor or proof
    // that every Parcel reached a whole-Shipment lifecycle state.
  } else if (milestones.some((m, i) => i > 0 && Date.parse(m.occurredAt) < Date.parse(milestones[i - 1].occurredAt))) return invalid();
  return { schemaVersion: value.schemaVersion as PublicTrackingView['schemaVersion'], progress: value.progress as PublicTrackingView['progress'], simulation: true, milestones: milestones.map(m => ({ type: m.type, occurredAt: m.occurredAt })) };
}
/** Anonymous, same-origin, read-only lookup. No cookie/token or identifier in URL. */
export async function lookupPublicTracking(reference: string, signal?: AbortSignal, transport: typeof fetch = fetch): Promise<PublicTrackingView> {
  if (!publicReference(reference)) throw new PublicTrackingError('LOOKUP_NOT_FOUND');
  let response: Response;
  try { response = await transport('/api/v1/public/tracking/lookup', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ reference }), credentials: 'omit', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal }); }
  catch (error) { if (signal?.aborted) throw error; throw new PublicTrackingError('SOURCE_UNAVAILABLE'); }
  if (!response.ok) throw new PublicTrackingError(response.status === 404 ? 'LOOKUP_NOT_FOUND' : response.status === 429 ? 'RATE_LIMITED' : 'SOURCE_UNAVAILABLE');
  try {
    if (!response.headers.get('content-type')?.toLowerCase().startsWith('application/json')) throw new PublicTrackingError('SOURCE_UNAVAILABLE');
    const text = await response.text(); if (text.length > 4096) throw new PublicTrackingError('SOURCE_UNAVAILABLE');
    return decodePublicTracking(JSON.parse(text));
  } catch { throw new PublicTrackingError('SOURCE_UNAVAILABLE'); }
}
