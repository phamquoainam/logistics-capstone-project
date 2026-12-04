import { test, expect } from '@playwright/test';
import { parseManifestSnapshot, parseManifestDetail, parseManifestPage, parseManifestRoutes, parseManifestEligible, parseManifestResult } from '../src/customer/station-manifest';

/** Parser fixtures only; no native workflow/runtime acceptance is claimed here. */
const site = '10000000-0000-4000-8000-000000000001', destination = '10000000-0000-4000-8000-000000000002';
const id = '20000000-0000-4000-8000-000000000001', actor = '30000000-0000-4000-8000-000000000001', key = '30000000-0000-4000-8000-000000000002';
const route = { originSiteId: site, originSiteVersion: 1, destinationSiteId: destination, destinationCode: 'HUB-A2', destinationSiteVersion: 1, linkId: '40000000-0000-4000-8000-000000000001', linkVersion: 1, datasetVersion: 'CURRENT-NETWORK-1', serviceCode: 'ROAD_STANDARD', originAreaCode: 'SIM-A1', destinationAreaCode: 'SIM-A2', effectiveFrom: '2026-12-01T00:00:00Z', effectiveTo: null };
const item = { parcelId: '50000000-0000-4000-8000-000000000001', shipmentId: '60000000-0000-4000-8000-000000000001', decisionId: '70000000-0000-4000-8000-000000000001', decisionVersion: 2, handlingVersion: 1 };
const draft = { id, code: 'AP-M-' + id.replaceAll('-', ''), siteId: site, version: 1, state: 'DRAFT', route, items: [item], createdBy: actor, createdAt: '2026-12-03T00:00:00Z', updatedBy: actor, updatedAt: '2026-12-03T00:00:00Z', seal: null, provenance: 'LOCAL_TEST' };
const sealed = { ...draft, version: 2, state: 'SEALED', updatedAt: '2026-12-03T00:01:00Z', seal: { id: '80000000-0000-4000-8000-000000000001', operationId: key, actorId: actor, sealedAt: '2026-12-03T00:01:00Z', manifestVersion: 2 } };
const barcode = 'AP-P-' + item.parcelId.replaceAll('-', '');
test('Draft detail binds exact canonical identity current scope and real parcel labels', () => {
  const detail = { manifest: draft, canWrite: false, canSeal: true, parcels: [{ parcelId: item.parcelId, shipmentId: item.shipmentId, barcode }] };
  expect(parseManifestDetail(detail, site, id)).toEqual(detail);
  expect(parseManifestSnapshot({ ...draft, items: [] }, site).items).toEqual([]);
  expect(() => parseManifestDetail({ ...detail, parcels: [] }, site, id)).toThrow('RESPONSE_INVALID');
  expect(() => parseManifestDetail({ ...detail, parcels: [{ ...detail.parcels[0], shipmentId: destination }] }, site, id)).toThrow('RESPONSE_INVALID');
  expect(() => parseManifestDetail({ ...detail, parcels: [{ ...detail.parcels[0], barcode: 'invented' }] }, site, id)).toThrow('RESPONSE_INVALID');
});
test('Sealed snapshot requires immutable nonempty exact set and matching seal actor time version', () => {
  expect(parseManifestSnapshot(sealed, site)).toEqual(sealed);
  for (const value of [{ ...sealed, items: [] }, { ...sealed, seal: null }, { ...sealed, seal: { ...sealed.seal, actorId: destination } }, { ...sealed, seal: { ...sealed.seal, manifestVersion: 1 } }, { ...sealed, seal: { ...sealed.seal, sealedAt: draft.updatedAt } }, { ...draft, seal: sealed.seal }]) expect(() => parseManifestSnapshot(value, site)).toThrow('RESPONSE_INVALID');
});
test('Manifest rejects PII unknown facts foreign scope duplicate items and unsupported states', () => {
  for (const value of [{ ...draft, email: 'private@example.invalid' }, { ...draft, authority: 'ADMIN' }, { ...draft, siteId: destination }, { ...draft, state: 'IN_TRANSIT' }, { ...draft, items: [item, item] }, { ...draft, items: [{ ...item, handlingVersion: 2 }] }, { ...draft, route: { ...route, originSiteId: destination } }, { ...draft, code: 'invented' }, { ...draft, provenance: 'OFFICIAL' }]) expect(() => parseManifestSnapshot(value, site)).toThrow('RESPONSE_INVALID');
});
test('Manifest list validates filters totals keysets and explicit write or seal flags', () => {
  const summary = { id, code: draft.code, version: 1, state: 'DRAFT', route, itemCount: 1, createdAt: draft.createdAt, updatedAt: draft.updatedAt };
  const page = { siteId: site, items: [summary], total: 2, nextAfter: id, canWrite: true, canSeal: false };
  expect(parseManifestPage(page, site, { state: 'DRAFT', linkId: route.linkId }, 1)).toEqual(page);
  for (const value of [{ ...page, total: 0 }, { ...page, items: [summary, summary], nextAfter: null }, { ...page, nextAfter: destination }, { ...page, canWrite: 'ADMIN' }, { ...page, accountId: actor }]) expect(() => parseManifestPage(value, site, {}, 1)).toThrow('RESPONSE_INVALID');
  expect(() => parseManifestPage({ ...page, nextAfter: null }, site, { state: 'SEALED' }, 1)).toThrow('RESPONSE_INVALID');
  expect(() => parseManifestPage(page, site, {}, 1, id)).toThrow('RESPONSE_INVALID');
});
test('Current route options keep a genuine filtered page cursor without inventing routes', () => {
  const next = '40000000-0000-4000-8000-000000000002';
  expect(parseManifestRoutes({ items: [route], nextAfter: next }, site, 25)).toEqual({ items: [route], nextAfter: next });
  expect(parseManifestRoutes({ items: [], nextAfter: next }, site, 25).items).toEqual([]);
  expect(() => parseManifestRoutes({ items: [route, route], nextAfter: null }, site, 25)).toThrow('RESPONSE_INVALID');
  expect(() => parseManifestRoutes({ items: [], nextAfter: next }, site, 25, next)).toThrow('RESPONSE_INVALID');
});
test('Eligible references bind the canonical barcode and closed decision set', () => {
  const page = { items: [{ reference: item, barcode }], total: 1, nextAfter: null };
  expect(parseManifestEligible(page, 25, undefined, barcode)).toEqual(page);
  for (const value of [{ ...page, items: [{ reference: item, barcode: 'invented' }] }, { ...page, items: [{ reference: { ...item, email: 'private@example.invalid' }, barcode }] }, { ...page, items: [page.items[0], page.items[0]] }, { ...page, total: -1 }]) expect(() => parseManifestEligible(value, 25)).toThrow('RESPONSE_INVALID');
  expect(() => parseManifestEligible(page, 25, item.parcelId)).toThrow('RESPONSE_INVALID');
});
test('Original-key Seal recovery rejects another actor request version route or exact set', () => {
  const command = { manifestId: id, expectedVersion: 1, route, items: [item] }, receipt = { operationId: key, targetId: id, operation: 'MANIFEST_SEAL', committedVersion: 2, outcome: 'COMMITTED', replayed: true };
  const result = { manifest: sealed, receipt };
  expect(parseManifestResult(result, site, key, actor, 'SEAL', command)).toEqual(result);
  for (const value of [{ ...result, receipt: { ...receipt, operationId: actor } }, { ...result, receipt: { ...receipt, committedVersion: 1 } }, { ...result, manifest: { ...sealed, updatedBy: destination } }, { ...result, manifest: { ...sealed, route: { ...route, linkVersion: 2 } } }, { ...result, manifest: { ...sealed, items: [{ ...item, decisionVersion: 3 }] } }]) expect(() => parseManifestResult(value, site, key, actor, 'SEAL', command)).toThrow('RESPONSE_INVALID');
});
