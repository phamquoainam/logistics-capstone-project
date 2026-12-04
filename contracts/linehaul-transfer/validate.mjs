import assert from 'node:assert/strict';
import fs from 'node:fs';
import { createRequire } from 'node:module';
const require = createRequire(new URL('../../packages/api-client/package.json', import.meta.url));
const Ajv = require('ajv/dist/2020.js').default;
const formats = require('ajv-formats');
const schema = JSON.parse(fs.readFileSync(new URL('planning.schema.json', import.meta.url), 'utf8'));
const ajv = new Ajv({ allErrors: true, strict: true }); formats(ajv); ajv.addSchema(schema);
for (const name of Object.keys(schema.$defs)) ajv.getSchema(`${schema.$id}#/$defs/${name}`);
const id = '11111111-1111-4111-8111-111111111111';
const other = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const when = '2026-12-03T12:00:00Z';
const route = { originSiteId: id, originSiteVersion: 1, destinationSiteId: other,
  destinationCode: 'HUB-A2', destinationSiteVersion: 1, linkId: id, linkVersion: 1,
  datasetVersion: 'D1', serviceCode: 'ROAD_STANDARD', originAreaCode: 'A1', destinationAreaCode: 'A2',
  effectiveFrom: when, effectiveTo: null };
const trip = { id, code: 'AP-T-' + id.replaceAll('-', ''), version: 1, state: 'ASSIGNED',
  manifestId: other, manifestVersion: 3, seal: { id, manifestVersion: 3, sealedAt: when }, route,
  assignment: { id, version: 1, driverId: other, driverDisplayName: 'Synthetic Driver' },
  items: [{ parcelId: id, shipmentId: other, barcode: 'AP-P-' + id.replaceAll('-', '') }],
  createdAt: when, updatedAt: when, provenance: 'LOCAL_TEST' };
const create = { manifestId: id, manifestVersion: 3, sealId: other, driverId: other };
let checks = 0;
function check(type, input, expected) {
  const valid = ajv.getSchema(`${schema.$id}#/$defs/${type}`);
  assert.equal(valid(input), expected, `${type}: ${ajv.errorsText(valid.errors)}`); checks++;
}
check('CreateInput', create, true);
for (const field of ['actorId', 'holder', 'state', 'items', 'coverage', 'effectiveTo']) check('CreateInput', { ...create, [field]: id }, false);
for (const bad of [0, -1, 1.5, 9007199254740992, '3']) check('CreateInput', { ...create, manifestVersion: bad }, false);
for (const bad of ['00000000-0000-0000-0000-000000000000', 'AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA', '1', null]) check('ReassignInput', { driverId: bad }, false);
check('ReassignInput', { driverId: id }, true);
check('Trip', trip, true);
for (const state of ['IN_TRANSIT', 'ARRIVED', 'DELIVERED', 'DRAFT']) check('Trip', { ...trip, state }, false);
check('Trip', { ...trip, items: [] }, false);
check('Trip', { ...trip, items: Array.from({ length: 201 }, () => trip.items[0]) }, false);
check('Trip', { ...trip, items: [{ ...trip.items[0], barcode: 'AP-P-FAKE' }] }, false);
check('Trip', { ...trip, seal: { ...trip.seal, actorId: other } }, false);
check('Trip', { ...trip, seal: { ...trip.seal, operationId: other } }, false);
for (const field of ['totalVnd', 'email', 'ownerId', 'requestId', 'audit', 'receipt']) check('Trip', { ...trip, [field]: id }, false);
check('CourierTripPage', { items: [], total: 0, nextAfter: null }, true);
check('CourierTripPage', { items: [], total: 0, nextAfter: null, driverId: id }, false);
check('Error', { code: 'TRANSFER_UNAVAILABLE' }, true);
console.log(JSON.stringify({ status: 'PASS', definitions: Object.keys(schema.$defs).length, checks,
  scope: 'STRUCTURAL_CONTRACT_ONLY_NOT_AUTHORIZATION_OR_RUNTIME', noBusinessTransactions: true }));

const handover = JSON.parse(fs.readFileSync(new URL('handover.schema.json', import.meta.url), 'utf8'));
ajv.addSchema(handover);
for (const name of Object.keys(handover.$defs)) ajv.getSchema(`${handover.$id}#/$defs/${name}`);
const handoverStart = checks;
function handoverCheck(type, input, expected) {
  const valid = ajv.getSchema(`${handover.$id}#/$defs/${type}`);
  assert.equal(valid(input), expected, `${type}: ${ajv.errorsText(valid.errors)}`); checks++;
}
const scan = { kind: 'PARCEL', value: trip.items[0].barcode };
handoverCheck('ScanRequest', scan, true);
handoverCheck('ScanRequest', { kind: 'SEAL', value: id }, true);
for (const input of [{ kind: 'SEAL', value: scan.value }, { kind: 'PARCEL', value: id },
  { kind: 'PARCEL', value: 'AP-P-FAKE' }, { kind: 'PARCEL', value: 'AP-P-' + other.replaceAll('-', '').toUpperCase() },
  { kind: 'PARCEL', value: scan.value, driverId: id }, { ...scan, actorId: id },
  { ...scan, occurredAt: when }, { ...scan, holder: 'COURIER' }, { ...scan, state: 'IN_TRANSIT' }]) {
  handoverCheck('ScanRequest', input, false);
}
handoverCheck('OpsConfirmRequest', {}, true);
handoverCheck('OpsConfirmRequest', { driverConfirmed: true }, false);
handoverCheck('CourierConfirmRequest', { vehicleChecked: true, loadChecked: true }, true);
for (const input of [{ vehicleChecked: false, loadChecked: true }, { vehicleChecked: true, loadChecked: false },
  { vehicleChecked: true }, { vehicleChecked: true, loadChecked: true, signatureProvider: 'invented' }]) {
  handoverCheck('CourierConfirmRequest', input, false);
}
const workspace = { trip, scans: { sealVerified: true, parcelIds: [id] }, driverConfirmed: false, handover: null, canHandover: true };
handoverCheck('Workspace', workspace, true);
const completed = { movementId: other, tripVersion: 2, confirmedAt: when };
handoverCheck('Workspace', { ...workspace, handover: completed }, false);
handoverCheck('Workspace', { ...workspace, trip: { ...trip, version: 2, state: 'HANDOVER_CONFIRMED' }, driverConfirmed: true, handover: completed, canHandover: false }, true);
handoverCheck('Workspace', { ...workspace, trip: { ...trip, state: 'HANDOVER_CONFIRMED' } }, false);
handoverCheck('Workspace', { ...workspace, scans: { sealVerified: true, parcelIds: [id, id] } }, false);
for (const state of ['IN_TRANSIT', 'ARRIVED', 'RECEIVED', 'DELIVERED']) {
  handoverCheck('Workspace', { ...workspace, trip: { ...trip, state } }, false);
}
const occurrence = { id, position: 1, shipmentId: other, parcelIds: [id], type: 'HANDOVER_CONFIRMED',
  occurredAt: when, siteCode: 'ST-01', tripId: id, movementId: other };
handoverCheck('OccurrencePage', { items: [occurrence], nextPosition: null }, true);
for (const input of [{ ...occurrence, type: 'ASSIGNED' }, { ...occurrence, type: 'ARRIVED' },
  { ...occurrence, parcelIds: [] }, { ...occurrence, parcelIds: [id, id] }, { ...occurrence, position: 0 },
  { ...occurrence, position: Number.MAX_SAFE_INTEGER + 1 }, { ...occurrence, actorId: id },
  { ...occurrence, email: 'private@example.invalid' }, { ...occurrence, proof: 'private' }]) {
  handoverCheck('Occurrence', input, false);
}
console.log(JSON.stringify({ status: 'PASS', definitions: Object.keys(handover.$defs).length,
  checks: checks - handoverStart, scope: 'OPS07B_STRUCTURAL_CONTRACT_ONLY_NOT_GENUINE_HANDOVER', noBusinessTransactions: true }));
