'use strict';
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const trust = require('../../app/frontend/mobile/plugins/nativeTestTrust.cjs');
const { check } = require('./cod_ready.cjs');

const expected = { sourceSha: 'a'.repeat(40), helperSha256: 'b'.repeat(64), jarSha256: 'c'.repeat(64),
  origin: 'https://127.0.0.1:21443', certificateDerSha256: 'd'.repeat(64), originalExpiry: '2026-12-20T00:00:00Z' };
const env = { ARGOPOST_NATIVE_TEST_TRUST: '1', ARGOPOST_NATIVE_TEST_DESCRIPTOR: 'test-only',
  ARGOPOST_NATIVE_TEST_SOURCE_SHA: expected.sourceSha, ARGOPOST_NATIVE_TEST_HELPER_SHA256: expected.helperSha256,
  ARGOPOST_NATIVE_TEST_JAR_SHA256: expected.jarSha256, EXPO_PUBLIC_API_BASE_URL: expected.origin,
  EXPO_PUBLIC_COURIER_COLLECTION_MODE: '1', EXPO_PUBLIC_COURIER_COD_RECEIPTS: '1' };

test('requires the actual native trust validator, no fallback from a missing descriptor', () => {
  assert.throws(() => check(expected, env), /NATIVE_TEST_TRUST_DESCRIPTOR/);
});

test('rejects profile or independent binding drift before checking authority', () => {
  for (const key of ['EXPO_PUBLIC_API_BASE_URL', 'EXPO_PUBLIC_COURIER_COLLECTION_MODE',
    'EXPO_PUBLIC_COURIER_COD_RECEIPTS', 'ARGOPOST_NATIVE_TEST_SOURCE_SHA',
    'ARGOPOST_NATIVE_TEST_HELPER_SHA256', 'ARGOPOST_NATIVE_TEST_JAR_SHA256']) {
    assert.throws(() => check(expected, { ...env, [key]: '0' }), /COD_PROFILE_CHANGED/);
  }
  assert.throws(() => check(expected, { ...env, ARGOPOST_NATIVE_SHARED_TRUST: '1' }), /COD_PROFILE_CHANGED/);
});

test('requires TEST FULL_JAR READY with the original deadline even after trust validation', t => {
  const descriptor = { ...expected, environment: 'TEST', mode: 'FULL_JAR', phase: 'READY',
    authorityExpiresAt: expected.originalExpiry };
  const validated = { origin: expected.origin, authorityExpiresAt: Date.parse(expected.originalExpiry) };
  t.mock.method(trust, 'readReadyDescriptor', (file, binding) => {
    assert.equal(file, env.ARGOPOST_NATIVE_TEST_DESCRIPTOR);
    assert.equal(binding, expected);
    return validated;
  });
  let current = descriptor;
  t.mock.method(fs, 'readFileSync', () => JSON.stringify(current));
  check(expected, env);
  for (const delta of [{ environment: 'LOCAL' }, { mode: 'SOURCE_TEST' }, { phase: 'CLOSED' },
    { phase: 'PREPARED' }, { authorityExpiresAt: '2026-12-20T00:01:00Z' }, { certificateDerSha256: '1'.repeat(64) }]) {
    current = { ...descriptor, ...delta };
    assert.throws(() => check(expected, env), /COD_AUTHORITY_CHANGED/);
  }
  current = descriptor;
  for (const port of [5743, 19443]) {
    validated.origin = 'https://127.0.0.1:' + port;
    assert.throws(() => check(expected, env), /COD_AUTHORITY_CHANGED/);
  }
  validated.origin = expected.origin;
  validated.authorityExpiresAt += 1;
  assert.throws(() => check(expected, env), /COD_AUTHORITY_CHANGED/);
});
