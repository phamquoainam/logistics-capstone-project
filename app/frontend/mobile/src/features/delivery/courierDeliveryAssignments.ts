export interface CourierDeliverySummary {
  id: string;
  siteId: string;
  courierId: string;
  version: number;
  state: 'ASSIGNED';
  parcelCount: number;
  updatedAt: string;
}

export interface CourierDeliveryPage {
  items: CourierDeliverySummary[];
  nextAfter: string | null;
}

export interface CourierDeliveryItem {
  binding: { parcelId: string; shipmentId: string };
  custodyVersion: number;
}

export interface CourierDeliveryLoad {
  assignment: Omit<CourierDeliverySummary, 'parcelCount'> & {
    items: CourierDeliveryItem[];
    createdAt: string;
  };
  labels: { parcelId: string; shipmentId: string; barcode: string }[];
}

export function deliveryUuid(value: unknown): value is string {
  return typeof value === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(value)
    && value !== '00000000-0000-0000-0000-000000000000';
}

function invalid(): never { throw new Error('INVALID_DELIVERY_ASSIGNMENT_RESPONSE'); }
function exact(value: unknown, keys: string[]): asserts value is Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) invalid();
  const actual = Object.keys(value);
  if (actual.length !== keys.length || keys.some(key => !actual.includes(key))) invalid();
}
function positive(value: unknown): value is number {
  return typeof value === 'number' && Number.isSafeInteger(value) && value > 0;
}
function timestamp(value: unknown): value is string {
  return typeof value === 'string' && Number.isFinite(Date.parse(value));
}
function identity(value: Record<string, unknown>): void {
  if (!deliveryUuid(value.id) || !deliveryUuid(value.siteId) || !deliveryUuid(value.courierId)
    || !positive(value.version) || value.state !== 'ASSIGNED' || !timestamp(value.updatedAt)) invalid();
}

export function parseCourierDeliveryPage(value: unknown, limit: number, after?: string): CourierDeliveryPage {
  exact(value, ['items', 'nextAfter']);
  if (!Array.isArray(value.items) || value.items.length > limit) invalid();
  let previous = after;
  for (const item of value.items) {
    exact(item, ['id', 'siteId', 'courierId', 'version', 'state', 'parcelCount', 'updatedAt']);
    identity(item);
    if (!positive(item.parcelCount) || previous !== undefined && String(item.id) <= previous) invalid();
    previous = String(item.id);
  }
  if (value.nextAfter !== null && (!deliveryUuid(value.nextAfter) || value.items.length !== limit
    || value.nextAfter !== previous)) invalid();
  return value as unknown as CourierDeliveryPage;
}

export function parseCourierDeliveryLoad(value: unknown, expectedId: string): CourierDeliveryLoad {
  exact(value, ['assignment', 'labels']);
  const assignment = value.assignment;
  exact(assignment, ['id', 'siteId', 'courierId', 'version', 'state', 'items', 'createdAt', 'updatedAt']);
  identity(assignment);
  if (assignment.id !== expectedId || !timestamp(assignment.createdAt)
    || Date.parse(String(assignment.updatedAt)) < Date.parse(assignment.createdAt)
    || !Array.isArray(assignment.items) || assignment.items.length === 0
    || !Array.isArray(value.labels) || value.labels.length !== assignment.items.length) invalid();
  const seen = new Set<string>();
  for (let index = 0; index < assignment.items.length; index++) {
    const item = assignment.items[index];
    exact(item, ['binding', 'custodyVersion']);
    exact(item.binding, ['parcelId', 'shipmentId']);
    const { parcelId, shipmentId } = item.binding;
    if (!deliveryUuid(parcelId) || !deliveryUuid(shipmentId) || seen.has(parcelId) || !positive(item.custodyVersion)) invalid();
    seen.add(parcelId);
    const label = value.labels[index];
    exact(label, ['parcelId', 'shipmentId', 'barcode']);
    if (label.parcelId !== parcelId || label.shipmentId !== shipmentId
      || label.barcode !== `AP-P-${parcelId.replace(/-/g, '')}`) invalid();
  }
  return value as unknown as CourierDeliveryLoad;
}
