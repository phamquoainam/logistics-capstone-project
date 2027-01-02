import { CustomerApiError } from './client';
import { assignmentUuid, validAssignmentTime } from './delivery-assignments';

export type OperationsSite = {
  id: string; code: string; name: string; version: number; type: 'STATION' | 'HUB';
  capabilities: string[]; permissions?: string[]; until: number;
};

const rules = {
  station: ['STATION_INTAKE'],
  counter: ['STATION_INTAKE', 'FREIGHT_PAYMENT_RECORD'],
  inventory: ['STATION_INVENTORY_READ'],
  sorting: ['STATION_INVENTORY_READ', 'STATION_SORT_WRITE'],
  manifests: ['STATION_MANIFEST_READ'],
  transfers: ['TRANSFER_READ'],
  handovers: ['TRANSFER_READ', 'TRANSFER_HANDOVER'],
  'linehaul-incidents': ['TRANSFER_INCIDENT_READ'],
  'pickup-requests': ['PICKUP_ASSIGNMENT_READ'],
  'pickup-receiving': ['PICKUP_RECEIVING_READ'],
  'cashier-shifts': ['COD_CASHIER_ASSIGN'],
  'delivery-assignments': ['DELIVERY_ASSIGNMENT_READ'],
  'delivery-eligibility': ['STATION_INVENTORY_READ', 'RECEIVING_READ', 'DELIVERY_ELIGIBILITY_READ'],
  handbacks: ['STATION_HANDBACK_READ'],
  // Return approval and planning depend on separate case duties verified on current read.
  returns: [],
  receiving: ['RECEIVING_READ'],
};
export type OperationsScreen = keyof typeof rules;
export const operationsScreens = Object.keys(rules) as OperationsScreen[];

export function hasOperationsAccess(site: OperationsSite, screen: OperationsScreen, now = Date.now()) {
  if (site.until <= now || !site.capabilities.includes('SITE_READ')) return false;
  // Legacy directories describe facilities only. Keep the existing server-authorized routes.
  if (site.permissions && !rules[screen].every(permission => site.permissions?.includes(permission))) return false;
  const station = site.type === 'STATION';
  const intake = station && site.capabilities.includes('STATION_INTAKE');
  const receiving = site.capabilities.includes('LINEHAUL_RECEIVING');
  switch (screen) {
    case 'station': case 'counter': return intake;
    case 'delivery-assignments': case 'returns': case 'handbacks': return station && receiving;
    case 'delivery-eligibility': case 'receiving': return receiving;
    case 'pickup-requests': case 'pickup-receiving': case 'cashier-shifts': return station;
    case 'linehaul-incidents': return true;
    default: return intake || receiving;
  }
}

const object = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value);
const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const instant = (value: unknown) => validAssignmentTime(value) ? Date.parse(value) : invalid();

export function parseOperationsSites(value: unknown, now = Date.now()): OperationsSite[] {
  if (!object(value) || Object.keys(value).length !== 1 || !Array.isArray(value.sites) || value.sites.length > 1000) return invalid();
  const ids = new Set<string>(), codes = new Set<string>();
  const rows: OperationsSite[] = [];
  const v2 = object(value.sites[0]) && Object.hasOwn(value.sites[0], 'permissions');
  for (const site of value.sites) {
    if (!object(site) || Object.keys(site).length !== (v2 ? 11 : 9) || !assignmentUuid(site.id) || ids.has(site.id)
      || typeof site.code !== 'string' || !/^[A-Z0-9-]{1,32}$/.test(site.code) || codes.has(site.code)
      || typeof site.name !== 'string' || !site.name.trim() || (site.type !== 'STATION' && site.type !== 'HUB')
      || site.state !== 'ACTIVE' || !Number.isSafeInteger(site.version) || Number(site.version) < 1
      || !Array.isArray(site.capabilities) || !site.capabilities.every(v => v === 'SITE_READ' || v === 'STATION_INTAKE' || v === 'LINEHAUL_RECEIVING')
      || new Set(site.capabilities).size !== site.capabilities.length) return invalid();
    ids.add(site.id);
    codes.add(site.code);
    const start = instant(site.effectiveFrom);
    const end = site.effectiveTo === null ? Infinity : instant(site.effectiveTo);
    if (end <= start) return invalid();
    let until = end;
    let permissions: string[] | undefined;
    if (v2) {
      if (!Array.isArray(site.permissions) || site.permissions.length > 128 || !site.permissions.includes('SITE_READ')
        || !site.permissions.every(p => typeof p === 'string' && /^[A-Z][A-Z0-9_]{0,79}$/.test(p))
        || new Set(site.permissions).size !== site.permissions.length) return invalid();
      permissions = site.permissions;
      until = Math.min(end, instant(site.permissionsUntil));
    }
    if (start <= now && now < until) rows.push({
      id: site.id, code: site.code, name: site.name, version: Number(site.version), type: site.type,
      capabilities: site.capabilities, permissions, until,
    });
  }
  return rows;
}

// A link may suggest a site, never supply the grant. Keep the old directory's initial choice until v2 is available.
export function initialSite(rows: readonly {code: string; permissions?: string[]}[], search = window.location.search) {
  const hints = new URLSearchParams(search).getAll('site');
  if (hints.length) return hints.length === 1 && rows.some(row => row.code === hints[0]) ? hints[0] : '';
  return rows.length === 1 || !rows[0]?.permissions ? rows[0]?.code ?? '' : '';
}

// Navigation carries a lookup hint only. Re-read the resource under the fresh directory grant.
export function linkedRecord(state: unknown, siteId?: string) {
  return siteId && object(state) && state.siteId === siteId && assignmentUuid(state.targetId) ? state.targetId : undefined;
}
