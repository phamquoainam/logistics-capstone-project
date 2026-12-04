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

const transport = JSON.parse(fs.readFileSync(new URL('transport.schema.json', import.meta.url), 'utf8'));
ajv.addSchema(transport);
for (const name of Object.keys(transport.$defs)) ajv.getSchema(`${transport.$id}#/$defs/${name}`);
const transportStart = checks;
function transportCheck(type, input, expected) {
  const valid = ajv.getSchema(`${transport.$id}#/$defs/${type}`);
  assert.equal(valid(input), expected, `${type}: ${ajv.errorsText(valid.errors)}`); checks++;
}
transportCheck('MilestoneRequest', {}, true);
for (const field of ['actorId','driverId','occurredAt','holder','state','destinationSiteId','receivedParcelIds']) transportCheck('MilestoneRequest', { [field]: id }, false);
const departed = { id, operation: 'DEPART', tripVersion: 3, occurredAt: when, handoverId: other, departureEventId: null };
const arrived = { id: other, operation: 'ARRIVE', tripVersion: 4, occurredAt: when, handoverId: other, departureEventId: id };
const traveling = { schemaVersion: 'LINEHAUL_TRANSPORT_1', trip: { ...trip, version: 3, state: 'IN_TRANSIT' }, handoverId: other, departure: departed, arrival: null, courierHeldParcelIds: [id], canDepart: false, canArrive: true };
transportCheck('Workspace', traveling, true);
transportCheck('Workspace', { ...traveling, trip: { ...traveling.trip, version: 4, state: 'ARRIVED' }, arrival: arrived, canArrive: false }, true);
transportCheck('Workspace', { ...traveling, trip: { ...traveling.trip, state: 'DELIVERED' } }, false);
transportCheck('Workspace', { ...traveling, handoverId: null }, false);
transportCheck('Workspace', { ...traveling, departure: null }, false);
transportCheck('Workspace', { ...traveling, courierHeldParcelIds: [id,id] }, false);
transportCheck('Workspace', { ...traveling, actorId: id }, false);
transportCheck('Workspace', { ...traveling, trip: { ...traveling.trip, state: 'ARRIVED' } }, false);
transportCheck('TransportEvent', { ...departed, departureEventId: id }, false);
transportCheck('TransportEvent', { ...arrived, departureEventId: null }, false);
transportCheck('TransportEvent', { ...arrived, operation: 'RECEIVE' }, false);
transportCheck('TransportEvent', { ...arrived, driverId: id }, false);
console.log(JSON.stringify({ status: 'PASS', definitions: Object.keys(transport.$defs).length, checks: checks - transportStart,
  scope: 'OPS08_TRANSPORT_STRUCTURAL_ONLY_NOT_PHYSICAL_ACCEPTANCE', noBusinessTransactions: true }));

const receiving = JSON.parse(fs.readFileSync(new URL('receiving.schema.json', import.meta.url), 'utf8'));
ajv.addSchema(receiving);
for (const name of Object.keys(receiving.$defs)) ajv.getSchema(`${receiving.$id}#/$defs/${name}`);
const receivingStart = checks;
function receivingCheck(type, input, expected) {
  const valid = ajv.getSchema(`${receiving.$id}#/$defs/${type}`);
  assert.equal(valid(input), expected, `${type}: ${ajv.errorsText(valid.errors)}`); checks++;
}
receivingCheck('ScanRequest', {kind:'PARCEL',value:'an-observed-extra-locator'}, true);
receivingCheck('ScanRequest', {kind:'SEAL',value:id}, true);
for (const input of [{kind:'PARCEL',value:' x'}, {kind:'GPS',value:id}, {kind:'PARCEL',value:id,shipmentId:other}]) receivingCheck('ScanRequest',input,false);
receivingCheck('ReconcileRequest', {scanIds:[id],damagedParcelIds:[]}, true);
receivingCheck('ReconcileRequest', {scanIds:[],damagedParcelIds:[]}, true);
for (const input of [{scanIds:[id,id],damagedParcelIds:[]}, {scanIds:[id]}, {scanIds:[],damagedParcelIds:[id,id]}, {scanIds:[],damagedParcelIds:[],closeDiscrepancies:true}]) receivingCheck('ReconcileRequest',input,false);
receivingCheck('ConfirmRequest',{scanIds:[id]},true);
for (const input of [{scanIds:[]},{scanIds:[id,id]},{scanIds:[id],receivedParcelIds:[other]},{scanIds:[id],damagedParcelIds:[]},{scanIds:[id],holder:'SITE'},{scanIds:[id],actorId:other}]) receivingCheck('ConfirmRequest',input,false);
const extra = {id,kind:'EXTRA',parcelId:null,extraLocator:'observed-only',state:'OPEN',recordedAt:when};
receivingCheck('Discrepancy',extra,true);
receivingCheck('Discrepancy',{...extra,parcelId:other},false);
receivingCheck('Discrepancy',{...extra,state:'CLOSED'},false);
const observed = {id,kind:'PARCEL',value:trip.items[0].barcode,classification:'MATCHED',parcelId:id,observedAt:when};
receivingCheck('ObservedScan',observed,true);
receivingCheck('ObservedScan',{...observed,parcelId:null},false);
receivingCheck('ObservedScan',{...observed,classification:'EXTRA',parcelId:null},true);
receivingCheck('ObservedScan',{...observed,classification:'EXTRA'},false);
receivingCheck('ObservedScan',{...observed,kind:'SEAL',parcelId:null},true);
receivingCheck('ObservedScan',{...observed,kind:'SEAL'},false);
const inbound = {schemaVersion:'LINEHAUL_RECEIVING_1',destinationSiteId:other,trip:{...trip,version:4,state:'ARRIVED'},arrival:arrived,scans:[],reconciliation:{sealVerified:false,remainingParcelIds:[id],validScannedParcelIds:[],missingParcelIds:[id],damagedParcelIds:[],extraLocators:[],discrepancies:[]},receivingReceipts:[],destinationHeldParcelIds:[],canConfirm:false};
receivingCheck('Workspace',inbound,true);
receivingCheck('Workspace',{...inbound,canConfirm:true},false);
receivingCheck('Workspace',{...inbound,arrival:departed},false);
receivingCheck('Workspace',{...inbound,trip:{...inbound.trip,state:'DELIVERED'}},false);
receivingCheck('Workspace',{...inbound,courierId:id},false);
receivingCheck('Workspace',{...inbound,destinationHeldParcelIds:[id,id]},false);
// Incoming summaries show genuine pre-arrival states; receiving detail still
// requires the actual ARRIVE cause. A forecast never opens a receiving command.
const incomingSummary = {...inbound.trip,version:3,state:'IN_TRANSIT',sealId:inbound.trip.seal.id,itemCount:inbound.trip.items.length};
delete incomingSummary.items;delete incomingSummary.seal;delete incomingSummary.provenance;
receivingCheck('Page',{siteId:other,items:[incomingSummary],total:1,nextAfter:null},true);
receivingCheck('Page',{siteId:other,items:[{...incomingSummary,state:'DELIVERED'}],total:1,nextAfter:null},false);
receivingCheck('Page',{siteId:other,items:[incomingSummary],total:1,nextAfter:null,actorId:id},false);
receivingCheck('Workspace',{...inbound,trip:{...inbound.trip,state:'IN_TRANSIT'}},false);
console.log(JSON.stringify({status:'PASS',definitions:Object.keys(receiving.$defs).length,checks:checks-receivingStart,scope:'OPS08_RECEIVING_STRUCTURAL_ONLY_NOT_PHYSICAL_ACCEPTANCE',noBusinessTransactions:true}));

const lifecycle=JSON.parse(fs.readFileSync(new URL('lifecycle.schema.json',import.meta.url),'utf8'));
ajv.addSchema(lifecycle);
for(const name of Object.keys(lifecycle.$defs))ajv.getSchema(`${lifecycle.$id}#/$defs/${name}`);
const lifecycleStart=checks;
function lifecycleCheck(type,input,expected){const valid=ajv.getSchema(`${lifecycle.$id}#/$defs/${type}`);assert.equal(valid(input),expected,`${type}: ${ajv.errorsText(valid.errors)}`);checks++;}
for(const [type,causeKind] of [['HANDOVER_CONFIRMED','OUTBOUND_HANDOVER'],['DEPARTED','TRANSPORT_EVENT'],['ARRIVED','TRANSPORT_EVENT'],['RECEIVING_CONFIRMED','RECEIVING_RECEIPT']]){
 const event={...occurrence,type,causeKind,causeId:other};
 lifecycleCheck('LifecycleOccurrence',event,true);
 lifecycleCheck('LifecycleOccurrence',{...event,causeKind:causeKind==='TRANSPORT_EVENT'?'RECEIVING_RECEIPT':'TRANSPORT_EVENT'},false);
}
const lifecycleEvent={...occurrence,type:'ARRIVED',causeKind:'TRANSPORT_EVENT',causeId:other};
for(const field of ['actorId','sessionId','operationKey','email','proof','recipientId'])lifecycleCheck('LifecycleOccurrence',{...lifecycleEvent,[field]:id},false);
lifecycleCheck('LifecycleOccurrence',{...lifecycleEvent,type:'DELIVERED'},false);
lifecycleCheck('LifecycleOccurrence',{...lifecycleEvent,parcelIds:[]},false);
lifecycleCheck('Page',{items:[lifecycleEvent],nextPosition:null},true);
lifecycleCheck('Page',{items:[lifecycleEvent],nextPosition:0},false);
console.log(JSON.stringify({status:'PASS',definitions:Object.keys(lifecycle.$defs).length,checks:checks-lifecycleStart,scope:'OPS08_LIFECYCLE_METADATA_STRUCTURAL_ONLY_NOT_COMMITTED_SOURCE_OR_RECIPIENT_ACCEPTANCE',noBusinessTransactions:true}));

const originRead=JSON.parse(fs.readFileSync(new URL('handover-lifecycle-v2.schema.json',import.meta.url),'utf8'));
ajv.addSchema(originRead);
for(const name of Object.keys(originRead.$defs))ajv.getSchema(`${originRead.$id}#/$defs/${name}`);
const originStart=checks;
function originCheck(type,input,expected){const valid=ajv.getSchema(`${originRead.$id}#/$defs/${type}`);assert.equal(valid(input),expected,`${type}: ${ajv.errorsText(valid.errors)}`);checks++;}
for(const [state,version] of [['HANDOVER_CONFIRMED',2],['IN_TRANSIT',3],['ARRIVED',4],['RECEIVING',5],['RECEIVED',6]]){
 const current={...workspace,trip:{...trip,state,version},driverConfirmed:true,handover:completed,canHandover:false};
 originCheck('Workspace',current,true);originCheck('Workspace',{...current,handover:null},false);originCheck('Workspace',{...current,canHandover:true},false);
 const {seal,items,provenance,...head}=current.trip;assert.equal(provenance,'LOCAL_TEST');const row={...head,sealId:seal.id,itemCount:items.length};
 originCheck('OpsHandoverPage',{siteId:id,items:[row],total:1,nextAfter:null,canHandover:true},true);
 originCheck('OpsPlanningPage',{siteId:id,items:[row],total:1,nextAfter:null,canPrepare:true},true);
}
originCheck('Workspace',workspace,true);
originCheck('Workspace',{...workspace,trip:{...trip,state:'DELIVERED'}},false);
originCheck('Workspace',{...workspace,currentHolderId:other},false);
console.log(JSON.stringify({status:'PASS',definitions:Object.keys(originRead.$defs).length,checks:checks-originStart,scope:'ORIGIN_LIFECYCLE_READ_ONLY_NOT_CUSTODY_OR_RUNTIME_ACCEPTANCE',noBusinessTransactions:true}));
