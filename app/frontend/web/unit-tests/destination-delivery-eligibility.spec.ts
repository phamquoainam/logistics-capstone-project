import { test, expect } from '@playwright/test';
import { parseEligibilityPage, parseEligibilityDetail } from '../src/customer/destination-delivery-eligibility';
import { eligibilityFixture, site, parcel, second, shipment } from './fixtures/destination-delivery-eligibility';

test('Pickup remains ineligible while restrictions are unresolved or only its initial intake exists', () => {
  const page = eligibilityFixture();
  const row = { ...page.items[0], custodyVersion: 4, status: 'UNKNOWN', reasons: ['RESTRICTION_OUTSIDE_POLICY_SCOPE'] };
  expect(parseEligibilityPage({ ...page, items: [row] }, site, 'TEST-DEST', 25).items).toEqual([row]);
  const restricted = { ...row, status: 'ELIGIBLE' };
  expect(() => parseEligibilityPage({ ...page, items: [restricted] }, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
  const invalid = { ...row, custodyVersion: 2, status: 'ELIGIBLE', reasons: [] };
  expect(() => parseEligibilityPage({ ...page, items: [invalid] }, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
});

test('eligibility binds closed decisions to exact Site and Parcel without exposing source authority', () => {
  const v = eligibilityFixture(); expect(parseEligibilityPage(v, site, 'TEST-DEST', 25)).toEqual(v);
  expect(parseEligibilityDetail({ schemaVersion: v.schemaVersion, site: v.site, item: v.items[0] }, site, 'TEST-DEST', parcel).item).toEqual(v.items[0]);
  for (const bad of [{ ...v, source: site }, { ...v, site: { ...v.site, id: shipment } }, { ...v, site: { ...v.site, code: 'OTHER' } }, { ...v, items: [{ ...v.items[0], email: 'private@example.invalid' }] }, { ...v, items: [{ ...v.items[0], barcode: 'AP-P-' + second.replaceAll('-', '') }] }]) expect(() => parseEligibilityPage(bad, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
});
test('eligibility UNKNOWN and every genuine blocker remain distinct and cannot manufacture ELIGIBLE', () => {
  const v = eligibilityFixture(), row = v.items[0];
  expect(parseEligibilityPage({ ...v, items: [{ ...row, status: 'UNKNOWN', reasons: ['RESTRICTION_SOURCE_INCOMPLETE'] }] }, site, 'TEST-DEST', 25).items[0].status).toBe('UNKNOWN');
  expect(parseEligibilityPage({ ...v, items: [{ ...row, status: 'INELIGIBLE', reasons: ['ACTIVE_ASSIGNMENT', 'TERMINAL_DELIVERY', 'RESTRICTION_SOURCE_STALE'] }] }, site, 'TEST-DEST', 25).items[0].reasons).toHaveLength(3);
  for (const bad of [{ ...row, reasons: ['ACTIVE_ASSIGNMENT'] }, { ...row, status: 'UNKNOWN', reasons: [] }, { ...row, status: 'INELIGIBLE', reasons: ['RESTRICTION_SOURCE_STALE'] }, { ...row, status: 'UNKNOWN', reasons: ['FUTURE_REASON'] }, { ...row, status: 'INELIGIBLE', reasons: ['ACTIVE_HOLD', 'ACTIVE_HOLD'] }]) expect(() => parseEligibilityPage({ ...v, items: [bad] }, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
});
test('eligibility source gaps require missing route while complete clear requires received final Station', () => {
  const v = eligibilityFixture(), row = v.items[0];
  // A verified Pickup starts at v2. Only the server can confirm its completed line-haul receipt.
  expect(parseEligibilityPage({ ...v, items: [{ ...row, custodyVersion: 4 }] }, site, 'TEST-DEST', 25).items[0].status).toBe('ELIGIBLE');
  expect(parseEligibilityPage({ ...v, items: [{ ...row, route: null, status: 'UNKNOWN', reasons: ['BOOKED_ROUTE_UNAVAILABLE'] }] }, site, 'TEST-DEST', 25).items[0].route).toBeNull();
  for (const bad of [{ ...v, items: [{ ...row, route: null }] }, { ...v, site: { ...v.site, type: 'HUB' } }, { ...v, items: [{ ...row, custodyVersion: 1 }] }, { ...v, items: [{ ...row, custodyVersion: 2 }] }, { ...v, items: [{ ...row, route: { ...row.route, destinationAreaCode: 'A3' } }] }]) expect(() => parseEligibilityPage(bad, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
});
test('eligibility physical totals and ordered cursors never become eligible counts or foreign search results', () => {
  const v = eligibilityFixture(), row = v.items[0], another = { ...row, parcelId: second, barcode: 'AP-P-' + second.replaceAll('-', '') };
  expect(parseEligibilityPage({ ...v, totalHeld: 8, nextAfter: parcel }, site, 'TEST-DEST', 1).totalHeld).toBe(8);
  expect(parseEligibilityPage({ ...v, items: [], totalHeld: 0 }, site, 'TEST-DEST', 25).items).toEqual([]);
  for (const bad of [{ ...v, items: [row, row], totalHeld: 2 }, { ...v, items: [another, row], totalHeld: 2 }, { ...v, totalHeld: 0 }, { ...v, totalHeld: Number.MAX_SAFE_INTEGER + 1 }, { ...v, nextAfter: second }, { ...v, nextAfter: parcel }]) expect(() => parseEligibilityPage(bad, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
  expect(() => parseEligibilityPage(v, site, 'TEST-DEST', 25, parcel)).toThrow('RESPONSE_INVALID');
  expect(() => parseEligibilityPage(v, site, 'TEST-DEST', 25, undefined, second)).toThrow('RESPONSE_INVALID');
});
test('a first page accounts for every held parcel up to its limit and exact search never implies a second row', () => {
  const data = eligibilityFixture();
  const missing = { ...data, items: [], totalHeld: 1 };
  expect(() => parseEligibilityPage(missing, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
  expect(() => parseEligibilityPage(missing, site, 'TEST-DEST', 25, undefined, parcel)).toThrow('RESPONSE_INVALID');
  expect(() => parseEligibilityPage({ ...data, totalHeld: 2 }, site, 'TEST-DEST', 1)).toThrow('RESPONSE_INVALID');
  expect(() => parseEligibilityPage({ ...data, nextAfter: parcel }, site, 'TEST-DEST', 1)).toThrow('RESPONSE_INVALID');
  expect(parseEligibilityPage(missing, site, 'TEST-DEST', 25, parcel).items).toEqual([]);
});

test('eligibility detail cannot import a foreign or extended decision', () => {
  const v = eligibilityFixture(), detail = { schemaVersion: v.schemaVersion, site: v.site, item: v.items[0] };
  for (const bad of [{ ...detail, ownerId: shipment }, { ...detail, schemaVersion: 'OTHER' }, { ...detail, item: { ...detail.item, parcelId: second } }, { ...detail, site: { ...detail.site, permission: 'WRITE' } }]) expect(() => parseEligibilityDetail(bad, site, 'TEST-DEST', parcel)).toThrow('RESPONSE_INVALID');
});

test('eligibility site type must be a scalar even for a blocked parcel', () => {
  const v = eligibilityFixture();
  const item = { ...v.items[0], status: 'INELIGIBLE', reasons: ['ACTIVE_HOLD'] };
  const malformed = { ...v.site, type: ['STATION'] };
  expect(() => parseEligibilityPage({ ...v, site: malformed, items: [item] }, site, 'TEST-DEST', 25)).toThrow('RESPONSE_INVALID');
  expect(() => parseEligibilityDetail({ schemaVersion: v.schemaVersion, site: malformed, item }, site, 'TEST-DEST', parcel)).toThrow('RESPONSE_INVALID');
});
