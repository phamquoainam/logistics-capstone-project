import * as SecureStore from 'expo-secure-store';

import type {
  CourierLinehaulConfirmRequest,
  CourierLinehaulScanRequest,
  CourierLinehaulTransportRequest,
} from '../api/courierNativeApi';
import { validCourierRouteReference } from '../../features/transport/courierTransportRouting';
import { courierOrigin } from '../api/courierOrigin';

export type PendingCourierLinehaulOperation =
  | {
      kind: 'SCAN';
      accountId: string;
      origin?: string;
      tripId: string;
      idempotencyKey: string;
      etag: string;
      body: CourierLinehaulScanRequest;
    }
  | {
      kind: 'CONFIRM';
      accountId: string;
      origin?: string;
      tripId: string;
      idempotencyKey: string;
      etag: string;
      body: CourierLinehaulConfirmRequest;
    }
  | {
      kind: 'DEPART';
      accountId: string;
      origin?: string;
      tripId: string;
      idempotencyKey: string;
      etag: string;
      body: CourierLinehaulTransportRequest;
    }
  | {
      kind: 'ARRIVE';
      accountId: string;
      origin?: string;
      tripId: string;
      idempotencyKey: string;
      etag: string;
      body: CourierLinehaulTransportRequest;
    };

export interface CourierLinehaulOperationStore {
  getPending(): Promise<PendingCourierLinehaulOperation | null>;
  setPending(operation: PendingCourierLinehaulOperation): Promise<void>;
  clearPending(): Promise<void>;
}

const PENDING_OPERATION_KEY = 'argopost.courier.linehaul.pending.v1';
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const ETAG_PATTERN = /^"i[1-9][0-9]*"$/;

function isNonzeroUuid(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    UUID_PATTERN.test(value) &&
    value !== '00000000-0000-0000-0000-000000000000'
  );
}

function isPendingOperation(value: unknown): value is PendingCourierLinehaulOperation {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const record = value as Record<string, unknown>;
  if (
    !isNonzeroUuid(record.accountId) ||
    !isNonzeroUuid(record.tripId) ||
    !isNonzeroUuid(record.idempotencyKey) ||
    typeof record.etag !== 'string' ||
    !ETAG_PATTERN.test(record.etag) ||
    !record.body ||
    typeof record.body !== 'object' ||
    Array.isArray(record.body)
  ) {
    return false;
  }

  const body = record.body as Record<string, unknown>;
  const routed = Object.hasOwn(body, 'routing');
  if (Object.keys(record).length !== (routed ? 7 : 6)) return false;
  if (routed) {
    if (typeof record.origin !== 'string' || !validCourierRouteReference(body.routing)) return false;
    try { if (courierOrigin(record.origin) !== record.origin) return false; }
    catch { return false; }
  } else if (Object.hasOwn(record, 'origin')) {
    return false;
  }
  if (record.kind === 'SCAN') {
    if (Object.keys(body).length !== (routed ? 3 : 2)) return false;
    return (
      (body.kind === 'SEAL' && isNonzeroUuid(body.value)) ||
      (body.kind === 'PARCEL' &&
        typeof body.value === 'string' &&
        /^AP-P-[0-9a-f]{32}$/.test(body.value))
    );
  }

  if (record.kind === 'DEPART' || record.kind === 'ARRIVE') {
    return Object.keys(body).length === (routed ? 1 : 0);
  }

  return (
    record.kind === 'CONFIRM' &&
    body.vehicleChecked === true &&
    body.loadChecked === true &&
    Object.keys(body).length === (routed ? 3 : 2)
  );
}

async function requireSecureStore(): Promise<void> {
  if (!(await SecureStore.isAvailableAsync())) {
    throw new Error('LINEHAUL_SECURE_STORAGE_UNAVAILABLE');
  }
}

export class ExpoCourierLinehaulOperationStore implements CourierLinehaulOperationStore {
  async getPending(): Promise<PendingCourierLinehaulOperation | null> {
    await requireSecureStore();
    const stored = await SecureStore.getItemAsync(PENDING_OPERATION_KEY);
    if (stored === null) return null;

    let parsed: unknown;
    try {
      parsed = JSON.parse(stored);
    } catch {
      throw new Error('LINEHAUL_PENDING_OPERATION_CORRUPT');
    }
    if (!isPendingOperation(parsed)) {
      throw new Error('LINEHAUL_PENDING_OPERATION_CORRUPT');
    }
    return parsed;
  }

  async setPending(operation: PendingCourierLinehaulOperation): Promise<void> {
    await requireSecureStore();
    if (!isPendingOperation(operation)) {
      throw new Error('LINEHAUL_PENDING_OPERATION_INVALID');
    }
    await SecureStore.setItemAsync(PENDING_OPERATION_KEY, JSON.stringify(operation), {
      keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
    });
  }

  async clearPending(): Promise<void> {
    await requireSecureStore();
    await SecureStore.deleteItemAsync(PENDING_OPERATION_KEY);
  }
}
