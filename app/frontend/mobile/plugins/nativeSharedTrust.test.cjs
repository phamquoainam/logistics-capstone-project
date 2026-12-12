/* global __dirname */
const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const { X509Certificate, createHash, randomBytes } = require('node:crypto');
const { AndroidConfig } = require('expo/config-plugins');
const trust = require('./nativeSharedTrust.cjs');
let root, expected, prepared, password;
const sha = (bytes) => createHash('sha256').update(bytes).digest('hex');
const full = (name) => path.join(root, name);
function write(name, value) {
  const file = full(name); fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, typeof value === 'string' ? value : JSON.stringify(value)); return file;
}
const input = (changes = {}) => write('descriptor.json', { ...prepared, ...changes });
const command = (tool, args, timeout = 60000) => {
  const executable = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', tool + (process.platform === 'win32' ? '.exe' : '')) : tool;
  const result = spawnSync(executable, args, { env: { ...process.env, NATIVE_SHARED_FIXTURE_PASSWORD: password }, timeout, encoding: 'utf8' });
  assert.equal(result.status, 0, `${tool} ephemeral fixture failed (${result.error?.code ?? 'exit'}); no shared-target material used`);
  return result.stdout;
};
const key = (...args) => command('keytool', [...args, '-storepass:env', 'NATIVE_SHARED_FIXTURE_PASSWORD']);
function generate(name, ca = false, bits = 3072) {
  key('-genkeypair', '-alias', 'server', '-keyalg', 'RSA', '-keysize', String(bits), '-validity', '90', '-dname', `CN=${name}`,
    '-ext', ca ? 'BC=ca:true' : 'BC=ca:false', '-ext', 'SAN=DNS:localhost,IP:127.0.0.1,DNS:existing-extra.invalid',
    '-ext', 'EKU=serverAuth', '-storetype', 'PKCS12', '-keystore', full(`${name}.p12`), '-noprompt');
  key('-exportcert', '-rfc', '-alias', 'server', '-keystore', full(`${name}.p12`), '-file', full(`${name}.pem`));
}
function sign(csr, name, extras = []) {
  key('-gencert', '-rfc', '-alias', 'server', '-keystore', full('ca.p12'), '-infile', full(csr), '-outfile', full(`${name}.pem`),
    '-validity', '90', '-ext', 'BC=ca:false', '-ext', 'SAN=DNS:localhost,IP:127.0.0.1,DNS:existing-extra.invalid', '-ext', 'EKU=serverAuth', ...extras);
}
const env = () => ({ ARGOPOST_NATIVE_SHARED_TRUST: '1', ARGOPOST_NATIVE_SHARED_DESCRIPTOR: input(),
  ARGOPOST_NATIVE_SHARED_ORIGIN: expected.origin, ARGOPOST_NATIVE_SHARED_SOURCE_SHA: expected.sourceSha,
  ARGOPOST_NATIVE_SHARED_CLIENT_SOURCE_SHA: expected.clientSourceSha, ARGOPOST_NATIVE_SHARED_HELPER_SHA256: expected.helperSha256,
  ARGOPOST_NATIVE_SHARED_JAR_SHA256: expected.jarSha256, ARGOPOST_NATIVE_SHARED_CA_DER_SHA256: expected.caDerSha256,
  ARGOPOST_NATIVE_SHARED_LEAF_DER_SHA256: expected.certificateDerSha256 });
const ready = () => ({ phase: 'READY', apkSha256: '8'.repeat(64), authorityReceiptSha256: '9'.repeat(64),
  authorityExpiresAt: new Date(Date.now() + 60000).toISOString() });
const runtimeExpected = (r) => ({ ...expected, ...r, installedApkSha256: r.apkSha256, buildBindingSha256: prepared.buildBindingSha256 });
const manifest = (attributes = '') => `<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application ${attributes}/></manifest>`;
function android(name) {
  write(`${name}/${trust.MANIFEST}`, manifest('android:usesCleartextTraffic="true"'));
  write(`${name}/app/src/main/AndroidManifest.xml`, manifest('android:label="original-main"'));
  write(`${name}/app/src/release/AndroidManifest.xml`, manifest('android:label="original-release"'));
  return full(name);
}
const app = async (directory) => (await AndroidConfig.Manifest.readAndroidManifestAsync(path.join(directory, trust.MANIFEST))).manifest.application[0];

before(() => {
  root = fs.mkdtempSync(path.join(fs.realpathSync(os.tmpdir()), 'argopost-native-shared-test-'));
  password = randomBytes(24).toString('hex');
  generate('ca', true); generate('leaf'); generate('other'); generate('foreign', true);
  for (const name of ['leaf', 'other']) {
    key('-certreq', '-alias', 'server', '-keystore', full(`${name}.p12`), '-file', full(`${name}.csr`));
    sign(`${name}.csr`, name);
    key('-importcert', '-alias', 'ca', '-keystore', full(`${name}.p12`), '-file', full('ca.pem'), '-noprompt');
  }
  fs.copyFileSync(full('leaf.p12'), full('reissue.p12'));
  sign('leaf.csr', 'reissue');
  for (const name of ['leaf', 'other', 'reissue']) key('-importcert', '-alias', 'server', '-keystore', full(`${name}.p12`), '-file', full(`${name}.pem`), '-noprompt');
  sign('leaf.csr', 'client-only', ['-ext', 'EKU=clientAuth']);
  sign('leaf.csr', 'wrong-san', ['-ext', 'SAN=DNS:elsewhere.invalid']);
  sign('leaf.csr', 'expired', ['-startdate', '-2d', '-validity', '1']);
  generate('weak', false, 2048);
  key('-certreq', '-alias', 'server', '-keystore', full('weak.p12'), '-file', full('weak.csr'));
  sign('weak.csr', 'weak');
  const ca = new X509Certificate(fs.readFileSync(full('ca.pem'))), leaf = new X509Certificate(fs.readFileSync(full('leaf.pem')));
  expected = { origin: 'https://127.0.0.1:21443', sourceSha: 'a'.repeat(40), clientSourceSha: 'b'.repeat(40),
    helperSha256: 'c'.repeat(64), jarSha256: 'd'.repeat(64), caDerSha256: sha(ca.raw), certificateDerSha256: sha(leaf.raw) };
  prepared = { schemaVersion: 1, profile: 'SHARED_TARGET', phase: 'PREPARED', environment: 'TEST', ...expected,
    caPemPath: full('ca.pem'), certificatePemPath: full('leaf.pem'), certificateNotBefore: new Date(leaf.validFrom).toISOString(),
    certificateNotAfter: new Date(leaf.validTo).toISOString(), authorityExpiresAt: null };
  prepared.buildBindingSha256 = trust.bindingDigest(prepared);
});
after(() => {
  assert.equal(path.dirname(root), fs.realpathSync(os.tmpdir())); assert.match(path.basename(root), /^argopost-native-shared-test-/);
  assert.equal(fs.realpathSync(root), root); fs.rmSync(root, { recursive: true });
});

test('PREPARED accepts the existing CA-issued 90day shape and extra SANs, with no runtime authority', () => {
  const b = trust.readBuildDescriptor(input(), expected);
  assert.equal(b.origin, expected.origin); assert.equal(b.authorityExpiresAtEpochMs, null);
  assert.equal(b.buildBindingSha256, prepared.buildBindingSha256);
  assert.throws(() => trust.runtimePayload(b), /_AUTHORITY/);
  assert.throws(() => trust.readReadyDescriptor(input(), expected), /_PHASE/);
});
test('READY binds original authority and independently verified build plus installed APK', () => {
  const r = ready(), e = runtimeExpected(r); const value = trust.readReadyDescriptor(input(r), e);
  const payload = trust.runtimePayload(value);
  assert.equal(payload.authorityExpiresAtEpochMs, Date.parse(r.authorityExpiresAt));
  assert.equal(Object.keys(payload).length, 7); assert.ok(!JSON.stringify(payload).includes('PemPath'));
  assert.throws(() => trust.runtimePayload({ ...value }), /_AUTHORITY/);
  for (const key of ['apkSha256', 'installedApkSha256', 'buildBindingSha256', 'authorityReceiptSha256', 'authorityExpiresAt']) {
    assert.throws(() => trust.readReadyDescriptor(input(r), { ...e, [key]: undefined }), /_RUNTIME_BINDING/);
    assert.throws(() => trust.readReadyDescriptor(input(r), { ...e, [key]: 'e'.repeat(64) }), /_RUNTIME_BINDING/);
  }
});
test('closed, expired, extended or invented authority cannot unlock runtime or PREPARED', () => {
  const r = ready();
  for (const changes of [{ phase: 'CLOSED' }, { phase: 'UNKNOWN' }, { apkSha256: 'f'.repeat(64) },
    { authorityReceiptSha256: 'e'.repeat(64) }, { authorityExpiresAt: r.authorityExpiresAt }]) {
    assert.throws(() => trust.readBuildDescriptor(input(changes), expected), /NATIVE_SHARED_TRUST_/);
  }
  assert.throws(() => trust.readReadyDescriptor(input({ ...r, authorityExpiresAt: new Date(Date.now() - 1).toISOString() }), runtimeExpected(r)), /_AUTHORITY/);
  assert.throws(() => trust.readReadyDescriptor(input({ ...r, authorityExpiresAt: '2099-01-01T00:00:00Z' }), runtimeExpected(r)), /_AUTHORITY/);
});
test('source, client, JAR, helper, CA and leaf values require independent expected bindings', () => {
  for (const key of ['sourceSha', 'clientSourceSha', 'jarSha256', 'helperSha256', 'caDerSha256', 'certificateDerSha256']) {
    assert.throws(() => trust.readBuildDescriptor(input(), { ...expected, [key]: undefined }), /_BINDING/);
    assert.throws(() => trust.readBuildDescriptor(input({ [key]: 'f'.repeat(expected[key].length) }), expected), /_BINDING/);
  }
  assert.throws(() => trust.readBuildDescriptor(input({ buildBindingSha256: 'e'.repeat(64) }), expected), /_BUILD/);
});
test('exact origin rejects LAN, subdomain, wrong port, userinfo, query, implicit port and HTTP', () => {
  for (const origin of ['http://127.0.0.1:21443', 'https://10.0.2.2:21443', 'https://sub.localhost:21443',
    'https://127.0.0.1:21444', 'https://user@localhost:21443', 'https://localhost:21443?q=1',
    'https://127.0.0.1', 'https://127.0.0.1:443', 'https://127.0.0.1:65536']) {
    assert.throws(() => trust.readBuildDescriptor(input({ origin }), expected), /NATIVE_SHARED_TRUST_/);
  }
});
test('actual wrong CA, changed leaf, serverAuth and hostname are rejected even with matching input hashes', () => {
  for (const name of ['reissue', 'other']) assert.throws(() => trust.readBuildDescriptor(input({ certificatePemPath: full(`${name}.pem`) }), expected), /_DIGEST/);
  const foreign = new X509Certificate(fs.readFileSync(full('foreign.pem')));
  assert.throws(() => trust.readBuildDescriptor(input({ caPemPath: full('foreign.pem'), caDerSha256: sha(foreign.raw) }), { ...expected, caDerSha256: sha(foreign.raw) }), /_CHAIN/);
  for (const [name, reason] of [['client-only', /_CHAIN/], ['wrong-san', /_SAN/]]) {
    const c = new X509Certificate(fs.readFileSync(full(`${name}.pem`)));
    assert.throws(() => trust.readBuildDescriptor(input({ certificatePemPath: full(`${name}.pem`), certificateDerSha256: sha(c.raw) }),
      { ...expected, certificateDerSha256: sha(c.raw) }), reason);
  }
  const weak = new X509Certificate(fs.readFileSync(full('weak.pem')));
  assert.equal(weak.publicKey.asymmetricKeyDetails.modulusLength, 2048);
  assert.throws(() => trust.readBuildDescriptor(input({ certificatePemPath: full('weak.pem'), certificateDerSha256: sha(weak.raw) }),
    { ...expected, certificateDerSha256: sha(weak.raw) }), /_KEY/);
});
test('actual certificate validity and metadata cannot be forged or extended', () => {
  const c = new X509Certificate(fs.readFileSync(full('leaf.pem')));
  assert.throws(() => trust.readBuildDescriptor(input(), expected, Date.parse(c.validFrom) - 1), /_EXPIRED/);
  assert.throws(() => trust.readBuildDescriptor(input(), expected, Date.parse(c.validTo) + 1), /_EXPIRED/);
  assert.throws(() => trust.readBuildDescriptor(input({ certificateNotAfter: '2099-01-01T00:00:00Z' }), expected), /_TIME/);
  const expired = new X509Certificate(fs.readFileSync(full('expired.pem')));
  assert.ok(Date.parse(expired.validTo) < Date.now());
  assert.throws(() => trust.readBuildDescriptor(input({ certificatePemPath: full('expired.pem'), certificateDerSha256: sha(expired.raw) }),
    { ...expected, certificateDerSha256: sha(expired.raw) }), /_EXPIRED/);
});
test('unknown profile/schema/secret fields and multiple PEM inputs deny without leaking values', () => {
  for (const change of [{ profile: 'SOURCE_TEST' }, { schemaVersion: 2 }, { environment: 'PRODUCTION' }, { password: 'secret-fixture-never-export' }]) {
    assert.throws(() => trust.readBuildDescriptor(input(change), expected), (e) => !e.message.includes('secret-fixture') && /NATIVE_SHARED_TRUST_/.test(e.message));
  }
  const bad = write('two.pem', fs.readFileSync(full('leaf.pem'), 'utf8') + fs.readFileSync(full('ca.pem'), 'utf8'));
  assert.throws(() => trust.readBuildDescriptor(input({ certificatePemPath: bad }), expected), /_PEM/);
});
test('default OFF, partial, cloud and simultaneous SourceTest activation are closed', () => {
  assert.equal(trust.environmentOptions({}), null);
  for (const e of [{ ARGOPOST_NATIVE_SHARED_TRUST: 'true' }, { ARGOPOST_NATIVE_SHARED_DESCRIPTOR: 'unbound' },
    { ...env(), EAS_BUILD: 'true' }, { ...env(), ARGOPOST_NATIVE_TEST_TRUST: '1' }]) assert.throws(() => trust.environmentOptions(e), /NATIVE_SHARED_TRUST_/);
});
test('generation registers only a nonexported debug provider, preserves Main/Release and Metro', async () => {
  const directory = android('scope'); const main = fs.readFileSync(path.join(directory, 'app/src/main/AndroidManifest.xml'));
  const release = fs.readFileSync(path.join(directory, 'app/src/release/AndroidManifest.xml'));
  await trust.applyDebugTrust(directory, env()); const a = await app(directory);
  assert.equal(a.provider[0].$['android:name'], trust.CLASS); assert.equal(a.provider[0].$['android:exported'], 'false');
  assert.equal(a.$['android:usesCleartextTraffic'], 'true'); assert.equal(a.$['android:networkSecurityConfig'], undefined);
  assert.deepEqual(fs.readFileSync(path.join(directory, 'app/src/main/AndroidManifest.xml')), main);
  assert.deepEqual(fs.readFileSync(path.join(directory, 'app/src/release/AndroidManifest.xml')), release);
  for (const name of trust.FILES) assert.ok(fs.existsSync(path.join(directory, name)));
  const b = fs.readFileSync(path.join(directory, trust.FILES[2]), 'utf8'); assert.ok(!b.includes('PemPath')); assert.ok(!b.includes('authorityExpiresAt'));
  assert.ok(!fs.existsSync(path.join(directory, 'app/src/debug/java/com/argopost/nativetest/ExactLeafHandshakeCases.java')));
});
test('disabled and invalid next prebuild remove only owned debug outputs and provider', async () => {
  const directory = android('cleanup'); await trust.applyDebugTrust(directory, env());
  const e = env(); input({ phase: 'CLOSED' }); await assert.rejects(trust.applyDebugTrust(directory, e), /_PHASE/);
  for (const name of trust.FILES) assert.ok(!fs.existsSync(path.join(directory, name)));
  assert.equal((await app(directory)).provider, undefined);
  await trust.applyDebugTrust(directory, env()); await trust.applyDebugTrust(directory, {});
  for (const name of trust.FILES) assert.ok(!fs.existsSync(path.join(directory, name)));
});
test('foreign trust policies and symlinked material or generated paths cannot be overwritten', async () => {
  const directory = android('foreign');
  write('foreign/app/src/main/AndroidManifest.xml', manifest('android:networkSecurityConfig="@xml/foreign"'));
  await assert.rejects(trust.applyDebugTrust(directory, env()), /_EXISTING_POLICY/);
  const linked = full('linked'); fs.symlinkSync(root, linked, process.platform === 'win32' ? 'junction' : 'dir');
  assert.throws(() => trust.readBuildDescriptor(input({ certificatePemPath: path.join(linked, 'leaf.pem') }), expected), /_FILE/);
  const d = android('symlink'); fs.mkdirSync(full('elsewhere')); fs.mkdirSync(path.join(d, 'app/src/debug/res'), { recursive: true });
  fs.symlinkSync(full('elsewhere'), path.join(d, 'app/src/debug/res/raw'), process.platform === 'win32' ? 'junction' : 'dir');
  await assert.rejects(trust.applyDebugTrust(d, env()), /_GENERATED_PATH/);
  fs.unlinkSync(linked); fs.unlinkSync(path.join(d, 'app/src/debug/res/raw'));
});
test('real TLS handshakes reject same-CA wrong leaf, same-key reissue, wrong CA/host and closed authority', () => {
  const classes = full('classes'); fs.mkdirSync(classes);
  command('javac', ['-encoding', 'UTF-8', '-d', classes, path.join(__dirname, 'native-shared/ExactLeafTrustManager.java'),
    path.join(__dirname, 'native-shared/ExactLeafHandshakeCases.java')]);
  const out = command('java', ['-cp', classes, 'com.argopost.nativetest.ExactLeafHandshakeCases', root]);
  assert.match(out, /TLS_FIXTURES_PASS 7/);
});
test('the native runtime binding rechecks original expiry and denies wrong build/APK, PREPARED and CLOSED on reuse', () => {
  const classes = full('runtime-classes'); fs.mkdirSync(classes);
  command('javac', ['-encoding', 'UTF-8', '-d', classes, path.join(__dirname, 'native-shared/RuntimeBinding.java'),
    path.join(__dirname, 'native-shared/RuntimeBindingCases.java')]);
  assert.match(command('java', ['-cp', classes, 'com.argopost.nativetest.RuntimeBindingCases']), /RUNTIME_BINDING_FIXTURES_PASS/);
});
