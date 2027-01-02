import { expect, test } from '@playwright/test';
import { canReadRegister, dashboardMetrics, registerDetail, registerPage, validRegisterQuery } from '../src/customer/operations-overview';
import type { OperationsSite } from '../src/customer/operations-access';

const id = (n: number) => '40000000-0000-4000-8000-' + String(n).padStart(12, '0');
const siteId = id(1);
const row = (n: number) => ({ shipmentId: id(n), shipmentCode: 'AP-SIM-' + id(n).replaceAll('-', ''), status: 'BOOKED', parcelCount: 1 });
const parcel = { parcelId: id(3), barcode: 'AP-P-' + id(3).replaceAll('-', ''), custody: 'RECIPIENT', stationCode: null,
  courierId: null, manifestId: null, pod: true, exception: null };

test('register visibility needs current inventory and intake or receiving at the same capable point', () => {
  const site: OperationsSite = {
    id: siteId, code: 'ST-A', name: 'Trạm A', version: 1, type: 'STATION', capabilities: ['SITE_READ', 'STATION_INTAKE'],
    permissions: ['SITE_READ', 'STATION_INVENTORY_READ', 'STATION_INTAKE'], until: Date.now() + 60000,
  };
  expect(canReadRegister(site)).toBe(true);
  expect(canReadRegister({ ...site, type: 'HUB' })).toBe(false);
  expect(canReadRegister({ ...site, permissions: undefined })).toBe(false);
  expect(canReadRegister({ ...site, until: Date.now() })).toBe(false);
  const receiving = { ...site, permissions: ['SITE_READ', 'STATION_INVENTORY_READ', 'RECEIVING_READ'] };
  expect(canReadRegister(receiving)).toBe(false);
  expect(canReadRegister({ ...receiving, type: 'HUB', capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'] })).toBe(true);
});

test('dashboard preserves unavailable, zero and omitted metrics, rejects negative totals, foreign sites and unexpected disclosure', () => {
  const metrics = { inventory: 0, eligible: null, pickup: 51, pickupDue: 7 };
  expect(dashboardMetrics({ siteId, metrics }, siteId).metrics).toEqual(metrics);
  const current = { siteId, asOf: '2027-01-02T01:02:03Z', metrics: { ...metrics, booked: 70, inTransit: 0, returned: null, delivered: 103 } };
  expect(dashboardMetrics(current, siteId)).toEqual(current);
  expect(() => dashboardMetrics({ ...current, asOf: 'yesterday' }, siteId)).toThrow();
  for (const bad of [{ siteId: id(2), metrics }, { siteId, metrics: { ...metrics, pickup: -1 } }, { siteId, metrics: { amount: 100 } }]) {
    expect(() => dashboardMetrics(bad, siteId)).toThrow();
  }
});

test('register binds scope, filters, cursor and unique shipments across server pages', () => {
  const page = { siteId, items: [row(4), row(5)], nextAfter: id(5), total: 3 };
  expect(registerPage(page, siteId, 2, 'BOOKED', '')).toEqual(page);
  expect(() => registerPage(page, siteId, 2, 'RETURNED', '')).toThrow();
  const mixed = { siteId, items: [{ ...row(4), status: 'PARTIAL', parcelCount: 2 }], nextAfter: null, total: 1 };
  for (const filter of ['DELIVERY_FAILED', 'REATTEMPT', 'DELIVERED', 'RECEIVED', 'PARTIAL'] as const) {
    expect(registerPage(mixed, siteId, 2, filter, '')).toEqual(mixed);
    expect(() => registerPage({ ...mixed, items: [{ ...mixed.items[0], parcelCount: 1 }] }, siteId, 2, filter, '')).toThrow();
  }
  expect(() => registerPage(page, siteId, 2, 'DELIVERED', '')).toThrow();
  expect(() => registerPage(page, siteId, 2, '', '', id(4))).toThrow();
  for (const change of [{ nextAfter: id(4) }, { items: [row(5), row(5)] }, { siteId: id(6) }, { total: 1 }]) {
    expect(() => registerPage({ ...page, ...change }, siteId, 2, '', '')).toThrow();
  }
  for (const input of [id(3), row(4).shipmentCode, parcel.barcode]) expect(validRegisterQuery(input)).toBe(true);
  for (const input of ['abc', 'AP-P-123', '0'.repeat(32), '*']) expect(validRegisterQuery(input)).toBe(false);
});

test('the courier snapshot keeps unknown custody distinct and rejects unbound counts, IDs and tasks', () => {
  const task = { id: id(4), kind: 'DELIVERY', occurredAt: '2026-12-17T09:30:00Z', parcelCount: 2, status: 'PARTIAL' };
  const row = { courierId: id(3), assigned: 2, held: null, completed: 1, remaining: null, failed: 1, tasks: [task] };
  const sample = { siteId, asOf: task.occurredAt, metrics: { assignments: 2 }, couriers: [row] };
  expect(dashboardMetrics(sample, siteId)).toEqual(sample);
  for (const bad of [[row, row], [{ ...row, held: -1 }], [{ ...row, tasks: [task, task] }],
    [{ ...row, tasks: [{ ...task, recipient: 'private' }] }], [{ ...row, tasks: [{ ...task, status: 'UNVERIFIED' }] }]]) {
    expect(() => dashboardMetrics({ ...sample, couriers: bad }, siteId)).toThrow();
  }
});

test('detail rejects wrong shipment, duplicate parcel, invalid timestamp, private POD or unrecognized COD outcome', () => {
  const detail = { siteId, shipmentId: id(2), shipmentCode: row(2).shipmentCode, status: 'DELIVERED',
    parcels: [parcel], timeline: [{ status: 'DELIVERED', occurredAt: '2026-12-17T09:30:00Z' }], codStatus: null };
  expect(registerDetail(detail, siteId, id(2))).toEqual(detail);
  expect(() => registerDetail(detail, siteId, id(4))).toThrow();
  for (const change of [{ siteId: id(5) }, { parcels: [parcel, parcel] }, { parcels: [{ ...parcel, pod: 'url' }] },
    { timeline: [{ status: 'DELIVERED', occurredAt: '2026-02-30T09:30:00Z' }] }, { codStatus: 'PAID' }]) {
    expect(() => registerDetail({ ...detail, ...change }, siteId, id(2))).toThrow();
  }
});

test('mixed register preserves individual milestones and only accepts scoped parcel facts', () => {
  const first = { ...parcel, status: 'DELIVERED', timeline: [{ status: 'DELIVERED', occurredAt: '2026-12-17T09:30:00Z' }],
    weightGrams: 650, lengthMm: 400, widthMm: 250, heightMm: 80, tripId: id(5), assignmentId: id(6), pickupRequestId: null,
    attempts: null, nextAction: null };
  const second = { ...first, parcelId: id(4), barcode: 'AP-P-' + id(4).replaceAll('-', ''), status: 'DELIVERY_FAILED',
    timeline: [{ status: 'DELIVERY_FAILED', occurredAt: '2026-12-17T09:35:00Z' }], custody: 'COURIER', pod: null };
  const detail = { siteId, shipmentId: id(2), shipmentCode: row(2).shipmentCode, status: 'PARTIAL', serviceCode: 'ROAD_ECO',
    parcels: [first, second], timeline: [...first.timeline, ...second.timeline], codStatus: null };
  expect(registerDetail(detail, siteId, id(2))).toEqual(detail);
  for (const patch of [{ weightGrams: -1 }, { lengthMm: 0 }, { widthMm: 0.5 }, { tripId: 'foreign' },
    { assignmentId: [] }, { podLink: 'secret' }, { status: 'PARTIAL' }, { status: 'DELIVERED' }, { attempts: [{ reason: 'PII' }] },
    { nextAction: 'REVOKE' },
    { timeline: [{ ...first.timeline[0], occurredAt: '2026-02-30T00:00:00Z' }] }]) {
    expect(() => registerDetail({ ...detail, parcels: [first, { ...second, ...patch }] }, siteId, id(2))).toThrow();
  }
});
