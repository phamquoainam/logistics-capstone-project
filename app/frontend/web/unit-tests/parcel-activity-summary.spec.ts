import { test, expect } from '@playwright/test';
import { summarizeParcelActivities } from '../src/customer/shipment-tracking';
import type { LinehaulMilestone, LinehaulTimeline } from '../src/customer/shipment-tracking';
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const parcels = [{ id: id(1), parcelNumber: 1 }, { id: id(2), parcelNumber: 2 }];
const event = (n: number, type: LinehaulMilestone['type'], siteCode: string, parcelIds = parcels.map(p => p.id)): LinehaulMilestone => ({ id: id(n), type, siteCode, parcelIds, occurredAt: '2026-12-04T01:00:00Z' });
const page = (events: LinehaulMilestone[]): LinehaulTimeline => ({ schemaVersion: 'PRIVATE_LINEHAUL_TRACKING_2', shipmentId: id(3), events, nextEventId: null });
test('partial Receiving never becomes whole-Shipment Receiving or Delivery', () => {
  const arrived = event(10, 'ARRIVED', 'HUB-A'), received = event(11, 'RECEIVING_CONFIRMED', 'HUB-A', [parcels[0].id]);
  const value = summarizeParcelActivities(page([arrived, received]), parcels);
  expect(value.coverage).toBe('COMPLETE'); expect(value.sameLatest).toBe(false);
  expect(value.items.map(p => p.latest?.type)).toEqual(['RECEIVING_CONFIRMED', 'ARRIVED']);
});
test('subsequent physical legs replace per-Parcel latest facts in causal rather than clock order', () => {
  const old = event(10, 'RECEIVING_CONFIRMED', 'HUB-A'), handover = { ...event(11, 'HANDOVER_CONFIRMED', 'HUB-A'), occurredAt: '2026-12-04T00:59:00Z' };
  const later = event(12, 'RECEIVING_CONFIRMED', 'FINAL-B', [parcels[0].id]);
  const value = summarizeParcelActivities(page([old, handover, later]), parcels);
  expect(value.items.map(p => p.latest?.id)).toEqual([later.id, handover.id]); expect(value.sameLatest).toBe(false);
});
test('identical activity types at different sites do not collapse into one Shipment result', () => {
  const a = event(10, 'RECEIVING_CONFIRMED', 'HUB-A', [parcels[0].id]), b = event(11, 'RECEIVING_CONFIRMED', 'FINAL-B', [parcels[1].id]);
  expect(summarizeParcelActivities(page([a, b]), parcels).sameLatest).toBe(false);
  const final = summarizeParcelActivities(page([a, b, event(12, 'RECEIVING_CONFIRMED', 'FINAL-B', [parcels[0].id])]), parcels);
  expect(final.sameLatest).toBe(true); expect(final.items.map(p => p.latest?.siteCode)).toEqual(['FINAL-B', 'FINAL-B']);
});
test('unread pages and legacy handover-only coverage cannot claim a complete latest-activity summary', () => {
  const value = page([event(10, 'HANDOVER_CONFIRMED', 'A')]);
  expect(summarizeParcelActivities({ ...value, nextEventId: id(10) }, parcels)).toEqual({ coverage: 'MORE_EVENTS', items: [], sameLatest: false });
  expect(summarizeParcelActivities({ ...value, schemaVersion: 'PRIVATE_LINEHAUL_TRACKING_1' }, parcels)).toEqual({ coverage: 'HANDOVER_ONLY', items: [], sameLatest: false });
  const empty = summarizeParcelActivities(page([]), parcels);
  expect(empty.sameLatest).toBe(false); expect(empty.items.every(p => !p.latest)).toBe(true);
});
test('foreign Parcel bindings, duplicate source IDs and duplicate scope cannot enter aggregation', () => {
  const value = event(10, 'ARRIVED', 'A');
  for (const events of [[value, value], [event(11, 'ARRIVED', 'A', [id(99)])], [event(11, 'ARRIVED', 'A', [parcels[0].id, parcels[0].id])]]) expect(() => summarizeParcelActivities(page(events), parcels)).toThrow('TRACKING_RESPONSE_INVALID');
  expect(() => summarizeParcelActivities(page([value]), [parcels[0], parcels[0]])).toThrow();
});
