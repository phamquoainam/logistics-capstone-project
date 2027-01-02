import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { completionInstant, validCompletionReference, type CourierCompletionReference } from '../delivery/courierDeliveryCompletion';

export type HandbackParcel = Readonly<{ parcelId: string; assignmentId: string; assignmentVersion: number }>;
export type HandbackSelection = Readonly<{
  stationId: string; stationVersion: number; requestId: string; requestVersion: 1;
  parcels: readonly HandbackParcel[];
}>;
export type HandbackPage = Readonly<{ items: readonly HandbackSelection[]; nextAfter: string | null }>;
export type HandbackConfirmation = Readonly<{ confirmationId: string; confirmedAt: string }>;
export type HandbackCommand = Readonly<{
  origin: string; courierId: string; selection: HandbackSelection; key: string; confirmed: true;
}>;
export type HandbackRequestCommand = Readonly<{
  origin: string; courierId: string; siteId: string; selected: Readonly<CourierCompletionReference>; key: string;
  codParcelIds?: readonly string[];
}>;

export function handbackRequestEnvelope(original: HandbackRequestCommand) {
  const { selected, siteId, courierId, key } = original;
  if (!validCompletionReference(selected) || !deliveryUuid(siteId) || !deliveryUuid(courierId) || !deliveryUuid(key)) invalid();
  const ids = original.codParcelIds;
  if (ids !== undefined && (!Array.isArray(ids) || !ids.includes(selected.parcelId)
    || !ids.every(deliveryUuid) || new Set(ids).size !== ids.length)) invalid();
  return { path: `/api/v1/courier/delivery-assignments/${selected.assignmentId}/parcels/${selected.parcelId}/handback-request`,
    headers: { 'Idempotency-Key': key, 'If-Match': `"${selected.assignmentVersion}"` },
    body: JSON.stringify({ siteId, shipmentId: selected.shipmentId }) };
}

export function handbackRequested(value: unknown, original: HandbackRequestCommand, stationVersion: number): HandbackSelection {
  const saved = selection(value, original.siteId, stationVersion);
  const expected = original.selected;
  const ids = new Set(original.codParcelIds ?? [expected.parcelId]);
  if (!ids.has(expected.parcelId) || saved.parcels.length !== ids.size || saved.parcels.some(parcel =>
    !ids.has(parcel.parcelId) || parcel.assignmentId !== expected.assignmentId || parcel.assignmentVersion !== expected.assignmentVersion)
    || ids.has(saved.requestId) || [original.key, original.courierId, original.siteId, expected.shipmentId, expected.assignmentId].includes(saved.requestId)) invalid();
  return saved;
}

function invalid(): never { throw new Error('INVALID_HANDBACK'); }

function fields(value: unknown, names: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)
    || Object.keys(value).length !== names.length || !names.every(name => Object.hasOwn(value, name))) invalid();
  return value as Record<string, unknown>;
}

function version(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 1) invalid();
  return value;
}

function selection(value: unknown, site: string, expectedVersion: number, seen = new Set<string>()): HandbackSelection {
  const row = fields(value, ['stationId', 'stationVersion', 'requestId', 'requestVersion', 'parcels']);
  const { requestId, stationId, requestVersion } = row;
  const stationVersion = version(row.stationVersion);
  if (!deliveryUuid(stationId) || site !== stationId || stationVersion !== expectedVersion
    || !deliveryUuid(requestId) || requestVersion !== 1 || !Array.isArray(row.parcels) || !row.parcels.length) invalid();
  const parcels = row.parcels.map((entry: unknown) => {
    const parcel = fields(entry, ['parcelId', 'assignmentId', 'assignmentVersion']);
    const { parcelId, assignmentId } = parcel;
    if (!deliveryUuid(parcelId) || !deliveryUuid(assignmentId) || seen.has(parcelId)) invalid();
    seen.add(parcelId);
    return Object.freeze({ parcelId, assignmentId, assignmentVersion: version(parcel.assignmentVersion) });
  });
  return Object.freeze({ stationId, stationVersion, requestId, requestVersion, parcels: Object.freeze(parcels) });
}

export function handbackPage(value: unknown, site: string, siteVersion: number, after: string | null): HandbackPage {
  const page = fields(value, ['items', 'nextAfter']);
  if (!deliveryUuid(site) || !Number.isSafeInteger(siteVersion) || siteVersion < 1 || (after !== null && !deliveryUuid(after))
    || !Array.isArray(page.items) || page.items.length > 10) invalid();
  let previous = after;
  const parcelIds = new Set<string>();
  const items = page.items.map((item: unknown) => {
    const row = selection(item, site, siteVersion, parcelIds);
    if (previous !== null && row.requestId <= previous) invalid();
    previous = row.requestId;
    return row;
  });
  const { nextAfter } = page;
  if (nextAfter !== null && (!deliveryUuid(nextAfter) || items.length !== 10 || nextAfter !== previous)) invalid();
  return Object.freeze({ items: Object.freeze(items), nextAfter });
}

export function handbackEnvelope(original: HandbackCommand) {
  const { key, courierId, confirmed, selection: input } = original;
  const { requestId, stationId, requestVersion, stationVersion, parcels } = selection(input, input.stationId, input.stationVersion);
  if (confirmed !== true || !deliveryUuid(key) || !deliveryUuid(courierId)) invalid();
  return {
    path: `/api/v1/courier/sites/${stationId}/handbacks/${requestId}/confirmation`,
    headers: { 'Idempotency-Key': key, 'If-Match': `"${requestVersion}"` },
    body: JSON.stringify({ stationVersion, parcels, confirmed }),
  };
}

export function handbackConfirmation(value: unknown, original: HandbackCommand): HandbackConfirmation {
  const { confirmationId, confirmedAt } = fields(value, ['confirmationId', 'confirmedAt']);
  const { stationId, requestId, parcels } = original.selection;
  if (!deliveryUuid(confirmationId) || !completionInstant(confirmedAt)
    || [original.courierId, original.key, stationId, requestId].includes(confirmationId)
    || parcels.some(p => p.parcelId === confirmationId || p.assignmentId === confirmationId)) invalid();
  return Object.freeze({ confirmationId, confirmedAt });
}
