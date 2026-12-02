/** Anonymous published network facts. This client has no session/token/command capability. */
export type PublicDecision = { available: boolean; quoteEligible: boolean; reasonCode: 'AVAILABLE' | 'NOT_COVERED' | 'NETWORK_CONFIGURATION_UNAVAILABLE' | 'TARIFF_NOT_PUBLISHED'; datasetVersion: string | null; serviceCode: string; originSiteId: string | null; destinationSiteId: string | null; linkId: string | null; linkVersion: number | null };
export type PublicStation = { id: string; code: string; name: string; type: 'STATION' | 'HUB'; locationText: string; areaCode: string; latitude: number | null; longitude: number | null; timezone: string; operatingHours: Record<string, string[]>; effectiveFrom: string; effectiveTo: string | null; provenance: 'LOCAL_TEST' };
export type PublicStations = { items: PublicStation[]; nextCursor: string | null };
export class PublicNetworkError extends Error { constructor(readonly code: string) { super(code); } }
const invalid = (): never => { throw new PublicNetworkError('RESPONSE_INVALID'); };
const uuid = (v: unknown): v is string => typeof v === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const object = (v: unknown, keys: string[]): Record<string, unknown> => { if (!v || typeof v !== 'object' || Array.isArray(v) || Object.keys(v).length !== keys.length || keys.some(key => !Object.hasOwn(v, key))) return invalid();return v as Record<string, unknown>; };
const text = (v: unknown, max: number) => typeof v === 'string' && !!v.trim() && [...v].length <= max ? v : invalid();
const time = (v: unknown) => typeof v === 'string' && v.endsWith('Z') && Number.isFinite(Date.parse(v)) ? v : invalid();
export function parsePublicDecision(value: unknown, service: string): PublicDecision {
  const row = object(value, ['available', 'quoteEligible', 'reasonCode', 'datasetVersion', 'serviceCode', 'originSiteId', 'destinationSiteId', 'linkId', 'linkVersion']);
  if (typeof row.available !== 'boolean' || typeof row.quoteEligible !== 'boolean' || !['AVAILABLE', 'NOT_COVERED', 'NETWORK_CONFIGURATION_UNAVAILABLE', 'TARIFF_NOT_PUBLISHED'].includes(String(row.reasonCode)) || row.serviceCode !== service || row.datasetVersion !== null && (typeof row.datasetVersion !== 'string' || !row.datasetVersion || row.datasetVersion.length > 64)) return invalid();
  if (row.available) { if (!uuid(row.originSiteId) || !uuid(row.destinationSiteId) || row.originSiteId === row.destinationSiteId || !uuid(row.linkId) || !Number.isSafeInteger(row.linkVersion) || Number(row.linkVersion) < 1 || row.datasetVersion === null || row.reasonCode !== (row.quoteEligible ? 'AVAILABLE' : 'TARIFF_NOT_PUBLISHED')) return invalid(); }
  else if (row.quoteEligible || !['NOT_COVERED', 'NETWORK_CONFIGURATION_UNAVAILABLE'].includes(String(row.reasonCode)) || [row.originSiteId, row.destinationSiteId, row.linkId, row.linkVersion].some(value => value !== null)) return invalid();
  return row as PublicDecision;
}
export function parsePublicStations(value: unknown, after?: string): PublicStations {
  const page = object(value, ['items', 'nextCursor']);if (!Array.isArray(page.items) || page.items.length > 20 || page.nextCursor !== null && !uuid(page.nextCursor)) return invalid();let previous = after ?? '';
  const items = page.items.map(value => {
    const row = object(value, ['id', 'code', 'name', 'type', 'locationText', 'areaCode', 'latitude', 'longitude', 'timezone', 'operatingHours', 'effectiveFrom', 'effectiveTo', 'provenance']);
    if (!uuid(row.id) || row.id <= previous || !['STATION', 'HUB'].includes(String(row.type)) || row.provenance !== 'LOCAL_TEST') return invalid();previous = row.id;text(row.code, 32);text(row.name, 120);text(row.locationText, 500);text(row.areaCode, 32);text(row.timezone, 64);time(row.effectiveFrom);if (row.effectiveTo !== null && Date.parse(time(row.effectiveTo)) <= Date.parse(String(row.effectiveFrom))) return invalid();
    if ((row.latitude === null) !== (row.longitude === null) || row.latitude !== null && (typeof row.latitude !== 'number' || !Number.isFinite(row.latitude) || Math.abs(row.latitude) > 90 || typeof row.longitude !== 'number' || !Number.isFinite(row.longitude) || Math.abs(row.longitude) > 180)) return invalid();
    if (!row.operatingHours || typeof row.operatingHours !== 'object' || Array.isArray(row.operatingHours)) return invalid();for (const [day, intervals] of Object.entries(row.operatingHours)) if (!['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'].includes(day) || !Array.isArray(intervals) || intervals.length > 2 || intervals.some(hour => typeof hour !== 'string' || !/^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-3]):[0-5][0-9]$/.test(hour))) return invalid();return row as PublicStation;
  });if (page.nextCursor !== null && (items.length !== 20 || page.nextCursor !== previous)) return invalid();return { items, nextCursor: page.nextCursor as string | null };
}
export function createPublicNetworkClient(ports = { fetch: (...args: Parameters<typeof fetch>) => fetch(...args), protocol: () => typeof location === 'undefined' ? '' : location.protocol }) {
  async function read<T>(path: 'coverage' | 'stations', query: URLSearchParams, parse: (value: unknown) => T, signal?: AbortSignal): Promise<T> {
    if (ports.protocol() !== 'https:') throw new PublicNetworkError('HTTPS_REQUIRED');let response: Response;
    try { response = await ports.fetch('/api/v1/public/network/' + path + '?' + query, { method: 'GET', credentials: 'omit', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: signal ?? AbortSignal.timeout(15000) }); } catch { throw new PublicNetworkError('NETWORK_UNAVAILABLE'); }
    if (!response.ok) throw new PublicNetworkError(response.status === 400 ? 'VALIDATION_FAILED' : response.status === 429 ? 'RATE_LIMITED' : 'SOURCE_UNAVAILABLE');
    try { const raw = await response.text();if (response.status !== 200 || raw.length > 1048576 || response.headers.get('Cache-Control') !== 'no-store' || response.headers.get('X-Content-Type-Options') !== 'nosniff' || response.headers.get('Referrer-Policy') !== 'no-referrer' || !uuid(response.headers.get('X-Request-Id')) || !response.headers.get('Content-Type')?.toLowerCase().startsWith('application/json')) return invalid();return parse(JSON.parse(raw)); } catch { return invalid(); }
  }
  const code = (value: string, service = false) => { if (!(service ? /^[A-Z0-9][A-Z0-9_-]{0,31}$/ : /^[A-Z0-9][A-Z0-9-]{0,31}$/).test(value)) throw new PublicNetworkError('VALIDATION_FAILED'); };
  return {
    coverage: (from: string, to: string, service: string, signal?: AbortSignal) => { code(from);code(to);code(service, true);return read('coverage', new URLSearchParams({ fromAreaCode: from, toAreaCode: to, serviceCode: service }), value => parsePublicDecision(value, service), signal); },
    stations: (area: string, service: string, after?: string, signal?: AbortSignal) => { if (area) code(area);if (service) code(service, true);if (after !== undefined && !uuid(after)) throw new PublicNetworkError('VALIDATION_FAILED');return read('stations', new URLSearchParams({ limit: '20', ...(area ? { areaCode: area } : {}), ...(service ? { serviceCode: service } : {}), ...(after ? { after } : {}) }), value => parsePublicStations(value, after), signal); },
  };
}
export const publicNetwork = createPublicNetworkClient();
