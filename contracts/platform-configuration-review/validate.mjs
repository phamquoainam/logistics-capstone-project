import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';

// Proposal-only structural controls: no runtime registration, DB, HTTP or writes.
const root = fileURLToPath(new URL('../../', import.meta.url));
const packet = path.join(root, 'docs/implementation/admin-platform-configuration-read.local-test.proposed.md');
const document = JSON.parse(fs.readFileSync(path.join(root, 'docs/implementation/admin-platform-configuration-read.contract.proposed.json'), 'utf8'));
const require = createRequire(path.join(root, 'packages/api-client/package.json'));
const Ajv = require('ajv/dist/2020.js').default, formats = require('ajv-formats');
assert.equal(require('ajv/package.json').version, '8.20.0');
assert.equal(require('ajv-formats/package.json').version, '3.0.1');
const route = '/admin/platform/configuration';
const keys = ['identity.admin-dashboard.enabled', 'identity.admin-onboarding.enabled', 'identity.iam-onboarding.enabled', 'identity.iam-onboarding.delivery-enabled', 'identity.staff-directory.enabled', 'identity.security-events.enabled', 'identity.iam-operations-read.enabled', 'merchant.admin-governance.enabled'];
const codes = { 400: 'VALIDATION_FAILED', 401: 'SESSION_INVALID', 403: 'ACCESS_DENIED', 503: 'SERVICE_UNAVAILABLE' };
let checks = 0, mutationControls = 0, links = 0;
const check = action => { action(); checks++; };
function policy(doc) {
  assert.equal(doc.openapi, '3.1.0');
  assert.equal(doc['x-review-status'], 'PROPOSED_NOT_APPROVED');
  assert.equal(doc['x-runtime-status'], 'NOT_IMPLEMENTED');
  assert.equal(doc['x-default-off-flag'], 'platform.admin-configuration-read.enabled');
  assert.deepEqual(doc['x-required-permissions'], ['ADMIN_DASHBOARD_READ', 'ADMIN_TECHNICAL_READ']);
  assert.equal(doc['x-source'], 'FIXED_ALLOWLIST_IMMUTABLE_STARTUP_SNAPSHOT');
  assert.equal(doc['x-read-audit'], 'NO_NEW_PERSISTED_READ_AUDIT');
  assert.equal(doc['x-no-new-migration'], true);
  assert.deepEqual(doc['x-allowlist'], keys);
  assert.deepEqual(doc.servers, [{ url: '/api/v1' }]);
  assert.deepEqual(Object.keys(doc.paths), [route]);
  assert.deepEqual(Object.keys(doc.paths[route]), ['get']);
  const get = doc.paths[route].get;
  assert.deepEqual(get.security, [{ bearerAuth: [] }]);
  assert.deepEqual(get.parameters, []); assert.equal(get.requestBody, undefined);
  assert.equal(get['x-reject-query-and-body'], true);
  assert.deepEqual(Object.keys(get.responses).sort(), ['200', '400', '401', '403', '503']);
  for (const [status, response] of Object.entries(get.responses)) {
    for (const [header, value] of Object.entries({ 'Cache-Control': 'no-store', 'Referrer-Policy': 'no-referrer', 'X-Content-Type-Options': 'nosniff' })) {
      assert.equal(response.headers[header].required, true); assert.equal(response.headers[header].schema.const, value);
    }
    assert.equal(response.headers['X-Request-Id'].required, true);
    assert.equal(response.headers['X-Request-Id'].schema.format, 'uuid');
    assert.equal(response.content['application/json'].schema.$ref, '#/components/schemas/' + (status === '200' ? 'StartupConfiguration' : 'ConfigurationError' + status));
  }
  const s = doc.components.schemas;
  assert.deepEqual(Object.keys(s.StartupConfiguration.properties), ['scope', 'environment', 'rollout', 'capturedAt', 'observedAt', 'access', 'flags', 'coverage']);
  assert.deepEqual(s.StartupConfiguration.properties.environment.enum, ['LOCAL', 'TEST']);
  assert.equal(s.StartupConfiguration.properties.scope.const, 'CURRENT_DEPLOYMENT_STARTUP');
  assert.equal(s.StartupConfiguration.properties.rollout.const, 'SANDBOX');
  assert.equal(s.StartupConfiguration.properties.access.const, 'READ_ONLY_RESTART_REQUIRED');
  const flags = s.StartupConfiguration.properties.flags;
  assert.equal(flags.minItems, 8); assert.equal(flags.maxItems, 8); assert.equal(flags.items, false);
  assert.deepEqual(flags.prefixItems.map(item => item.allOf[1].properties.key.const), keys);
  assert.deepEqual(s.ConfigurationFlag.properties.key.enum, keys);
  assert.deepEqual(s.ConfigurationFlag.oneOf.map(item => [item.properties.key.const, item.properties.owner.const]), keys.map(key => [key, key.split('.')[0]]));
  assert.deepEqual(Object.keys(s.ConfigurationFlag.properties), ['key', 'owner', 'schema', 'sensitivity', 'configuredEnabled']);
  assert.equal(s.ConfigurationFlag.properties.configuredEnabled.type, 'boolean');
  assert.equal(s.ConfigurationFlag.properties.schema.const, 'BOOLEAN');
  assert.equal(s.ConfigurationFlag.properties.sensitivity.const, 'NON_SECRET_OPERATIONAL_METADATA');
  assert.deepEqual(Object.keys(s.ConfigurationCoverage.properties), ['configurationVersions', 'changeApprovals', 'scheduledRollouts', 'runtimeHealth']);
  for (const [key, schema] of Object.entries(s.ConfigurationCoverage.properties)) assert.equal(schema.const, key === 'runtimeHealth' ? 'NOT_INFERRED' : 'SOURCE_NOT_IMPLEMENTED');
  for (const [status, code] of Object.entries(codes)) {
    assert.equal(s['ConfigurationError' + status].properties.code.const, code);
    assert.equal(s['ConfigurationError' + status].properties.message.const, 'Request rejected.');
  }
  for (const schema of Object.values(s)) { assert.equal(schema.additionalProperties, false); assert.deepEqual(schema.required, Object.keys(schema.properties)); }
}
check(() => policy(document));
const ajv = new Ajv({ strict: true, allErrors: true, coerceTypes: false, useDefaults: false, removeAdditional: false });
ajv.addKeyword({ keyword: 'x-invariants', schemaType: 'array', valid: true }); formats(ajv);
const defs = JSON.parse(JSON.stringify(document.components.schemas).replaceAll('#/components/schemas/', '#/$defs/'));
ajv.addSchema({ $id: 'https://review.example.invalid/d8', $defs: defs });
const validators = Object.fromEntries(Object.keys(defs).map(name => [name, ajv.compile({ $ref: 'https://review.example.invalid/d8#/$defs/' + name })]));
const value = { scope: 'CURRENT_DEPLOYMENT_STARTUP', environment: 'LOCAL', rollout: 'SANDBOX', capturedAt: '2026-11-27T00:00:00Z', observedAt: '2026-11-27T00:00:01Z', access: 'READ_ONLY_RESTART_REQUIRED', flags: keys.map(key => ({ key, owner: key.split('.')[0], schema: 'BOOLEAN', sensitivity: 'NON_SECRET_OPERATIONAL_METADATA', configuredEnabled: false })), coverage: { configurationVersions: 'SOURCE_NOT_IMPLEMENTED', changeApprovals: 'SOURCE_NOT_IMPLEMENTED', scheduledRollouts: 'SOURCE_NOT_IMPLEMENTED', runtimeHealth: 'NOT_INFERRED' } };
const valid = candidate => validators.StartupConfiguration(candidate);
check(() => assert(valid(value)));
check(() => assert(valid({ ...value, environment: 'TEST' })));
for (const [index, flag] of value.flags.entries()) {
  check(() => assert(validators.ConfigurationFlag(flag)));
  const enabled = structuredClone(value); enabled.flags[index].configuredEnabled = true;
  check(() => assert(valid(enabled)));
}
for (const key of Object.keys(value)) { const invalid = structuredClone(value); delete invalid[key]; check(() => assert.equal(valid(invalid), false, key)); }
for (const key of ['secret', 'email', 'smtpPassword', 'awsAccessKey', 'jdbcUrl', 'version', 'approvalId', 'organizationId', 'healthy', 'enabled']) check(() => assert.equal(valid({ ...value, [key]: 'sentinel-private' }), false));
for (const [key, bad] of Object.entries({ scope: 'ALL_ENVIRONMENTS', environment: 'PRODUCTION', rollout: 'PILOT', access: 'WRITE', capturedAt: '2026-11-27T07:00:00+07:00', observedAt: '2026-02-30T00:00:00Z' })) check(() => assert.equal(valid({ ...value, [key]: bad }), false));
for (const stamp of ['2026-11-27T00:00:00.1234567Z', '2026-11-27 00:00:00Z', '2026-11-27T00:00:00z']) check(() => assert.equal(valid({ ...value, observedAt: stamp }), false));
for (const flags of [[], value.flags.slice(1), [...value.flags, value.flags[0]], [...value.flags].reverse(), [value.flags[0], value.flags[0], ...value.flags.slice(2)]]) check(() => assert.equal(valid({ ...value, flags }), false));
for (const change of [{ key: 'customer.security.current-encryption-key' }, { owner: 'merchant' }, { schema: 'STRING' }, { sensitivity: 'SECRET' }, { configuredEnabled: 'false' }, { configuredEnabled: 0 }, { configuredEnabled: null }, { healthy: true }, { version: 'v1' }]) {
  const invalid = structuredClone(value); Object.assign(invalid.flags[0], change); check(() => assert.equal(valid(invalid), false));
}
for (const key of Object.keys(value.coverage)) check(() => assert.equal(valid({ ...value, coverage: { ...value.coverage, [key]: 'IMPLEMENTED' } }), false));
// Explicit proposal invariant fixture; not evidence of application enforcement.
const micros = stamp => { const [seconds, fraction = ''] = stamp.slice(0, -1).split('.'); return BigInt(Date.parse(seconds + 'Z')) * 1000n + BigInt(fraction.padEnd(6, '0')); };
const temporal = candidate => valid(candidate) && micros(candidate.observedAt) >= micros(candidate.capturedAt);
check(() => assert(temporal(value)));
check(() => assert.equal(temporal({ ...value, capturedAt: '2026-11-27T00:00:02Z' }), false));
check(() => assert(temporal({ ...value, capturedAt: '2026-11-27T00:00:00.123455Z', observedAt: '2026-11-27T00:00:00.123456Z' })));
check(() => assert.equal(temporal({ ...value, capturedAt: '2026-11-27T00:00:00.123456Z', observedAt: '2026-11-27T00:00:00.123455Z' }), false));
check(() => assert(temporal({ ...value, capturedAt: value.observedAt })));
const requestId = '10000000-0000-4000-8000-000000000001';
for (const [status, code] of Object.entries(codes)) {
  const error = { code, message: 'Request rejected.', requestId }, validate = validators['ConfigurationError' + status];
  check(() => assert(validate(error)));
  for (const invalid of [{ ...error, code: 'SQL_DETAIL' }, { ...error, message: 'PRIVATE_PROVIDER_ERROR' }, { ...error, requestId: 'not-a-uuid' }, { ...error, trace: 'secret' }]) check(() => assert.equal(validate(invalid), false));
}
const mutate = (label, change) => { const copy = structuredClone(document); change(copy); check(() => assert.throws(() => policy(copy), undefined, label)); mutationControls++; };
mutate('unreviewed runtime promotion', d => { d['x-runtime-status'] = 'IMPLEMENTED'; });
mutate('IAM authority substituted', d => { d['x-required-permissions'] = ['IDENTITY_MANAGEMENT']; });
mutate('auth omitted', d => { d.paths[route].get.security = []; });
mutate('write added', d => { d.paths[route].post = {}; });
mutate('arbitrary key query', d => { d.paths[route].get.parameters.push({ name: 'key', in: 'query' }); });
mutate('arbitrary source', d => { d['x-source'] = 'ALL_ENVIRONMENT_PROPERTIES'; });
mutate('missing 503', d => { delete d.paths[route].get.responses['503']; });
mutate('response schema miswired', d => { d.paths[route].get.responses['200'].content['application/json'].schema.$ref = '#/components/schemas/ConfigurationError503'; });
mutate('cache weakened', d => { d.paths[route].get.responses['200'].headers['Cache-Control'].schema.const = 'public'; });
mutate('private field added', d => { d.components.schemas.ConfigurationFlag.properties.value = { type: 'string' }; });
mutate('closed body weakened', d => { d.components.schemas.StartupConfiguration.additionalProperties = true; });
mutate('missing source promoted', d => { d.components.schemas.ConfigurationCoverage.properties.changeApprovals.const = 'IMPLEMENTED'; });
mutate('owner swapped', d => { d.components.schemas.ConfigurationFlag.oneOf[0].properties.owner.const = 'merchant'; });
mutate('migration introduced', d => { d['x-no-new-migration'] = false; });
mutate('read audit semantics changed', d => { d['x-read-audit'] = 'AUDIT_READ_ONLY_TRANSACTION_WRITE'; });
for (const match of fs.readFileSync(packet, 'utf8').matchAll(/\]\(([^)]+)\)/g)) {
  if (match[1].includes('://') || match[1].startsWith('#')) continue;
  check(() => assert(fs.existsSync(path.resolve(path.dirname(packet), match[1].split('#')[0])))); links++;
}
check(() => assert.equal(createHash('sha256').update(fs.readFileSync(path.join(root, 'contracts/openapi/identity-access.yaml'))).digest('hex'), '499b9134871b38250e8056096dc9415c8b6b522531484325c9d3922846335171'));
const accepted = JSON.parse(fs.readFileSync(path.join(root, 'contracts/openapi/admin-platform-configuration.yaml'), 'utf8'));
check(() => assert.equal(accepted['x-review-status'], 'ACCEPTED_FOR_SOURCE_TEST_D8'));
check(() => assert.equal(accepted['x-runtime-status'], 'SOURCE_TEST_IMPLEMENTATION'));
for (const key of ['servers', 'paths', 'components', 'x-required-permissions', 'x-source', 'x-read-audit', 'x-no-new-migration', 'x-allowlist', 'x-default-off-flag']) check(() => assert.deepEqual(accepted[key], document[key]));
console.log(JSON.stringify({ status: 'passed', checks, mutationControls, schemas: Object.keys(validators).length, links, scope: 'PROPOSAL_ONLY_NOT_RUNTIME' }));
