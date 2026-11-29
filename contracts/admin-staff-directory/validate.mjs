// Local schema/policy checks only. No HTTP, process, credentials or runtime acceptance claim.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const require = createRequire(path.join(root, 'packages/api-client/package.json'));
assert.equal(require('ajv/package.json').version, '8.20.0'); assert.equal(require('ajv-formats/package.json').version, '3.0.1');
const Ajv = require('ajv/dist/2020.js').default, formats = require('ajv-formats');
const doc = JSON.parse(fs.readFileSync(path.join(root, 'contracts/openapi/admin-staff-directory.yaml'), 'utf8'));
const identity = JSON.parse(fs.readFileSync(path.join(root, 'contracts/openapi/identity-access.yaml'), 'utf8'));
const namespace = 'https://contracts.example.invalid/staff', other = 'https://contracts.example.invalid/identity';
function schema(value, context) {
  if (Array.isArray(value)) return value.map(item => schema(item, context)); if (!value || typeof value !== 'object') return value;
  return Object.fromEntries(Object.entries(value).filter(([key]) => !key.startsWith('x-') && key !== 'example').map(([key, item]) => [key, key === '$ref' ? item.startsWith('identity-access.yaml#') ? item.replace('identity-access.yaml#/components/schemas/', other + '#/$defs/') : item.replace('#/components/schemas/', context + '#/$defs/') : schema(item, context)]));
}
const ajv = new Ajv({ strict: true, allErrors: true, coerceTypes: false, removeAdditional: false, useDefaults: false }); formats(ajv);
ajv.addSchema({ $id: other, $defs: schema(identity.components.schemas, other) }); ajv.addSchema({ $id: namespace, $defs: schema(doc.components.schemas, namespace) });
let checks = 0; const check = (fn) => { fn(); checks++; };
check(() => assert.equal(doc['x-review-status'], 'ACCEPTED_FOR_SOURCE_TEST_D4'));
check(() => assert.deepEqual(Object.keys(doc.paths), ['/admin/staff', '/admin/staff/{accountId}']));
for (const [name, item] of Object.entries(doc.paths)) {
  check(() => assert.deepEqual(Object.keys(item), ['get'])); check(() => assert.deepEqual(item.get.security, [{ bearerAuth: [] }]));
  check(() => assert.deepEqual(Object.keys(item.get.responses), name.includes('{') ? ['200', '400', '401', '403', '404', '503'] : ['200', '400', '401', '403', '503']));
  for (const response of Object.values(item.get.responses)) { check(() => assert.equal(response.headers['Cache-Control'].schema.const, 'no-store')); check(() => assert(ajv.compile(schema(response.content['application/json'].schema, namespace)))); }
}
const validators = Object.fromEntries(Object.keys(doc.components.schemas).map(name => { const validator = ajv.compile({ $ref: namespace + '#/$defs/' + name }); checks++; return [name, validator]; }));
const id = '10000000-0000-4000-8000-000000000001';
const item = { id, username: 'staff.synthetic', displayName: 'Synthetic Staff', emailMasked: 's•••@example.invalid', accountStatus: 'ACTIVE', emailVerified: true, principalState: 'ACTIVE', accountVersion: 2, principalVersion: 2 };
const sources = { employment: 'SOURCE_NOT_IMPLEMENTED', unitAssignments: 'SOURCE_NOT_IMPLEMENTED', accountSecurity: 'SOURCE_NOT_IMPLEMENTED' };
for (const [name, value] of [['StaffDirectoryItem', item], ['StaffDirectorySources', sources], ['StaffDirectoryPage', { items: [item], nextCursor: null, sources }], ['StaffDirectoryDetail', { item, sources }]]) check(() => assert(validators[name](value)));
for (const value of [{ ...item, email: 'private@example.invalid' }, { ...item, accountStatus: 'EMPLOYED' }, { ...item, principalState: 'EMPLOYED' }, { ...item, accountVersion: 0 }, { ...item, principalVersion: 9007199254740992 }, { ...item, id: '00000000-0000-0000-0000-000000000000' }]) check(() => assert.equal(validators.StaffDirectoryItem(value), false));
check(() => assert.equal(validators.StaffDirectorySources({ ...sources, employment: 'ACTIVE' }), false));
check(() => assert.equal(validators.StaffDirectoryPage({ items: [], nextCursor: null, sources, total: 0 }), false));
const proposal = JSON.parse(fs.readFileSync(path.join(root, 'docs/implementation/admin-staff-directory-contract.proposed.json'), 'utf8'));
check(() => assert.deepEqual(doc.components.schemas, proposal.components.schemas));
check(() => assert.equal(doc['x-no-new-migration'], true));
console.log(JSON.stringify({ status: 'PASS', checks, operations: 2, schemas: 4, scope: 'CONTRACT_ONLY_NOT_RUNTIME' }));
