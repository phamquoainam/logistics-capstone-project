import { expect, test } from '@playwright/test';
import { locationChecks, pickupCheck, routeChecks } from '../src/admin/site-readiness';
import type { Site } from '../src/admin/CarrierSites';
import type { PickupDay } from '../src/admin/network-data';
import type { PublicDecision } from '../src/customer/public-network';

const link = { id: 'route', version: 3, toSiteId: 'other', datasetVersion: 'active', dropOffCode: 'counter', serviceCode: 'ROAD_ECO' };
const origin: Site = {
  id: 'counter', code: 'CT', name: 'Gửi', type: 'STATION', state: 'ACTIVE', version: 2, timezone: 'Asia/Ho_Chi_Minh',
  areaCode: 'A', locationText: 'Điểm thử', capabilities: ['SITE_READ', 'STATION_INTAKE'], outgoing: [link],
  operatingHours: { MON: ['08:00-18:00'] }, provenance: 'SIMULATION',
};
const destination: Site = { ...origin, id: 'other', areaCode: 'B', type: 'HUB', capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'] };
const coverage: PublicDecision = {
  available: true, quoteEligible: true, reasonCode: 'AVAILABLE', datasetVersion: link.datasetVersion, serviceCode: link.serviceCode,
  originSiteId: origin.id, destinationSiteId: destination.id, linkId: link.id, linkVersion: link.version,
};

test('site type determines receiving capability and unavailable hours are not a closed week', () => {
  expect(locationChecks(origin).map(item => item.state)).toEqual(['READY', 'READY', 'READY']);
  expect(locationChecks(destination)[2].state).toBe('READY');
  expect(locationChecks({ ...destination, capabilities: ['SITE_READ'] })[2].state).toBe('MISSING');
  expect(locationChecks({ ...origin, operatingHours: undefined })[1].state).toBe('UNKNOWN');
  expect(locationChecks({ ...origin, operatingHours: {} })[1].state).toBe('MISSING');
  expect(locationChecks({ ...origin, state: 'INACTIVE' })[2].state).toBe('BLOCKED');
});

test('only the exact active direction, version, service and coverage can qualify the price', () => {
  const states = (overrides: Partial<PublicDecision>) => routeChecks(origin, link, { destination, coverage: { ...coverage, ...overrides } }).map(row => row.state);
  expect(states({})).toEqual(['READY', 'READY', 'READY']);
  expect(states({ quoteEligible: false, reasonCode: 'TARIFF_NOT_PUBLISHED' })[2]).toBe('MISSING');
  expect(routeChecks(origin, link, { destination })[2].state).toBe('UNKNOWN');
  expect(routeChecks(origin, link, { destination: { ...destination, state: 'INACTIVE' }, coverage }).every(row => row.state === 'BLOCKED')).toBe(true);
  for (const mismatch of [{ originSiteId: 'foreign' }, { destinationSiteId: 'foreign' }, { serviceCode: 'ROAD_STANDARD' },
    { datasetVersion: 'retired' }, { linkId: 'different' }, { linkVersion: 2 }])
    expect(states(mismatch).slice(1)).toEqual(['BLOCKED', 'BLOCKED']);
});

test('capacity is checked per service, station revision and date without summing shared slots', () => {
  const slot = { ...link, areaCode: 'A', startsAt: '2026-03-02T02:00:00Z', endsAt: '2026-03-02T03:00:00Z', capacity: 10, booked: 9 };
  const day: PickupDay = { stationId: origin.id, stationVersion: origin.version, zoneId: origin.timezone,
    date: '2026-03-02', closed: false, closureVersion: 0, slots: [slot] };
  const now = Date.parse(slot.startsAt) - 1;
  expect(pickupCheck(origin, link, undefined, now).state).toBe('UNKNOWN');
  expect(pickupCheck(origin, link, day, now).state).toBe('READY');
  expect(pickupCheck(origin, link, day, now + 1).state).toBe('BLOCKED');
  expect(pickupCheck(origin, link, { ...day, closed: true }, now).state).toBe('BLOCKED');
  expect(pickupCheck(origin, link, { ...day, stationVersion: 1 }, now).state).toBe('UNKNOWN');
  expect(pickupCheck(origin, link, { ...day, slots: [{ ...slot, serviceCode: 'ROAD_EXPRESS' }] }, now).state).toBe('MISSING');
  expect(pickupCheck(origin, link, { ...day, slots: [{ ...slot, booked: 10 }] }, now).state).toBe('BLOCKED');
});
