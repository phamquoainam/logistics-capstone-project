import { test, expect } from '@playwright/test';
import { parseContext, parsePlatform, parseDashboard, parseShipments, parseShipmentOversight } from '../src/admin/data';
import type { Query } from '../src/admin/data';
import { adminAccount, adminContext, adminReport, adminRows, adminOversight } from '../ui-unit-tests/support/admin-data';

const query: Query = { from: '2026-11-01', to: '2026-11-21', grain: 'DAY', shipmentStatus: null, regionId: null };
test('Admin projection preserves exact values and never turns unavailable sources into zero KPIs', () => {
  const report = adminReport(query); expect(parseDashboard(report, adminContext(), query)).toEqual(report);
  expect(report.sections.find(s => s.key === 'MERCHANT')?.metrics).toEqual([]);
  const finance = report.sections.find(s => s.key === 'FINANCE')!;
  for (const m of finance.metrics) { m.value = '9007199254740993'; finance.series.filter(p => p.metric === m.key).at(-1)!.value = m.value; }
  expect(parseDashboard(report, adminContext(), query).sections.find(s => s.key === 'FINANCE')?.metrics[0].value).toBe('9007199254740993');
});
test('foreign context unknown permissions and Production cannot enter Admin state', () => {
  for (const v of [{ ...adminContext(), accountId: '20000000-0000-4000-8000-000000000001' }, { ...adminContext(), environment: 'PRODUCTION' }, { ...adminContext(), permissions: ['ADMIN_DASHBOARD_READ', 'ADMIN_EVERYTHING'] }, { ...adminContext(), recipient: 'private' }]) expect(() => parseContext(v, adminAccount)).toThrow('RESPONSE_INVALID');
});
test('unauthorized financial sections are rejected rather than merely hidden', () => {
  const limited = adminContext(['ADMIN_DASHBOARD_READ', 'ADMIN_SHIPMENT_READ']);
  expect(() => parseDashboard(adminReport(query), limited, query)).toThrow('RESPONSE_INVALID');
  expect(parseDashboard(adminReport(query, limited), limited, query).sections.some(s => s.key === 'FINANCE')).toBe(false);
});
test('inconsistent bucket totals duplicate metrics and foreign query fail closed', () => {
  const mismatch = adminReport(query); mismatch.sections[0].series[0].value = '1';
  const duplicate = adminReport(query); duplicate.sections[0].metrics[1] = duplicate.sections[0].metrics[0];
  const wrongQuery = adminReport({ ...query, grain: 'MONTH' });
  for (const v of [mismatch, duplicate, wrongQuery]) expect(() => parseDashboard(v, adminContext(), query)).toThrow('RESPONSE_INVALID');
});
test('drill-through rejects PII fields wrong snapshot and wrong state before display', () => {
  const report = adminReport(query), valid = adminRows(report, 'ACCEPTED');
  expect(parseShipments(valid, report, 'ACCEPTED', 0, 20)).toEqual(valid);
  for (const v of [{ ...valid, snapshotId: 'other' }, { ...valid, items: [{ ...valid.items[0], recipientPhone: 'private' }] }, { ...valid, items: [{ ...valid.items[0], status: 'BOOKED' }] }, { ...valid, items: [valid.items[0], valid.items[0]] }]) expect(() => parseShipments(v, report, 'ACCEPTED', 0, 20)).toThrow('RESPONSE_INVALID');
});
test('empty available cohort is a truthful zero with complete date buckets', () => {
  const report = parseDashboard(adminReport(query, adminContext(), true), adminContext(), query);
  expect(report.sections.filter(s => s.availability === 'AVAILABLE').flatMap(s => s.metrics).every(m => m.value === '0')).toBe(true);
  expect(report.sections[0].series.filter(p => p.metric === 'BOOKINGS')).toHaveLength(21);
});

test('weekly and monthly projections reject daily buckets relabeled as a different grain', () => {
  for (const grain of ['WEEK', 'MONTH'] as const) {
    const expected = { ...query, grain };
    const mislabeled = adminReport(query); mislabeled.query = expected;
    for (const section of mislabeled.sections) for (const metric of section.metrics) if (metric.drilldown) metric.drilldown.filters.grain = grain;
    expect(() => parseDashboard(mislabeled, adminContext(), expected)).toThrow('RESPONSE_INVALID');
  }
});

test('calendar buckets preserve partial first and last weeks and month boundaries', () => {
  const weekly = { ...query, grain: 'WEEK' as const };
  const report = parseDashboard(adminReport(weekly), adminContext(), weekly);
  expect(report.sections[0].series.filter(p => p.metric === 'BOOKINGS').map(p => [p.from, p.to])).toEqual([
    ['2026-11-01', '2026-11-02'], ['2026-11-02', '2026-11-09'], ['2026-11-09', '2026-11-16'], ['2026-11-16', '2026-11-22'],
  ]);
  const monthly = { ...query, from: '2026-10-20', to: '2026-12-05', grain: 'MONTH' as const };
  const months = parseDashboard(adminReport(monthly), adminContext(), monthly);
  expect(months.sections[0].series.filter(p => p.metric === 'BOOKINGS').map(p => [p.from, p.to])).toEqual([
    ['2026-10-20', '2026-11-01'], ['2026-11-01', '2026-12-01'], ['2026-12-01', '2026-12-06'],
  ]);
});

test('masked oversight preserves genuine Parcel identity and requires the selected snapshot row', () => {
  const report = adminReport(query);
  for (const metric of ['BOOKINGS', 'ACCEPTED'] as const) {
    const row = adminRows(report, metric).items[0], detail = adminOversight(report, row);
    expect(parseShipmentOversight(detail, row, report)).toEqual(detail);
    expect(() => parseShipmentOversight({ ...detail, shipment: { ...row, id: '30000000-0000-4000-8000-000000000099' } }, row, report)).toThrow('RESPONSE_INVALID');
  }
});

test('oversight rejects PII extra fields duplicate Parcels invalid codes and invented transport states', () => {
  const report = adminReport(query), row = adminRows(report, 'ACCEPTED').items[0], detail = adminOversight(report, row);
  for (const value of [
    { ...detail, recipientEmail: 'private@example.invalid' },
    { ...detail, parcels: [detail.parcels[0], detail.parcels[0]] },
    { ...detail, parcels: [{ ...detail.parcels[0], code: 'invented-code' }, detail.parcels[1]] },
    { ...detail, parcels: [{ ...detail.parcels[0], sender: 'private' }, detail.parcels[1]] },
    { ...detail, tracking: [{ ...detail.tracking[0], kind: 'DELIVERED' }] },
    { ...detail, tracking: [] },
    { ...detail, acceptance: null },
    { ...detail, acceptance: { ...detail.acceptance, occurredAt: '2099-01-01T00:00:00Z' } },
    { ...detail, snapshotId: 'other' },
  ]) expect(() => parseShipmentOversight(value, row, report)).toThrow('RESPONSE_INVALID');
});
test('technical availability needs an actual UTC timestamp, including valid leap days', () => {
  const missing = { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] };
  const health = { checkedAt: '2024-02-29T17:30:00.123456789Z', apiAvailability: 'UP', queues: missing, scheduledJobs: missing, integrationFailures: missing };
  expect(parsePlatform(health)).toEqual(health);
  for (const checkedAt of ['2026-02-29T00:00:00Z', '2026-03-01Z', '2026-03-01T24:00:00Z']) {
    expect(() => parsePlatform({ ...health, checkedAt })).toThrow('RESPONSE_INVALID');
  }
});
test('dashboard fields must not accept arrays as environment, grain or shipment owner', () => {
  expect(() => parseContext({ ...adminContext(), environment: ['TEST'] }, adminAccount)).toThrow('RESPONSE_INVALID');
  const report = adminReport(query);
  expect(() => parseDashboard({ ...report, query: { ...query, grain: [query.grain] } }, adminContext(), query)).toThrow('RESPONSE_INVALID');
  const valid = adminRows(report, 'ACCEPTED');
  const row = valid.items[0];
  expect(() => parseShipments({ ...valid, items: [{ ...row, ownerKind: [row.ownerKind] }] }, report, 'ACCEPTED', 0, 20)).toThrow('RESPONSE_INVALID');
});

test('shipment drill-through rejects missing contributors and incorrect next page indicators', () => {
  const report = adminReport(query);
  const valid = adminRows(report, 'WAITING_HANDOVER');
  const items = valid.items.slice(0, 1);
  expect(() => parseShipments({ ...valid, items }, report, 'WAITING_HANDOVER', 0, 20)).toThrow('RESPONSE_INVALID');
  const page = { ...valid, items, size: 1, hasNext: true };
  expect(parseShipments(page, report, 'WAITING_HANDOVER', 0, 1)).toEqual(page);
  expect(() => parseShipments({ ...page, hasNext: false }, report, 'WAITING_HANDOVER', 0, 1)).toThrow('RESPONSE_INVALID');
  expect(() => parseShipments({ ...page, page: 1 }, report, 'WAITING_HANDOVER', 1, 1)).toThrow('RESPONSE_INVALID');
  const last = { ...page, page: 1, items: valid.items.slice(1), hasNext: false };
  expect(parseShipments(last, report, 'WAITING_HANDOVER', 1, 1)).toEqual(last);
});
