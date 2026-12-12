import * as SecureStore from 'expo-secure-store';
import { courierOrigin } from '../api/courierOrigin';
import { deliveryUuid } from '../../features/delivery/courierDeliveryAssignments';
import { incidentVersion, validIncidentInput, type CourierIncidentInput } from '../../features/incidents/courierLinehaulIncidents';

interface PendingCourierIncidentFields {
  origin: string;
  accountId: string;
  securityVersion: number;
  siteIds: [string, string];
  tripId: string;
  tripVersion: number;
  originalKey: string;
  input: CourierIncidentInput;
}
export type PendingCourierIncident = PendingCourierIncidentFields & (
  { schemaVersion: 'LINEHAUL_INCIDENT_PENDING_1' }
  | { schemaVersion: 'LINEHAUL_INCIDENT_PENDING_2'; view: 'INCIDENT_HANDLING_2' });
export interface CourierIncidentStore {
  getPending(): Promise<PendingCourierIncident | null>;
  setPending(value: PendingCourierIncident): Promise<void>;
  clearPending(): Promise<void>;
}
export function validPendingCourierIncident(value: unknown): value is PendingCourierIncident {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const row = value as Record<string, unknown>;
  const keys = ['schemaVersion', 'origin', 'accountId', 'securityVersion', 'siteIds', 'tripId', 'tripVersion', 'originalKey', 'input'];
  if (row.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_2') keys.push('view');
  if (Object.keys(row).length !== keys.length || !keys.every(key => Object.hasOwn(row, key))
    || !(row.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_1'
      || row.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_2' && row.view === 'INCIDENT_HANDLING_2')
    || !deliveryUuid(row.accountId) || !incidentVersion(row.securityVersion)
    || !deliveryUuid(row.tripId) || !incidentVersion(row.tripVersion) || !deliveryUuid(row.originalKey) || !validIncidentInput(row.input)
    || !Array.isArray(row.siteIds) || row.siteIds.length !== 2 || !row.siteIds.every(deliveryUuid) || row.siteIds[0] === row.siteIds[1]) return false;
  try { return typeof row.origin === 'string' && row.origin.length <= 200 && courierOrigin(row.origin) === row.origin; }
  catch { return false; }
}
// One slot retains unresolved v1 intent during an explicit v2 upgrade. Never
// migrate its key/input/version or hide it behind a second protocol-specific key.
// Separate key preserves every existing SCAN/CONFIRM/DEPART/ARRIVE operation.
const KEY = 'argopost.courier.linehaul.incident.pending.v1';
async function available() {
  if (!await SecureStore.isAvailableAsync()) throw new Error('INCIDENT_SECURE_STORAGE_UNAVAILABLE');
}
/** Reason is private intent in device-only protected storage, never diagnostics. */
export class ExpoCourierIncidentStore implements CourierIncidentStore {
  async getPending(): Promise<PendingCourierIncident | null> {
    await available(); const raw = await SecureStore.getItemAsync(KEY);
    if (raw === null) return null;
    let value: unknown;
    try { if (raw.length > 16384) throw new Error(); value = JSON.parse(raw); }
    catch { throw new Error('INCIDENT_PENDING_CORRUPT'); }
    if (!validPendingCourierIncident(value)) throw new Error('INCIDENT_PENDING_CORRUPT');
    return value;
  }
  async setPending(value: PendingCourierIncident): Promise<void> {
    await available();
    if (!validPendingCourierIncident(value)) throw new Error('INCIDENT_PENDING_CORRUPT');
    const raw = JSON.stringify(value);
    if (raw.length > 16384) throw new Error('INCIDENT_PENDING_CORRUPT');
    try { await SecureStore.setItemAsync(KEY, raw, { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY }); }
    catch { throw new Error('INCIDENT_SECURE_STORAGE_WRITE_FAILED'); }
  }
  async clearPending(): Promise<void> { await available(); await SecureStore.deleteItemAsync(KEY); }
}
