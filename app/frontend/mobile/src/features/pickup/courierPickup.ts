import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { completionInstant, parseCourierAddress, type CourierDeliveryAddress } from '../delivery/courierDeliveryCompletion';
import { releaseVersion } from '../delivery/courierDeliveryRelease';

export interface PickupSelection {
  assignmentId: string;
  assignmentVersion: number;
  stationId: string;
  slot: { start: string; end: string; zone: string };
  parcelCount: number;
  state: 'OPEN';
}

export interface PickupDetail extends PickupSelection {
  shipmentId: string;
  parcels: { parcelId: string; scanId: string | null }[];
  pickupAddress: CourierDeliveryAddress;
}

function invalid(): never { throw new Error('INVALID_PICKUP_RESPONSE'); }

function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== keys.length || !keys.every(key => Object.hasOwn(value, key))) invalid();
}

const selectionKeys = ['assignmentId', 'assignmentVersion', 'stationId', 'slot', 'parcelCount', 'state'];

function selection(value: Record<string, unknown>): PickupSelection {
  if (!deliveryUuid(value.assignmentId) || !releaseVersion(value.assignmentVersion)
    || !deliveryUuid(value.stationId) || !releaseVersion(value.parcelCount) || value.state !== 'OPEN') invalid();
  exact(value.slot, ['start', 'end', 'zone']);
  const { start, end, zone } = value.slot;
  if (!completionInstant(start) || !completionInstant(end) || Date.parse(start) >= Date.parse(end)
    || typeof zone !== 'string' || !zone || zone !== zone.trim()) invalid();
  try { new Intl.DateTimeFormat('vi-VN', { timeZone: zone }); } catch { invalid(); }
  return { assignmentId: value.assignmentId, assignmentVersion: value.assignmentVersion,
    stationId: value.stationId, slot: { start, end, zone }, parcelCount: value.parcelCount, state: 'OPEN' };
}

export function validPickupSelection(value: unknown): value is PickupSelection {
  try {
    exact(value, selectionKeys);
    selection(value);
    return true;
  } catch { return false; }
}

/** Project only the approved fields. A detail response can never be passed as a list selection. */
export function parsePickupDetail(value: unknown, expected: PickupSelection): PickupDetail {
  if (!validPickupSelection(expected)) invalid();
  exact(value, [...selectionKeys, 'shipmentId', 'parcels', 'pickupAddress']);
  const actual = selection(value);
  if (actual.assignmentId !== expected.assignmentId || actual.assignmentVersion !== expected.assignmentVersion
    || actual.stationId !== expected.stationId || actual.parcelCount !== expected.parcelCount
    || actual.slot.start !== expected.slot.start || actual.slot.end !== expected.slot.end || actual.slot.zone !== expected.slot.zone
    || !deliveryUuid(value.shipmentId) || !Array.isArray(value.parcels) || value.parcels.length !== actual.parcelCount) invalid();
  const ids = new Set<string>(), scans = new Set<string>();
  const parcels = value.parcels.map(item => {
    exact(item, ['parcelId', 'scanId']);
    const { parcelId, scanId } = item;
    if (!deliveryUuid(parcelId) || ids.has(parcelId)) invalid();
    ids.add(parcelId);
    if (scanId !== null) {
      if (!deliveryUuid(scanId) || scans.has(scanId)) invalid();
      scans.add(scanId);
    }
    return { parcelId, scanId };
  });
  let pickupAddress: CourierDeliveryAddress;
  try { pickupAddress = parseCourierAddress(value.pickupAddress); } catch { invalid(); }
  if (Object.values(pickupAddress).some(field => field.trim() !== field)) invalid();
  return { ...actual, shipmentId: value.shipmentId, parcels, pickupAddress };
}
