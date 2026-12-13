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
  clearPending(expected: PendingCourierIncident): Promise<void>;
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
export function samePendingIncident(current: PendingCourierIncident | null, expected: PendingCourierIncident): boolean {
  if (!validPendingCourierIncident(current) || !validPendingCourierIncident(expected)) return false;
  // Each validated protocol has a single legal wire view. A current login can
  // re-admit the same original, but cannot change its recorded provenance.
  return current.schemaVersion === expected.schemaVersion && current.origin === expected.origin
    && current.originalKey === expected.originalKey && current.accountId === expected.accountId
    && current.securityVersion === expected.securityVersion && current.tripId === expected.tripId
    && current.tripVersion === expected.tripVersion && current.siteIds[0] === expected.siteIds[0]
    && current.siteIds[1] === expected.siteIds[1] && current.input.assignmentId === expected.input.assignmentId
    && current.input.assignmentVersion === expected.input.assignmentVersion && current.input.type === expected.input.type
    && current.input.reason === expected.input.reason;
}
async function readPending(): Promise<PendingCourierIncident | null> {
  await available();
  const raw = await SecureStore.getItemAsync(KEY);
  if (raw === null) return null;
  let value: unknown;
  try { if (raw.length > 16384) throw new Error(); value = JSON.parse(raw); }
  catch { throw new Error('INCIDENT_PENDING_CORRUPT'); }
  if (!validPendingCourierIncident(value)) throw new Error('INCIDENT_PENDING_CORRUPT');
  return value;
}

// Every mount shares this slot. Keep compare and change together without
// holding a lock across an authentication, history or command request.
let tail = Promise.resolve();
function ordered<T>(work: () => Promise<T>): Promise<T> {
  const result = tail.then(work);
  tail = result.then(() => undefined, () => undefined);
  return result;
}
/** Reason is private intent in device-only protected storage, never diagnostics. */
export class ExpoCourierIncidentStore implements CourierIncidentStore {
  getPending(): Promise<PendingCourierIncident | null> {
    return ordered(readPending);
  }
  async setPending(value: PendingCourierIncident): Promise<void> {
    if (!validPendingCourierIncident(value)) throw new Error('INCIDENT_PENDING_CORRUPT');
    const raw = JSON.stringify(value);
    if (raw.length > 16384) throw new Error('INCIDENT_PENDING_CORRUPT');
    await ordered(async () => {
      if (await readPending()) throw new Error('INCIDENT_PENDING_MUST_BE_RECOVERED');
      try { await SecureStore.setItemAsync(KEY, raw, { keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY }); }
      catch { throw new Error('INCIDENT_SECURE_STORAGE_WRITE_FAILED'); }
    });
  }
  async clearPending(expected: PendingCourierIncident): Promise<void> {
    await ordered(async () => {
      if (!samePendingIncident(await readPending(), expected)) throw new Error('INCIDENT_PENDING_CHANGED');
      await SecureStore.deleteItemAsync(KEY);
    });
  }
}
