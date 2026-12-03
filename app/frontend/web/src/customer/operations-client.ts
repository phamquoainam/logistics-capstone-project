import { createStaffClient } from './staff-client';
import { customerClient, CustomerApiError } from './client';
import type { StationScan, CarrierStationView } from './client';
import type { StationOperationsClient } from './StationOperations';
import { parseIntakeHistory } from './station-history';
import { parseInventoryItem, parseInventoryPage } from './station-inventory';
import { parseSortingItem, parseSortingPage, parseSortingHistory, parseSortingResult } from './station-sorting';
import type { SortingItem } from './station-sorting';

const session = createStaffClient({ fetch: (...args) => fetch(...args), now: () => Date.now(), lock: work => navigator.locks ? navigator.locks.request('argopost.ops.session', work) : Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER')) }, 'OPERATIONS');
const sites = new Map<string, string>();
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const uuid = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const invalid = () => new CustomerApiError('RESPONSE_INVALID');
function path(code: string, suffix: string) { const id = sites.get(code); if (!id) throw new CustomerApiError('AUTHORITY_REQUIRED'); return 'ops/sites/' + id + suffix; }
function view(value: unknown, code: string, id?: string): CarrierStationView { return customerClient.parseCarrierStationView(value, code, id); }
const station: StationOperationsClient = {
  listStations: () => session.operationsRequest('ops/sites', value => {
    if (!object(value) || Object.keys(value).length !== 1 || !Array.isArray(value.sites) || value.sites.length > 1000) throw invalid();
    const next = new Map<string, string>(), result: { code: string }[] = [];
    for (const site of value.sites) {
      if (!object(site) || Object.keys(site).length !== 9 || !uuid(site.id) || typeof site.code !== 'string' || !/^[A-Z0-9-]{1,32}$/.test(site.code) || typeof site.name !== 'string' || !site.name || !['STATION', 'HUB'].includes(String(site.type)) || site.state !== 'ACTIVE' || !Number.isSafeInteger(site.version) || Number(site.version) < 1 || !Array.isArray(site.capabilities) || !site.capabilities.every(v => ['SITE_READ', 'STATION_INTAKE'].includes(String(v))) || typeof site.effectiveFrom !== 'string' || !Number.isFinite(Date.parse(site.effectiveFrom)) || site.effectiveTo !== null && (typeof site.effectiveTo !== 'string' || !Number.isFinite(Date.parse(site.effectiveTo))) || next.has(site.code)) throw invalid();
      next.set(site.code, site.id); if (site.type === 'STATION') result.push({ code: site.code });
    }
    sites.clear(); next.forEach((id, code) => sites.set(code, id)); return result;
  }),
  lookupStationParcel: (code, barcode) => { if (!/^AP-P-[a-f0-9]{32}$/.test(barcode)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/parcels/' + barcode), v => view(v, code)); },
  readStationShipment: (code, id) => { if (!uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/shipments/' + id), v => view(v, code, id)); },
  readStationHistory: (code, id) => { if (!uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/shipments/' + id + '/intake-receipt'), v => parseIntakeHistory(v, code, id, session.getSnapshot().subject?.accountId)); },
  scanStationParcel: (code, barcode, key) => session.operationsRequest(path(code, '/scans'), value => {
    if (!object(value) || Object.keys(value).length !== 6 || !uuid(value.id) || !uuid(value.shipmentId) || !uuid(value.parcelId) || value.stationCode !== code || value.barcode !== barcode || typeof value.scannedAt !== 'string' || !Number.isFinite(Date.parse(value.scannedAt))) throw invalid(); return value as StationScan;
  }, 'POST', { barcode }, key),
  acceptStationShipment: (code, id, scanIds, version, key) => {
    if (!uuid(id) || ![0, 1].includes(version) || !scanIds.length || scanIds.length > 5 || !scanIds.every(uuid) || new Set(scanIds).size !== scanIds.length) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/shipments/' + id + '/acceptance'), value => { const v = view(value, code, id); if (v.cargo.handling.state !== 'AT_STATION') throw invalid(); return v; }, 'POST', { scanIds, inspection: 'MATCHED' }, key, version);
  },
  stationReceipt: (code, key) => { if (!uuid(key)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/receipts/' + key), value => {
    if (!object(value) || Object.keys(value).length !== 4 || !['SCAN', 'ACCEPT'].includes(String(value.operation)) || !uuid(value.targetId) || !uuid(value.shipmentId) || value.outcome !== 'COMMITTED') throw invalid(); return value as { operation: 'SCAN' | 'ACCEPT'; targetId: string; shipmentId: string; outcome: 'COMMITTED' };
  }); },
  downloadPilotLabel: (id, code) => { const site = code && sites.get(code); if (!site || !uuid(id)) return Promise.reject(new CustomerApiError('AUTHORITY_REQUIRED')); return session.operationsLabel(site, id); },
  logout: async () => { try { await session.logout(); } finally { sites.clear(); } },
};
session.subscribe(() => { if (session.getSnapshot().status !== 'authenticated') sites.clear(); });
export const operationsClient = {
  listSorting: (code: string, barcode?: string, after?: string, limit = 25) => {
    const site = sites.get(code); if (!site || barcode !== undefined && !/^AP-P-[a-f0-9]{32}$/.test(barcode) || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (barcode) query.set('barcode', barcode); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/sorting?' + query), v => parseSortingPage(v, site, code, limit, after, barcode));
  },
  readSorting: (code: string, parcel: string) => {
    const site = sites.get(code); if (!site || !uuid(parcel)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/sorting/' + parcel), v => parseSortingItem(v, site, code, parcel));
  },
  sortingHistory: (code: string, parcel: string, before?: number, limit = 25) => {
    const site = sites.get(code); if (!site || !uuid(parcel) || before !== undefined && (!Number.isSafeInteger(before) || before < 1) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (before !== undefined) query.set('beforeVersion', String(before));
    return session.operationsRequest(path(code, '/sorting/' + parcel + '/history?' + query), v => parseSortingHistory(v, site, code, parcel, limit, before));
  },
  confirmSorting: (code: string, item: SortingItem, reason: string | null, key: string) => {
    const site = sites.get(code), version = item.currentDecision?.version ?? 0;
    if (!site || item.siteId !== site || item.stationCode !== code || !uuid(key)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const r = item.proposedRoute, body = { parcelId: item.parcelId, handlingVersion: item.handlingVersion, route: { destinationSiteId: r.destinationSiteId, destinationSiteVersion: r.destinationSiteVersion, originSiteVersion: r.originSiteVersion, linkId: r.linkId, linkVersion: r.linkVersion }, reason };
    return session.operationsRequest(path(code, '/sorting-decisions'), v => parseSortingResult(v, site, code, key, session.getSnapshot().subject?.accountId, item.parcelId, version), 'POST', body, key, version);
  },
  sortingCommand: (code: string, key: string, parcel?: string, expected?: number) => {
    const site = sites.get(code); if (!site || !uuid(key) || parcel !== undefined && !uuid(parcel)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/commands/' + key), v => parseSortingResult(v, site, code, key, session.getSnapshot().subject?.accountId, parcel, expected));
  },
  listInventory: (code: string, barcode?: string, after?: string, limit = 25) => {
    const siteId = sites.get(code);
    if (!siteId || barcode !== undefined && !/^AP-P-[a-f0-9]{32}$/.test(barcode) || after !== undefined && !uuid(after) || !Number.isInteger(limit) || limit < 1 || limit > 100) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (barcode) query.set('barcode', barcode); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/inventory?' + query.toString()), value => parseInventoryPage(value, siteId, code, limit, after, barcode));
  },
  readInventory: (code: string, parcelId: string) => {
    const siteId = sites.get(code); if (!siteId || !uuid(parcelId)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/inventory/' + parcelId), value => parseInventoryItem(value, siteId, code, parcelId));
  }, ...station, initialize: session.initialize, subscribe: session.subscribe, getSnapshot: session.getSnapshot, login: session.login, accept: session.accept };
