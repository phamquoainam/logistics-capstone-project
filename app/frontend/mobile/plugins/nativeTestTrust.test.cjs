const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { X509Certificate, createHash, randomBytes } = require('node:crypto');
const { AndroidConfig } = require('expo/config-plugins');
const { readBuildDescriptor, readReadyDescriptor, environmentOptions, applyDebugTrust, REFERENCE, XML, PEM, MANIFEST } = require('./nativeTestTrust.cjs');

let temporary, descriptor, expected, validPem, invalidSanPem;
const sha = (value) => createHash('sha256').update(value).digest('hex');
const full = (relative) => path.join(temporary, relative);
const write = (relative, value) => {
  const file = full(relative); fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, typeof value === 'string' ? value : JSON.stringify(value)); return file;
};
const input = (value = descriptor) => write('descriptor.json', value);
const env = () => ({ ARGOPOST_NATIVE_TEST_TRUST: '1', ARGOPOST_NATIVE_TEST_DESCRIPTOR: input(),
  ARGOPOST_NATIVE_TEST_SOURCE_SHA: expected.sourceSha, ARGOPOST_NATIVE_TEST_HELPER_SHA256: expected.helperSha256 });
const mutate = (change) => ({ ...descriptor, ...change });
const manifest = (attributes) => `<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application ${attributes} /></manifest>`;
const android = (name, extra = '') => {
  const root = full(name);
  write(`${name}/${MANIFEST}`, manifest(`android:usesCleartextTraffic="true" ${extra}`));
  write(`${name}/app/src/main/AndroidManifest.xml`, manifest('android:label="untouched-main"'));
  write(`${name}/app/src/release/AndroidManifest.xml`, manifest('android:label="untouched-release"'));
  return root;
};
const attributes = async (root) => (await AndroidConfig.Manifest.readAndroidManifestAsync(path.join(root, MANIFEST))).manifest.application[0].$;

before(() => {
  temporary = fs.mkdtempSync(path.join(os.tmpdir(), 'argopost-native-trust-test-'));
  const keytool = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'keytool.exe' : 'keytool') : 'keytool';
  const password = randomBytes(24).toString('hex');
  function certificate(name, san) {
    const store = full(`${name}.p12`), pem = full(`${name}.pem`);
    const generated = spawnSync(keytool, ['-genkeypair', '-alias', 'server', '-keyalg', 'RSA', '-keysize', '3072', '-validity', '1', '-dname', 'CN=localhost', '-ext', san, '-ext', 'EKU=serverAuth', '-storetype', 'PKCS12', '-keystore', store, '-storepass:env', 'NATIVE_TEST_PASSWORD', '-keypass:env', 'NATIVE_TEST_PASSWORD', '-noprompt'], { env: { ...process.env, NATIVE_TEST_PASSWORD: password }, timeout: 30000 });
    assert.equal(generated.status, 0, 'Ephemeral test certificate generation requires the existing JDK keytool');
    const exported = spawnSync(keytool, ['-exportcert', '-rfc', '-alias', 'server', '-keystore', store, '-storepass:env', 'NATIVE_TEST_PASSWORD', '-file', pem], { env: { ...process.env, NATIVE_TEST_PASSWORD: password }, timeout: 10000 });
    assert.equal(exported.status, 0);
    return pem;
  }
  validPem = certificate('valid', 'SAN=DNS:localhost,IP:127.0.0.1');
  invalidSanPem = certificate('foreign', 'SAN=DNS:localhost,IP:10.0.2.2');
  const cert = new X509Certificate(fs.readFileSync(validPem));
  expected = { sourceSha: 'a'.repeat(40), helperSha256: 'b'.repeat(64), origin: 'https://127.0.0.1:21443', certificateDerSha256: sha(cert.raw) };
  descriptor = { schemaVersion: 1, phase: 'READY', environment: 'TEST', mode: 'SOURCE_TEST', origin: 'https://127.0.0.1:21443',
    certificatePemPath: validPem, certificateDerSha256: sha(cert.raw), certificateNotBefore: new Date(cert.validFrom).toISOString(),
    certificateNotAfter: new Date(cert.validTo).toISOString(), authorityExpiresAt: new Date(Date.now() + 300000).toISOString(), ...expected };
});

after(() => {
  // Delete only the exact directory created by this test, never a supplied path.
  assert.equal(path.dirname(temporary), fs.realpathSync(os.tmpdir()));
  assert.match(path.basename(temporary), /^argopost-native-trust-test-/);
  assert.equal(fs.realpathSync(temporary), temporary);
  fs.rmSync(temporary, { recursive: true });
});

test('READY descriptor binds the exact public DER leaf and exposes only consumer material', () => {
  const ready = readReadyDescriptor(input(), expected);
  assert.equal(ready.origin, descriptor.origin); assert.equal(ready.certificateDerSha256, descriptor.certificateDerSha256);
  assert.deepEqual(Object.keys(ready).sort(), ['authorityExpiresAt', 'certificateDerSha256', 'origin', 'pem']);
});

test('unknown schema, environment, PREPARED, CLOSED and missing phase fail closed', () => {
  for (const change of [{ schemaVersion: 2 }, { environment: 'PRODUCTION' }, { phase: 'PREPARED' }, { phase: 'CLOSED' }, { phase: undefined }])
    assert.throws(() => readReadyDescriptor(input(mutate(change)), expected), /NATIVE_TEST_TRUST_/);
});

test('PREPARED builds the same leaf before cohort authority starts but never permits runtime use', async () => {
  const prepared = mutate({ phase: 'PREPARED', authorityExpiresAt: null });
  const build = readBuildDescriptor(input(prepared), expected);
  assert.equal(build.authorityExpiresAt, null);
  assert.equal(build.certificateDerSha256, descriptor.certificateDerSha256);
  assert.throws(() => readReadyDescriptor(input(prepared), expected), /_PHASE/);
  assert.throws(() => readBuildDescriptor(input(mutate({ phase: 'CLOSED' })), expected), /_PHASE/);
  assert.throws(() => readBuildDescriptor(input(mutate({ phase: 'PREPARED' })), expected), /_PHASE/);
  const root = android('prepared'); const options = env(); input(prepared);
  await applyDebugTrust(root, options);
  assert.equal((await attributes(root))['android:networkSecurityConfig'], REFERENCE);
});

test('READY cannot switch the previously built origin or certificate binding', () => {
  assert.throws(() => readReadyDescriptor(input(), { sourceSha: expected.sourceSha, helperSha256: expected.helperSha256 }), /_BUILD_BINDING/);
  assert.throws(() => readReadyDescriptor(input(mutate({ origin: 'https://127.0.0.1:21444' })), expected), /_BUILD_BINDING/);
  assert.throws(() => readReadyDescriptor(input(), { ...expected, certificateDerSha256: 'e'.repeat(64) }), /_BUILD_BINDING/);
});

test('source and helper fingerprints cannot be inferred from an unbound descriptor', () => {
  assert.throws(() => readReadyDescriptor(input(), {}), /_SOURCE/);
  assert.throws(() => readReadyDescriptor(input(), undefined), /_SOURCE/);
  assert.throws(() => readReadyDescriptor(input(), { ...expected, sourceSha: 'c'.repeat(40) }), /_SOURCE/);
  assert.throws(() => readReadyDescriptor(input(), { ...expected, helperSha256: 'c'.repeat(64) }), /_HELPER/);
});

test('only the frozen explicit loopback HTTPS origin is accepted', () => {
  for (const origin of ['http://127.0.0.1:21443', 'https://10.0.2.2:21443', 'https://localhost:21443', 'https://127.0.0.1', 'https://127.0.0.1:443', 'https://127.0.0.1:21443/', 'https://127.0.0.1:21443?q=1', 'https://user@127.0.0.1:21443', ' https://127.0.0.1:21443', 'https://127.0.0.1:99999'])
    assert.throws(() => readReadyDescriptor(input(mutate({ origin })), expected));
});

test('actual certificate validity and the shorter cohort authority deadline both bind readiness', () => {
  const now = Date.now();
  for (const change of [{ authorityExpiresAt: new Date(now - 1).toISOString() }, { authorityExpiresAt: 'unknown' }, { certificateNotBefore: new Date(now).toISOString() }, { certificateNotAfter: new Date(now + 900000).toISOString() }, { authorityExpiresAt: '2026-02-31T00:00:00Z' }])
    assert.throws(() => readReadyDescriptor(input(mutate(change)), expected), /NATIVE_TEST_TRUST_/);
  assert.throws(() => readReadyDescriptor(input(), expected, Date.parse(descriptor.certificateNotBefore) - 1), /_EXPIRED/);
  assert.throws(() => readReadyDescriptor(input(), expected, Date.parse(descriptor.certificateNotAfter)), /_EXPIRED/);
  assert.throws(() => readReadyDescriptor(input(), expected, Number.NaN), /_TIME/);
});

test('SPKI pin, wrong DER digest and substituted PEM cannot satisfy certificate binding', () => {
  const cert = new X509Certificate(fs.readFileSync(validPem));
  const spki = sha(cert.publicKey.export({ type: 'spki', format: 'der' }));
  for (const change of [{ certificateDerSha256: spki }, { certificateDerSha256: 'c'.repeat(64) }, { certificatePemPath: invalidSanPem }])
    assert.throws(() => readReadyDescriptor(input(mutate(change)), expected), /_DIGEST/);
});

test('mismatched SAN, bundled certificates and private material are rejected', () => {
  const foreign = new X509Certificate(fs.readFileSync(invalidSanPem));
  assert.throws(() => readReadyDescriptor(input(mutate({ certificatePemPath: invalidSanPem, certificateDerSha256: sha(foreign.raw) })), expected), /_SAN/);
  for (const pem of [fs.readFileSync(validPem, 'utf8').repeat(2), '-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----'])
    assert.throws(() => readReadyDescriptor(input(mutate({ certificatePemPath: write('bad.pem', pem) })), expected), /_PEM/);
});

test('FULL_JAR requires its separately supplied JAR digest and SOURCE_TEST cannot claim one', () => {
  const jarSha256 = 'd'.repeat(64);
  assert.throws(() => readReadyDescriptor(input(mutate({ jarSha256 })), expected), /_JAR/);
  assert.throws(() => readReadyDescriptor(input(mutate({ mode: 'FULL_JAR', jarSha256 })), expected), /_JAR/);
  assert.equal(readReadyDescriptor(input(mutate({ mode: 'FULL_JAR', jarSha256 })), { ...expected, jarSha256 }).origin, descriptor.origin);
});

test('only debug resources gain exact-domain trust; original cleartext/main/Release stay intact', async () => {
  const root = android('enabled');
  const main = fs.readFileSync(path.join(root, 'app/src/main/AndroidManifest.xml'));
  const release = fs.readFileSync(path.join(root, 'app/src/release/AndroidManifest.xml'));
  await applyDebugTrust(root, env());
  assert.equal((await attributes(root))['android:networkSecurityConfig'], REFERENCE);
  const xml = fs.readFileSync(path.join(root, XML), 'utf8');
  assert.match(xml, /base-config cleartextTrafficPermitted="true"/);
  assert.match(xml, /includeSubdomains="false">localhost/); assert.match(xml, /includeSubdomains="false">127\.0\.0\.1/);
  assert.doesNotMatch(xml, /debug-overrides|src="user"|includeSubdomains="true"/);
  assert.equal((xml.match(/@raw\/argopost_native_test_leaf/g) ?? []).length, 1);
  assert.deepEqual(fs.readFileSync(path.join(root, 'app/src/main/AndroidManifest.xml')), main);
  assert.deepEqual(fs.readFileSync(path.join(root, 'app/src/release/AndroidManifest.xml')), release);
  assert.equal(fs.existsSync(path.join(root, 'app/src/main/res/raw/argopost_native_test_leaf.pem')), false);
  await applyDebugTrust(root, env()); assert.equal(fs.readFileSync(path.join(root, XML), 'utf8'), xml);
});

test('default-disabled prebuild removes only owned trust and keeps unrelated resources', async () => {
  const root = android('disabled'); await applyDebugTrust(root, env());
  const unrelated = write('disabled/app/src/debug/res/raw/other.txt', 'preserve');
  await applyDebugTrust(root, {});
  assert.equal((await attributes(root))['android:networkSecurityConfig'], undefined);
  assert.equal(fs.existsSync(path.join(root, XML)), false); assert.equal(fs.existsSync(path.join(root, PEM)), false);
  assert.equal(fs.readFileSync(unrelated, 'utf8'), 'preserve');
});

test('expired or CLOSED replacement removes stale trust before prebuild fails', async () => {
  const root = android('closed'); await applyDebugTrust(root, env());
  const options = env(); input(mutate({ phase: 'CLOSED' }));
  await assert.rejects(applyDebugTrust(root, options), /_PHASE/);
  assert.equal(fs.existsSync(path.join(root, PEM)), false); assert.equal(fs.existsSync(path.join(root, XML)), false);
  assert.equal((await attributes(root))['android:networkSecurityConfig'], undefined);
});

test('foreign trust policy and generated-path symlinks are never overwritten', async () => {
  const root = android('foreign-policy', 'android:networkSecurityConfig="@xml/other"');
  await assert.rejects(applyDebugTrust(root, env()), /_EXISTING_POLICY/);
  assert.equal((await attributes(root))['android:networkSecurityConfig'], '@xml/other');
  const linked = android('linked'); const target = full('outside-res'); fs.mkdirSync(target);
  fs.symlinkSync(target, path.join(linked, 'app/src/debug/res'), 'junction');
  await assert.rejects(applyDebugTrust(linked, env()), /_GENERATED_PATH/);
  assert.deepEqual(fs.readdirSync(target), []);
});

test('partial, unknown or cloud enablement never silently enables test trust', () => {
  assert.equal(environmentOptions({}), null);
  for (const values of [{ ARGOPOST_NATIVE_TEST_DESCRIPTOR: 'unused' }, { ARGOPOST_NATIVE_TEST_TRUST: 'yes' }, { ...env(), EAS_BUILD: '1' }])
    assert.throws(() => environmentOptions(values), /NATIVE_TEST_TRUST_/);
});
