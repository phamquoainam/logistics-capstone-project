import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import Ajv from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';

// Serialized Java component data. These fixtures prove no committed routing or Runtime authority.
const fixtures = JSON.parse(readFileSync(new URL('./fixtures/linehaul-route.json', import.meta.url), 'utf8'));
const schemaRoot = new URL('../../../contracts/linehaul-transfer/', import.meta.url);
const planning = JSON.parse(readFileSync(new URL('planning.schema.json', schemaRoot), 'utf8'));
const schema = JSON.parse(readFileSync(new URL('effective-route.schema.json', schemaRoot), 'utf8'));
const ajv = new Ajv({ strict: true, allErrors: true });
addFormats(ajv);
ajv.addSchema(planning).addSchema(schema);
const validators = Object.fromEntries(Object.keys(schema.$defs).map(name =>
  [name, ajv.compile({ $ref: `${schema.$id}#/$defs/${name}` })]));
const copy = structuredClone;
function check(name, input, accepted) {
  const original = JSON.stringify(input);
  assert.equal(validators[name](input), accepted, `${name}: ${JSON.stringify(validators[name].errors)}`);
  assert.equal(JSON.stringify(input), original, 'validator must not coerce, drop or fabricate facts');
}
function change(value, field, replacement) { const input = copy(value); input[field] = replacement; return input; }

test('all six strict routing definitions accept actual Java component serializations without inventing availability', () => {
  assert.equal(fixtures.kind, 'SERIALIZED_CONTRACT_COMPONENT_FIXTURES_NOT_RUNTIME');
  assert.equal(Object.keys(validators).length, 6);
  check('Original', fixtures.original, true);
  check('Rerouted', fixtures.rerouted, true);
  check('EffectiveRoute', fixtures.original, true);
  check('EffectiveRoute', fixtures.rerouted, true);
  check('Continuation', fixtures.rerouted.continuations[0], true);
  check('RoutingOccurrence', fixtures.event, true);
  check('RoutingPage', fixtures.page, true);
  // A routing revision returning to the original receiver is still a recorded amendment.
  const returned = copy(fixtures.rerouted); returned.effectiveLeg = copy(fixtures.original.effectiveLeg);
  check('EffectiveRoute', returned, true);
  // A zero-hop plan means its selected final is this effective receiver, not a physical arrival.
  const direct = copy(fixtures.rerouted); direct.continuations = [{ finalSiteId: direct.effectiveLeg.destinationSiteId, hops: [] }];
  check('EffectiveRoute', direct, true);
});

test('routing discriminators, required proof/version fields and closed objects reject legacy ambiguity', () => {
  for (const sample of [fixtures.original, fixtures.rerouted]) {
    for (const field of Object.keys(sample)) {
      const missing = copy(sample); delete missing[field]; check('EffectiveRoute', missing, false);
    }
    for (const [field, value] of [['schemaVersion', 'LINEHAUL_TRIP_1'], ['tripVersion', 0],
      ['assignmentVersion', 9007199254740992], ['routeKind', 'CLEAR'], ['tripId', '00000000-0000-0000-0000-000000000000'],
      ['currentHolder', 'COURIER'], ['eligible', true]]) check('EffectiveRoute', change(sample, field, value), false);
  }
  for (const [field, value] of [['routeVersion', 1], ['routeRevisionId', fixtures.rerouted.routeRevisionId],
    ['continuationStatus', 'APPROVED'], ['continuations', fixtures.rerouted.continuations]])
    check('EffectiveRoute', change(fixtures.original, field, value), false);
  for (const [field, value] of [['routeVersion', 0], ['routeRevisionId', null], ['continuationStatus', 'NOT_CAPTURED'],
    ['continuations', []]]) check('EffectiveRoute', change(fixtures.rerouted, field, value), false);
  const unknownRoute = copy(fixtures.rerouted); unknownRoute.effectiveLeg.actualArrival = true;
  check('EffectiveRoute', unknownRoute, false);
});

test('routing metadata cannot claim physical movement, disclose actors or silently lose exact Parcel identity', () => {
  for (const field of Object.keys(fixtures.event)) {
    const missing = copy(fixtures.event); delete missing[field]; check('RoutingOccurrence', missing, false);
  }
  for (const [field, value] of [['movementId', fixtures.event.id], ['actorId', fixtures.event.id], ['reason', 'private'],
    ['photoUri', 'file:///private'], ['type', 'ARRIVED'], ['occurredAt', 'yesterday'], ['position', 0],
    ['routeVersion', 0], ['siteCode', ''], ['parcelIds', []], ['parcelIds', [fixtures.event.parcelIds[0], fixtures.event.parcelIds[0]]]])
    check('RoutingOccurrence', change(fixtures.event, field, value), false);
  check('RoutingPage', { items: [], nextPosition: null }, true);
  check('RoutingPage', { items: [], nextPosition: 0 }, false);
  check('RoutingPage', { items: [], nextPosition: null, available: true }, false);
});

test('accepted local policy and indexed-feed bounds stay explicit without claiming path continuity', () => {
  const plan = fixtures.rerouted.continuations[0];
  check('Continuation', { ...plan, hops: Array(4).fill(plan.hops[0]) }, true);
  check('Continuation', { ...plan, hops: Array(5).fill(plan.hops[0]) }, false);
  // Structural acceptance is never an assertion that repeated links form a valid business path.
  const route = copy(fixtures.rerouted); route.continuations = Array(200).fill(plan);
  check('EffectiveRoute', route, true); route.continuations.push(plan); check('EffectiveRoute', route, false);
  const event = copy(fixtures.event);
  event.parcelIds = Array.from({ length: 200 }, (_, i) => `11111111-1111-4111-8111-${String(i + 1).padStart(12, '0')}`);
  check('RoutingOccurrence', event, true); event.parcelIds.push('22222222-2222-4222-8222-222222222222');
  check('RoutingOccurrence', event, false);
  check('RoutingPage', { items: Array(50).fill(fixtures.event), nextPosition: null }, true);
  check('RoutingPage', { items: Array(51).fill(fixtures.event), nextPosition: null }, false);
});


const transport = JSON.parse(readFileSync(new URL('transport.schema.json', schemaRoot), 'utf8'));
const routedTransport = JSON.parse(readFileSync(new URL('transport-routing.schema.json', schemaRoot), 'utf8'));
ajv.addSchema(transport).addSchema(routedTransport);
const transportType = (name) => ajv.getSchema(routedTransport.$id + '#/$defs/' + name);
const legacyType = (name) => ajv.getSchema(transport.$id + '#/$defs/' + name);

test('routed DEPART and ARRIVE require the route revision seen by the Courier', () => {
  const accepts = transportType('MilestoneRequest');
  const revision = fixtures.rerouted.routeRevisionId;
  for (const routing of [{ routeVersion: 0, routeRevisionId: null }, { routeVersion: 1, routeRevisionId: revision }]) {
    assert.equal(accepts({ routing }), true);
    assert.equal(legacyType('MilestoneRequest')({ routing }), false);
  }
  assert.equal(legacyType('MilestoneRequest')({}), true);
  for (const input of [{}, { routing: null }, { routing: { routeVersion: 0 } },
    { routing: { routeVersion: 0, routeRevisionId: revision } }, { routing: { routeVersion: 1, routeRevisionId: null } },
    { routing: { routeVersion: 1, routeRevisionId: '00000000-0000-0000-0000-000000000000' } },
    ...[-1, 1.5, '1', 2 ** 53].map(routeVersion => ({ routing: { routeVersion, routeRevisionId: revision } })),
    { routing: { routeVersion: 1, routeRevisionId: revision, destinationSiteId: revision } },
    { routing: { routeVersion: 1, routeRevisionId: revision }, expectedVersion: 2 }]) {
    assert.equal(accepts(input), false);
  }
});

const original = { ...fixtures.original, tripVersion: 3 };
const current = { ...fixtures.rerouted, tripVersion: 4 };
const when = '2026-01-01T00:00:00Z';
const [parcelId] = fixtures.event.parcelIds;
const summary = {
  id: current.tripId, code: 'AP-T-' + current.tripId.replaceAll('-', ''), version: 4, state: 'IN_TRANSIT',
  manifestId: current.manifestId, manifestVersion: current.manifestVersion, route: original.effectiveLeg,
  assignment: { id: current.assignmentId, version: current.assignmentVersion, driverId: parcelId, driverDisplayName: 'Test Driver' },
  createdAt: when, updatedAt: when, sealId: current.sealId, itemCount: 1
};

test('the Transport list keeps the immutable Trip route alongside its current leg', () => {
  const accepts = transportType('CourierTripPage');
  const row = { trip: summary, effectiveRoute: current };
  const page = { schemaVersion: 'LINEHAUL_TRANSPORT_PAGE_ROUTING_2', items: [row], total: 1, nextAfter: null };
  assert.notEqual(row.trip.route.destinationSiteId, row.effectiveRoute.effectiveLeg.destinationSiteId);
  assert.equal(accepts(page), true);
  assert.equal(accepts({ ...page, items: [], total: 0 }), true);
  assert.equal(accepts({ ...page, schemaVersion: 'LINEHAUL_TRIP_PAGE_ROUTING_2' }), false);
  assert.equal(accepts({ ...page, items: [summary] }), false);
  assert.equal(accepts({ ...page, items: [{ ...row, effectiveRoute: null }] }), false);
  assert.equal(accepts({ ...page, items: Array(51).fill(row) }), false);
});

test('a reroute preserves the departure snapshot in detail, receipt and replay', () => {
  const { sealId, itemCount, ...tripFields } = summary;
  const trip = { ...tripFields, seal: { id: sealId, manifestVersion: summary.manifestVersion, sealedAt: when },
    items: [{ parcelId, shipmentId: fixtures.event.shipmentId, barcode: 'AP-P-' + parcelId.replaceAll('-', '') }], provenance: 'LOCAL_TEST' };
  const departure = { id: parcelId, operation: 'DEPART', tripVersion: original.tripVersion, occurredAt: when,
    handoverId: fixtures.event.id, departureEventId: null };
  const workspace = { schemaVersion: 'LINEHAUL_TRANSPORT_ROUTING_2', trip, handoverId: departure.handoverId,
    departure, arrival: null, courierHeldParcelIds: [parcelId], canDepart: false, canArrive: true,
    effectiveRoute: current, departureRoute: original, arrivalRoute: null };
  const accepts = transportType('Workspace');
  assert.equal(accepts(workspace), true);
  for (const invalid of [{ ...workspace, departureRoute: null }, { ...workspace, arrivalRoute: current },
    { ...workspace, canDepart: true }, { ...workspace, effectiveRoute: null }, { ...workspace, actorId: parcelId }]) {
    assert.equal(accepts(invalid), false);
  }
  assert.equal(legacyType('Workspace')(workspace), false);
  const arrivedRoute = { ...current, tripVersion: 5 };
  const arrived = { ...workspace, trip: { ...trip, state: 'ARRIVED', version: 5 }, arrivalRoute: arrivedRoute,
    effectiveRoute: arrivedRoute, arrival: { ...departure, id: fixtures.event.shipmentId, operation: 'ARRIVE',
      tripVersion: 5, departureEventId: departure.id }, canArrive: false };
  for (const replayed of [false, true]) {
    const receipt = { operationId: fixtures.event.id, targetId: trip.id, operation: 'TRANSPORT_ARRIVE',
      committedVersion: 5, outcome: 'COMMITTED', replayed };
    assert.equal(transportType('Result')({ workspace: arrived, receipt }), true);
    assert.equal(transportType('Result')({ workspace: { ...arrived, arrivalRoute: null }, receipt }), false);
    assert.equal(transportType('Result')({ workspace: arrived }), false);
  }
});
