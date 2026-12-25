import { CustomerApiError } from './client';
import type { ReturnApprovalSelection } from './return-handover';

export type ReturnPlanSelection = ReturnApprovalSelection & { shipmentId: string };
export type ReturnPlanRoute = { destinationSiteId: string; linkId: string; linkVersion: number; originSiteVersion: number; destinationSiteVersion: number };
export type ReturnPlanItem = { parcelId: string; decisionId: string; decisionVersion: number; handlingVersion: number };
export type ReturnPlanParcel = { parcelId: string; handlingVersion: number; expectedVersion: number; decisionId: string | null; decisionVersion: number | null; allocated: boolean; canWrite: boolean };
type ManifestRow = { id: string; code: string; version: number; state: 'DRAFT' | 'SEALED'; itemCount: number };
export type ReturnPlanView = { returnId: string; returnVersion: 2; shipmentId: string; stationCode: string;
  route: { reference: ReturnPlanRoute; destinationCode: string; serviceCode: string }; parcels: ReturnPlanParcel[];
  manifests: ManifestRow[]; nextAfter: string | null; canCreateManifest: boolean;
  manifest: Omit<ManifestRow, 'itemCount'> & { items: ReturnPlanItem[]; sealId: string | null; canSeal: boolean } | null;
  trip: { id: string; code: string; version: number; state: string } | null; drivers: { id: string; displayName: string }[] };
export type ReturnPlanInput = { operation: 'SORT'; input: { parcelId: string; handlingVersion: number; route: ReturnPlanRoute } }
  | { operation: 'MANIFEST_CREATE' | 'MANIFEST_SEAL'; input: { manifestId: string | null; route: ReturnPlanRoute; items: ReturnPlanItem[] } }
  | { operation: 'TRIP_CREATE'; input: { manifestId: string; manifestVersion: number; sealId: string; driverId: string } };
export type ReturnPlanCommand = ReturnPlanSelection & { key: string; version: number; command: ReturnPlanInput };
export type ReturnPlanReceipt = { returnId: string; returnVersion: 2; shipmentId: string; operation: ReturnPlanInput['operation']; targetId: string; targetVersion: number; state: string };
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const id = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const count = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) >= 0;
const positive = (v: unknown): v is number => count(v) && v > 0;
const code = (v: unknown): v is string => typeof v === 'string' && /^[A-Z0-9][A-Z0-9_-]{0,63}$/.test(v);
function object(v: unknown, keys: string[]): Record<string, unknown> {
  if (!v || typeof v !== 'object' || Array.isArray(v) || Object.keys(v).length !== keys.length || !keys.every(k => Object.hasOwn(v, k))) return invalid();
  return v as Record<string, unknown>;
}
function rows(v: unknown, max: number): unknown[] { if (!Array.isArray(v) || v.length > max) return invalid(); return v; }
function unique(v: string[]) { if (new Set(v).size !== v.length) invalid(); }
function route(v: unknown): ReturnPlanRoute {
  const r = object(v, ['destinationSiteId','linkId','linkVersion','originSiteVersion','destinationSiteVersion']);
  if (!id(r.destinationSiteId) || !id(r.linkId) || !positive(r.linkVersion) || !positive(r.originSiteVersion) || !positive(r.destinationSiteVersion)) return invalid();
  return r as ReturnPlanRoute;
}
function item(v: unknown): ReturnPlanItem {
  const r = object(v, ['parcelId','decisionId','decisionVersion','handlingVersion']);
  if (!id(r.parcelId) || !id(r.decisionId) || !positive(r.decisionVersion) || r.handlingVersion !== 1) return invalid();
  return r as ReturnPlanItem;
}
function manifest(v: unknown): ManifestRow {
  const r = object(v, ['id','code','version','state','itemCount']);
  if (!id(r.id) || typeof r.code !== 'string' || !/^AP-M-[a-f0-9]{32}$/.test(r.code) || !positive(r.version)
      || !['DRAFT','SEALED'].includes(String(r.state)) || !positive(r.itemCount)) return invalid();
  return r as ManifestRow;
}
export function validReturnPlanSelection(s: ReturnPlanSelection): boolean { return !!s && [s.accountId,s.stationId,s.returnId,s.shipmentId].every(id); }
export function validReturnPlanCommand(c: ReturnPlanCommand): boolean {
  if (!c || !validReturnPlanSelection(c) || !id(c.key) || !count(c.version) || c.version >= Number.MAX_SAFE_INTEGER) return false;
  try {
    const v = c.command.input;
    switch (c.command.operation) {
      case 'SORT': {
        const r = object(v, ['parcelId','handlingVersion','route']); route(r.route);
        return id(r.parcelId) && r.handlingVersion === 1;
      }
      case 'MANIFEST_CREATE': case 'MANIFEST_SEAL': {
        const r = object(v, ['manifestId','route','items']); route(r.route);
        const items = rows(r.items, 200).map(item); unique(items.map(i => i.parcelId));
        return items.length > 0 && (c.command.operation === 'MANIFEST_CREATE' ? r.manifestId === null && c.version === 0 : id(r.manifestId) && c.version > 0);
      }
      case 'TRIP_CREATE': {
        const r = object(v, ['manifestId','manifestVersion','sealId','driverId']);
        return c.version === 0 && id(r.manifestId) && positive(r.manifestVersion) && id(r.sealId) && id(r.driverId);
      }
      default: return false;
    }
  } catch { return false; }
}
export function parseReturnPlan(value: unknown, expected: ReturnPlanSelection): ReturnPlanView {
  const r = object(value, ['returnId','returnVersion','shipmentId','stationCode','route','parcels','manifests','nextAfter','canCreateManifest','manifest','trip','drivers']);
  if (!validReturnPlanSelection(expected) || r.returnId !== expected.returnId || r.shipmentId !== expected.shipmentId || r.returnVersion !== 2 || !code(r.stationCode)
      || typeof r.canCreateManifest !== 'boolean' || r.nextAfter !== null && !id(r.nextAfter)) return invalid();
  const proposed = object(r.route, ['reference','destinationCode','serviceCode']);
  if (!code(proposed.destinationCode) || !code(proposed.serviceCode)) return invalid(); route(proposed.reference);
  const parcels = rows(r.parcels, 200).map(v => {
    const p = object(v, ['parcelId','handlingVersion','expectedVersion','decisionId','decisionVersion','allocated','canWrite']);
    if (!id(p.parcelId) || p.handlingVersion !== 1 || !count(p.expectedVersion) || p.expectedVersion >= Number.MAX_SAFE_INTEGER
        || typeof p.allocated !== 'boolean' || typeof p.canWrite !== 'boolean'
        || (p.decisionId === null ? p.decisionVersion !== null : !id(p.decisionId) || !positive(p.decisionVersion) || p.decisionVersion !== p.expectedVersion)) return invalid();
    return p as ReturnPlanParcel;
  });
  if (!parcels.length) return invalid(); unique(parcels.map(p => p.parcelId));
  const manifests = rows(r.manifests, 50).map(manifest); unique(manifests.map(m => m.id));
  if (r.manifest !== null) {
    const m = object(r.manifest, ['id','code','version','state','items','sealId','canSeal']);
    const items = rows(m.items, 200).map(item); unique(items.map(i => i.parcelId));
    manifest({ id: m.id, code: m.code, version: m.version, state: m.state, itemCount: items.length });
    if (typeof m.canSeal !== 'boolean' || (m.state === 'SEALED' ? !id(m.sealId) : m.sealId !== null)
        || items.map(i => i.parcelId).sort().join() !== parcels.map(p => p.parcelId).sort().join()) return invalid();
  }
  if (r.trip !== null) {
    const t = object(r.trip, ['id','code','version','state']);
    if (!id(t.id) || typeof t.code !== 'string' || !/^AP-T-[a-f0-9]{32}$/.test(t.code) || !positive(t.version)
        || !['ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING','RECEIVED'].includes(String(t.state)) || r.manifest === null) return invalid();
  }
  const drivers = rows(r.drivers, 50).map(v => {
    const d = object(v, ['id','displayName']);
    if (!id(d.id) || typeof d.displayName !== 'string' || !d.displayName.trim() || d.displayName.length > 200) return invalid();
    return d as { id: string; displayName: string };
  }); unique(drivers.map(d => d.id));
  return { ...r, parcels, manifests, drivers } as ReturnPlanView;
}
export function parseReturnPlanReceipt(value: unknown, command: ReturnPlanCommand): ReturnPlanReceipt {
  const r = object(value, ['returnId','returnVersion','shipmentId','operation','targetId','targetVersion','state']);
  if (!validReturnPlanCommand(command) || r.returnId !== command.returnId || r.shipmentId !== command.shipmentId || r.returnVersion !== 2
      || r.operation !== command.command.operation || !id(r.targetId) || r.targetVersion !== command.version + 1
      || r.state !== ({ SORT: 'SORTED', MANIFEST_CREATE: 'DRAFT', MANIFEST_SEAL: 'SEALED', TRIP_CREATE: 'ASSIGNED' })[command.command.operation]
      || command.command.operation === 'MANIFEST_SEAL' && r.targetId !== command.command.input.manifestId) return invalid();
  return r as ReturnPlanReceipt;
}
