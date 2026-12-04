export type PublicTrackingView = {
  schemaVersion: 'PUBLIC_TRACKING_1' | 'PUBLIC_TRACKING_2'; progress: 'BOOKED' | 'AT_STATION' | 'HANDOVER_RECORDED';
  milestones: { type: 'BOOKING_CONFIRMED' | 'STATION_ACCEPTED' | 'HANDOVER_RECORDED'; occurredAt: string }[];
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
  if (!object(value) || !exact(value, ['schemaVersion', 'progress', 'milestones', 'simulation']) || !['PUBLIC_TRACKING_1', 'PUBLIC_TRACKING_2'].includes(String(value.schemaVersion)) || value.simulation !== true || !Array.isArray(value.milestones)) return invalid();
  const extended = value.schemaVersion === 'PUBLIC_TRACKING_2';
  if (extended ? value.progress !== 'HANDOVER_RECORDED' : !['BOOKED', 'AT_STATION'].includes(String(value.progress))) return invalid();
  const expected = extended ? ['BOOKING_CONFIRMED', 'STATION_ACCEPTED', 'HANDOVER_RECORDED'] : value.progress === 'AT_STATION' ? ['BOOKING_CONFIRMED', 'STATION_ACCEPTED'] : ['BOOKING_CONFIRMED'];
  if (value.milestones.length !== expected.length || !value.milestones.every((m, i) => object(m) && exact(m, ['type', 'occurredAt']) && m.type === expected[i] && instant(m.occurredAt))) return invalid();
  const milestones = value.milestones as PublicTrackingView['milestones'];
  if (milestones.some((m, i) => i > 0 && Date.parse(m.occurredAt) < Date.parse(milestones[i - 1].occurredAt))) return invalid();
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
