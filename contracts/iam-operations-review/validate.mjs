import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';

// Proposal-only: no HTTP, database, child process, write or runtime registration.
const root = fileURLToPath(new URL('../../', import.meta.url));
const contractFile = path.join(root, 'docs/implementation/admin-iam-operations-read.contract.proposed.json');
const packetFile = path.join(root, 'docs/implementation/admin-iam-operations-read.local-test.proposed.md');
const doc = JSON.parse(fs.readFileSync(contractFile, 'utf8'));
const require = createRequire(path.join(root, 'packages/api-client/package.json'));
const Ajv = require('ajv/dist/2020.js').default, formats = require('ajv-formats');
assert.equal(require('ajv/package.json').version, '8.20.0');
assert.equal(require('ajv-formats/package.json').version, '3.0.1');
const types = ['IDENTITY_ACCOUNT_PROVISIONED', 'IDENTITY_INVITATION_RESENT', 'IDENTITY_ACCOUNT_DISABLED', 'IDENTITY_ACCOUNT_REACTIVATED'];
const statuses = { 400: 'VALIDATION_FAILED', 401: 'SESSION_INVALID', 403: 'AUTHORITY_REQUIRED', 404: 'ACCOUNT_NOT_ACCESSIBLE', 503: 'SERVICE_UNAVAILABLE' };
const base = '/admin/users/{accountId}', routes = [base + '/invitation-delivery', base + '/my-administration-events'];
const id = '10000000-0000-4000-8000-000000000001', eventId = '20000000-0000-4000-8000-000000000001';
const event = { id: eventId, type: types[0], occurredAt: '2026-11-27T00:00:00.123456Z' };
const state = { createdAt: '2026-11-26T00:00:00Z', expiresAt: '2026-11-27T00:00:00Z', status: 'PENDING', attempts: 0, nextAttemptAt: '2026-11-26T00:00:00Z', lastOutcome: null, finishedAt: null };
const delivery = { accountId: id, observedAt: '2026-11-26T00:00:01Z', coverage: 'LATEST_ORDINARY_IAM_INVITATION', invitation: state };
const page = { accountId: id, scope: 'CURRENT_ACTOR_TARGET_ACCOUNT', items: [event], nextCursor: null };
let checks = 0, links = 0, mutationControls = 0;
const check = fn => { fn(); checks++; };
function compile(document) {
  const ajv = new Ajv({ strict: true, allErrors: true, coerceTypes: false, useDefaults: false, removeAdditional: false }); formats(ajv);
  const source = JSON.parse(JSON.stringify(document.components.schemas).replaceAll('#/components/schemas/', '#/$defs/'));
  ajv.addSchema({ $id: 'https://review.example.invalid/d7', $defs: source });
  return Object.fromEntries(Object.keys(source).map(name => [name, ajv.compile({ $ref: 'https://review.example.invalid/d7#/$defs/' + name })]));
}
function policy(document) {
  assert.equal(document.openapi, '3.1.0'); assert.equal(document['x-review-status'], 'PROPOSED_NOT_APPROVED');
  assert.equal(document['x-runtime-status'], 'NOT_IMPLEMENTED'); assert.equal(document['x-no-new-migration'], true);
  assert.equal(document['x-authority'], 'CURRENT_EXACT_SYSTEM_IAM_MANAGEABLE_ORDINARY_TARGET');
  assert.equal(document['x-default-off-flag'], 'identity.iam-operations-read.enabled');
  assert.deepEqual(document.servers, [{ url: '/api/v1' }]); assert.deepEqual(Object.keys(document.paths), routes);
  assert.deepEqual(document['x-audit-events'], ['IAM_INVITATION_DELIVERY_READ', 'IAM_OWN_ADMIN_EVENTS_READ']);
  for (const route of routes) {
    const item = document.paths[route]; assert.deepEqual(Object.keys(item), ['get']); const get = item.get;
    assert.deepEqual(get.security, [{ bearerAuth: [] }]); assert.equal(get.requestBody, undefined);
    assert.deepEqual(Object.keys(get.responses).sort(), ['200', '400', '401', '403', '404', '503']);
    const names = route.endsWith('invitation-delivery') ? ['accountId'] : ['accountId', 'from', 'to', 'type', 'before', 'limit'];
    assert.deepEqual(get.parameters.map(p => p.name), names); assert.equal(get.parameters[0].in, 'path'); assert.equal(get.parameters[0].required, true);
    assert.equal(get.parameters[0].schema.not.const, '00000000-0000-0000-0000-000000000000');
    for (const response of Object.values(get.responses)) {
      assert.equal(response.headers['Cache-Control'].required, true); assert.equal(response.headers['Cache-Control'].schema.const, 'no-store');
      assert.equal(response.headers['X-Request-Id'].required, true); assert.equal(response.headers['X-Request-Id'].schema.format, 'uuid');
      assert(response.content['application/json'].schema.$ref.startsWith('#/components/schemas/'));
    }
  }
  const filters = document.paths[routes[1]].get.parameters;
  assert.equal(filters.find(p => p.name === 'from').required, true); assert.equal(filters.find(p => p.name === 'to').required, true);
  assert.deepEqual(filters.find(p => p.name === 'type').schema.enum, types);
  assert.equal(filters.find(p => p.name === 'before').schema.maxLength, 512);
  assert.equal(filters.find(p => p.name === 'limit').schema.maximum, 50);
  for (const [status, code] of Object.entries(statuses)) assert.equal(document.components.schemas['ReadError' + status].properties.code.const, code);
  for (const schema of Object.values(document.components.schemas)) assert.equal(schema.additionalProperties, false);
  assert.deepEqual(Object.keys(document.components.schemas.OwnIamAdministrationEvent.properties), ['id', 'type', 'occurredAt']);
  assert.deepEqual(document.components.schemas.OwnIamAdministrationEvent.properties.type.enum, types);
}
check(() => policy(doc));
const validators = compile(doc);
for (const [name, validator] of Object.entries(validators)) check(() => assert.equal(typeof validator, 'function', name));
for (const [route, item] of Object.entries(doc.paths)) for (const response of Object.values(item.get.responses)) {
  const name = response.content['application/json'].schema.$ref.split('/').at(-1); check(() => assert(validators[name], route));
}
check(() => assert(validators.IamInvitationDeliveryResult(delivery)));
check(() => assert(validators.IamInvitationDeliveryResult({ ...delivery, invitation: null })));
for (const status of ['PENDING', 'LEASED', 'SENT', 'FAILED', 'EXPIRED']) {
  const terminal = ['SENT', 'FAILED', 'EXPIRED'].includes(status);
  check(() => assert(validators.IamInvitationDelivery({ ...state, status, attempts: status === 'PENDING' ? 0 : 1, lastOutcome: status === 'SENT' ? 'SENT' : status === 'FAILED' ? 'PERMANENT_FAILURE' : status === 'EXPIRED' ? 'NOT_ELIGIBLE' : null, finishedAt: terminal ? '2026-11-26T00:00:01Z' : null })));
}
for (const key of ['destination', 'email', 'username', 'ciphertext', 'nonce', 'proofId', 'messageId', 'leaseId', 'verifierKeyId', 'encryptionKeyId', 'token', 'providerMessage']) {
  check(() => assert.equal(validators.IamInvitationDelivery({ ...state, [key]: 'private-value' }), false));
}
for (const invalid of [{ ...state, status: 'DELIVERED' }, { ...state, attempts: -1 }, { ...state, attempts: 11 }, { ...state, attempts: 1.5 }, { ...state, status: 'SENT', finishedAt: null, lastOutcome: 'SENT' }, { ...state, finishedAt: '2026-11-26T00:00:01Z' }, { ...state, status: 'SENT', finishedAt: '2026-11-26T00:00:01Z', lastOutcome: 'TRANSIENT_FAILURE' }, { ...state, lastOutcome: 'SMTP_PRIVATE_ERROR' }]) check(() => assert.equal(validators.IamInvitationDelivery(invalid), false));
for (const invalid of [{ ...state, status: 'LEASED', attempts: 0 }, { ...state, lastOutcome: 'SENT' }, { ...state, status: 'FAILED', attempts: 1, lastOutcome: 'NOT_ELIGIBLE', finishedAt: '2026-11-26T00:00:01Z' }, { ...state, status: 'EXPIRED', lastOutcome: 'PERMANENT_FAILURE', finishedAt: '2026-11-26T00:00:01Z' }]) check(() => assert.equal(validators.IamInvitationDelivery(invalid), false));
check(() => assert.equal(validators.IamInvitationDeliveryResult({ ...delivery, coverage: 'ALL_QUEUES_HEALTHY' }), false));
check(() => assert.equal(validators.IamInvitationDeliveryResult({ ...delivery, healthy: true }), false));
for (const type of types) check(() => assert(validators.OwnIamAdministrationEvent({ ...event, type })));
for (const type of ['IDENTITY_LOGIN', 'STAFF_LOGIN', 'CUSTOMER_LOGIN', 'IDENTITY_GRANTS_REPLACED', 'IAM_OWN_ADMIN_EVENTS_READ']) check(() => assert.equal(validators.OwnIamAdministrationEvent({ ...event, type }), false));
for (const key of ['reason', 'requestId', 'actorId', 'targetId', 'email', 'sessionId', 'proof']) check(() => assert.equal(validators.OwnIamAdministrationEvent({ ...event, [key]: 'private-value' }), false));
check(() => assert(validators.OwnIamAdministrationEventPage(page)));
check(() => assert(validators.OwnIamAdministrationEventPage({ ...page, items: [] })));
for (const invalid of [{ ...page, scope: 'ALL_ACTORS' }, { ...page, items: Array.from({ length: 51 }, () => event) }, { ...page, nextCursor: 'x'.repeat(513) }, { ...page, nextCursor: '../foreign' }, { ...page, total: 999 }, { ...page, accountId: '00000000-0000-0000-0000-000000000000' }]) check(() => assert.equal(validators.OwnIamAdministrationEventPage(invalid), false));
for (const [status, code] of Object.entries(statuses)) {
  const error = { code, message: 'Request rejected.', requestId: id }, validate = validators['ReadError' + status];
  check(() => assert(validate(error))); check(() => assert.equal(validate({ ...error, code: 'SQL_OR_PROVIDER_DETAIL' }), false)); check(() => assert.equal(validate({ ...error, privateDetail: 'secret' }), false));
}
const mutate = (name, change) => { const changed = structuredClone(doc); change(changed); check(() => assert.throws(() => policy(changed), undefined, name)); mutationControls++; };
mutate('unreviewed runtime promotion', d => { d['x-runtime-status'] = 'IMPLEMENTED'; });
mutate('auth removed', d => { d.paths[routes[0]].get.security = []; });
mutate('POST added', d => { d.paths[routes[0]].post = {}; });
mutate('actor override', d => { d.paths[routes[1]].get.parameters.push({ name: 'actorId', in: 'query' }); });
mutate('no-store weakened', d => { d.paths[routes[0]].get.responses['200'].headers['Cache-Control'].schema.const = 'public'; });
mutate('missing unavailable status', d => { delete d.paths[routes[0]].get.responses['503']; });
mutate('private reason', d => { d.components.schemas.OwnIamAdministrationEvent.properties.reason = { type: 'string' }; });
mutate('extra fields allowed', d => { d.components.schemas.IamInvitationDelivery.additionalProperties = true; });
mutate('foreign session type allowed', d => { d.components.schemas.OwnIamAdministrationEvent.properties.type.enum.push('STAFF_LOGIN'); });
mutate('limit widened', d => { d.paths[routes[1]].get.parameters.find(p => p.name === 'limit').schema.maximum = 500; });
mutate('migration introduced', d => { d['x-no-new-migration'] = false; });
mutate('wrong FK read target category', d => { d['x-authority'] = 'REALM_AUDIT_GLOBAL'; });
for (const match of fs.readFileSync(packetFile, 'utf8').matchAll(/\]\(([^)]+)\)/g)) {
  if (match[1].includes('://') || match[1].startsWith('#')) continue;
  check(() => assert(fs.existsSync(path.resolve(path.dirname(packetFile), match[1].split('#')[0])))); links++;
}
const expected = '499b9134871b38250e8056096dc9415c8b6b522531484325c9d3922846335171';
check(() => assert.equal(createHash('sha256').update(fs.readFileSync(path.join(root, 'contracts/openapi/identity-access.yaml'))).digest('hex'), expected));
const accepted = JSON.parse(fs.readFileSync(path.join(root, 'contracts/openapi/admin-iam-operations.yaml'), 'utf8'));
check(() => assert.equal(accepted['x-review-status'], 'ACCEPTED_FOR_SOURCE_TEST_D7'));
check(() => assert.deepEqual(accepted.paths, doc.paths)); check(() => assert.deepEqual(accepted.components, doc.components));
check(() => assert.equal(accepted['x-default-off-flag'], doc['x-default-off-flag']));
for (const key of ['x-authority', 'x-no-new-migration', 'x-audit-events']) check(() => assert.deepEqual(accepted[key], doc[key]));
check(() => assert.deepEqual(accepted.servers, doc.servers));
check(() => assert.equal(accepted['x-runtime-status'], 'SOURCE_TEST_IMPLEMENTATION'));
console.log(JSON.stringify({ status: 'passed', checks, mutationControls, links, schemas: Object.keys(validators).length, scope: 'CONTRACT_ONLY_NOT_RUNTIME' }));
