/* global __dirname */
// Approved SOURCE/TEST tooling. No shared target activation or key material.
const fs = require('node:fs');
const path = require('node:path');
const { X509Certificate, createHash } = require('node:crypto');
const PREFIX = 'ARGOPOST_NATIVE_SHARED_';
const CLASS = 'com.argopost.nativetest.SharedTrustBootstrap';
const MANIFEST = 'app/src/debug/AndroidManifest.xml';
const FILES = [
  'app/src/debug/res/raw/argopost_native_shared_ca.pem',
  'app/src/debug/res/raw/argopost_native_shared_leaf.pem',
  'app/src/debug/res/raw/argopost_native_shared_build.json',
  'app/src/debug/java/com/argopost/nativetest/ExactLeafTrustManager.java',
  'app/src/debug/java/com/argopost/nativetest/SharedTrustBootstrap.java',
  'app/src/debug/java/com/argopost/nativetest/RuntimeBinding.java',
];
const deny = (code) => { throw new Error(`NATIVE_SHARED_TRUST_${code}`); };
const sha = (value) => createHash('sha256').update(value).digest('hex');
const hex = (value, size = 64) => typeof value === 'string' && new RegExp(`^[a-f0-9]{${size}}$`).test(value);
const FIELDS = ['schemaVersion', 'profile', 'phase', 'environment', 'origin', 'sourceSha', 'clientSourceSha',
  'helperSha256', 'jarSha256', 'caPemPath', 'certificatePemPath', 'caDerSha256', 'certificateDerSha256',
  'certificateNotBefore', 'certificateNotAfter', 'buildBindingSha256', 'apkSha256',
  'authorityExpiresAt', 'authorityReceiptSha256'];
const validatedReady = new WeakSet();
function instant(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z$/.test(value)) deny('TIME');
  const n = Date.parse(value);
  if (!Number.isSafeInteger(n) || new Date(n).toISOString().slice(0, 19) !== value.slice(0, 19)) deny('TIME');
  return n;
}
function regular(file, limit = 16384) {
  if (typeof file !== 'string' || !path.isAbsolute(file)) deny('FILE');
  try {
    // Reject symlinked ancestors as well as a symlinked leaf.
    let part = path.parse(file).root;
    for (const piece of path.relative(part, file).split(path.sep)) {
      part = path.join(part, piece);
      if (fs.lstatSync(part).isSymbolicLink()) deny('FILE');
    }
    const s = fs.lstatSync(file);
    if (!s.isFile() || s.size > limit) deny('FILE');
    return fs.readFileSync(file, 'utf8');
  } catch { deny('FILE'); }
}
function certificate(file) {
  const pem = regular(file);
  if (!/^-----BEGIN CERTIFICATE-----\r?\n[A-Za-z0-9+/=\r\n]+\r?\n-----END CERTIFICATE-----\s*$/.test(pem)) deny('PEM');
  try { return new X509Certificate(pem); } catch { deny('CERTIFICATE'); }
}
function bindingDigest(d) {
  return sha(JSON.stringify(['SHARED_TARGET', d.environment, d.origin, d.sourceSha, d.clientSourceSha,
    d.helperSha256, d.jarSha256, d.caDerSha256, d.certificateDerSha256]));
}
function read(file, expected, now, buildOnly) {
  if (!Number.isSafeInteger(now) || !expected || typeof expected !== 'object') deny('INPUT');
  let d;
  try { d = JSON.parse(regular(file)); } catch { deny('DESCRIPTOR'); }
  if (!d || Array.isArray(d) || Object.keys(d).some((key) => !FIELDS.includes(key))
      || d.schemaVersion !== 1 || d.profile !== 'SHARED_TARGET') deny('SCHEMA');
  if (d.phase !== 'READY' && !(buildOnly && d.phase === 'PREPARED')) deny('PHASE');
  if (!['LOCAL', 'TEST'].includes(d.environment)) deny('ENVIRONMENT');
  for (const [key, size] of [['sourceSha', 40], ['clientSourceSha', 40], ['helperSha256', 64],
    ['jarSha256', 64], ['caDerSha256', 64], ['certificateDerSha256', 64]]) {
    if (!hex(expected[key], size) || d[key] !== expected[key]) deny('BINDING');
  }
  if (typeof d.origin !== 'string' || !/^https:\/\/(localhost|127\.0\.0\.1):([1-9]\d{0,4})$/.test(d.origin)) deny('ORIGIN');
  let url;
  try { url = new URL(d.origin); } catch { deny('ORIGIN'); }
  if (url.origin !== d.origin || Number(url.port) > 65535 || expected.origin !== d.origin) deny('ORIGIN');
  const ca = certificate(d.caPemPath), leaf = certificate(d.certificatePemPath);
  if (sha(ca.raw) !== d.caDerSha256 || sha(leaf.raw) !== d.certificateDerSha256) deny('DIGEST');
  for (const c of [ca, leaf]) {
    if (c.publicKey.asymmetricKeyType !== 'rsa' || c.publicKey.asymmetricKeyDetails.modulusLength !== 3072) deny('KEY');
    if (now < Date.parse(c.validFrom) || now >= Date.parse(c.validTo)) deny('EXPIRED');
  }
  if (!ca.ca || ca.subject !== ca.issuer || !ca.verify(ca.publicKey) || leaf.ca
      || !leaf.checkIssued(ca) || !leaf.verify(ca.publicKey)
      || !leaf.keyUsage?.includes('1.3.6.1.5.5.7.3.1')) deny('CHAIN');
  const hostMatches = url.hostname === 'localhost'
    ? leaf.checkHost('localhost', { subject: 'never', wildcards: false }) === 'localhost'
    : leaf.checkIP('127.0.0.1') === '127.0.0.1';
  if (!hostMatches) deny('SAN');
  const before = instant(d.certificateNotBefore), after = instant(d.certificateNotAfter);
  if (before !== Date.parse(leaf.validFrom) || after !== Date.parse(leaf.validTo)) deny('TIME');
  const build = bindingDigest(d);
  if (!hex(d.buildBindingSha256) || d.buildBindingSha256 !== build) deny('BUILD');
  let until = null;
  if (d.phase === 'PREPARED') {
    if (d.authorityExpiresAt != null || d.authorityReceiptSha256 != null || d.apkSha256 != null) deny('PHASE');
  } else {
    until = instant(d.authorityExpiresAt);
    if (now >= until || until > Math.min(after, Date.parse(ca.validTo))
        || !hex(d.authorityReceiptSha256) || !hex(d.apkSha256)) deny('AUTHORITY');
    if (!buildOnly && (expected.authorityExpiresAt !== d.authorityExpiresAt
        || expected.authorityReceiptSha256 !== d.authorityReceiptSha256
        || expected.buildBindingSha256 !== build || expected.apkSha256 !== d.apkSha256
        || expected.installedApkSha256 !== d.apkSha256)) deny('RUNTIME_BINDING');
  }
  const result = Object.freeze({ origin: d.origin, caPem: ca.toString(), pem: leaf.toString(), caDerSha256: d.caDerSha256,
    certificateDerSha256: d.certificateDerSha256, buildBindingSha256: build,
    certificateNotBeforeEpochMs: Math.max(before, Date.parse(ca.validFrom)),
    certificateNotAfterEpochMs: Math.min(after, Date.parse(ca.validTo)),
    authorityExpiresAtEpochMs: until, authorityReceiptSha256: d.authorityReceiptSha256 ?? null, apkSha256: d.apkSha256 ?? null });
  if (!buildOnly) validatedReady.add(result);
  return result;
}
const readBuildDescriptor = (file, expected, now = Date.now()) => read(file, expected, now, true);
const readReadyDescriptor = (file, expected, now = Date.now()) => read(file, expected, now, false);
function runtimePayload(ready) {
  if (!ready || !validatedReady.has(ready) || !Number.isSafeInteger(ready.authorityExpiresAtEpochMs) || !hex(ready.apkSha256)
      || !hex(ready.authorityReceiptSha256) || !hex(ready.buildBindingSha256)) deny('AUTHORITY');
  return { schemaVersion: 1, profile: 'SHARED_TARGET', phase: 'READY', buildBindingSha256: ready.buildBindingSha256,
    apkSha256: ready.apkSha256, authorityReceiptSha256: ready.authorityReceiptSha256,
    authorityExpiresAtEpochMs: ready.authorityExpiresAtEpochMs };
}
function environmentOptions(env = process.env) {
  const get = (key) => env[PREFIX + key];
  const names = ['DESCRIPTOR', 'ORIGIN', 'SOURCE_SHA', 'CLIENT_SOURCE_SHA', 'HELPER_SHA256', 'JAR_SHA256', 'CA_DER_SHA256', 'LEAF_DER_SHA256'];
  if (![undefined, '', '0', '1'].includes(get('TRUST')) || (get('TRUST') !== '1' && names.some((n) => get(n) != null))) deny('CONFIGURATION');
  if (get('TRUST') !== '1') return null;
  if (env.EAS_BUILD || env.ARGOPOST_NATIVE_TEST_TRUST === '1') deny('ENVIRONMENT');
  return { file: get('DESCRIPTOR'), expected: { origin: get('ORIGIN'), sourceSha: get('SOURCE_SHA'), clientSourceSha: get('CLIENT_SOURCE_SHA'),
    helperSha256: get('HELPER_SHA256'), jarSha256: get('JAR_SHA256'), caDerSha256: get('CA_DER_SHA256'), certificateDerSha256: get('LEAF_DER_SHA256') } };
}
function owned(root, relative) {
  const base = path.resolve(root);
  if (!fs.lstatSync(base).isDirectory() || fs.lstatSync(base).isSymbolicLink()) deny('GENERATED_PATH');
  let current = base;
  for (const piece of relative.split('/')) {
    current = path.join(current, piece);
    try { if (fs.lstatSync(current).isSymbolicLink()) deny('GENERATED_PATH'); }
    catch (e) { if (e.code !== 'ENOENT') throw e; }
  }
  return current;
}
async function applyDebugTrust(root, env = process.env) {
  const { AndroidConfig } = require('expo/config-plugins');
  const file = owned(root, MANIFEST);
  const manifest = await AndroidConfig.Manifest.readAndroidManifestAsync(file);
  const app = manifest.manifest.application?.[0];
  if (!app?.$) deny('MANIFEST');
  const providers = app.provider ?? [];
  const previous = providers.filter((p) => p.$?.['android:name'] === CLASS);
  if (previous.some((p) => p.$['android:authorities'] !== '${applicationId}.argopost.native.shared.trust')) deny('EXISTING_POLICY');
  app.provider = providers.filter((p) => p.$?.['android:name'] !== CLASS);
  await AndroidConfig.Manifest.writeAndroidManifestAsync(file, manifest);
  for (const name of FILES) fs.rmSync(owned(root, name), { force: true });
  const options = environmentOptions(env);
  if (!options) return;
  const main = await AndroidConfig.Manifest.readAndroidManifestAsync(owned(root, 'app/src/main/AndroidManifest.xml'));
  if (app.$['android:networkSecurityConfig'] || main.manifest.application?.[0]?.$?.['android:networkSecurityConfig']) deny('EXISTING_POLICY');
  const build = readBuildDescriptor(options.file, options.expected);
  const material = [build.caPem, build.pem, JSON.stringify({ schemaVersion: 1, profile: 'SHARED_TARGET', origin: build.origin,
    caDerSha256: build.caDerSha256, certificateDerSha256: build.certificateDerSha256,
    buildBindingSha256: build.buildBindingSha256, certificateNotBeforeEpochMs: build.certificateNotBeforeEpochMs,
    certificateNotAfterEpochMs: build.certificateNotAfterEpochMs }),
  fs.readFileSync(path.join(__dirname, 'native-shared/ExactLeafTrustManager.java'), 'utf8'),
  fs.readFileSync(path.join(__dirname, 'native-shared/SharedTrustBootstrap.java'), 'utf8'),
  fs.readFileSync(path.join(__dirname, 'native-shared/RuntimeBinding.java'), 'utf8')];
  FILES.forEach((name, i) => { const out = owned(root, name); fs.mkdirSync(path.dirname(out), { recursive: true }); fs.writeFileSync(out, material[i], { mode: 0o600 }); });
  app.provider.push({ $: { 'android:name': CLASS, 'android:authorities': '${applicationId}.argopost.native.shared.trust',
    'android:exported': 'false', 'android:initOrder': '100' } });
  await AndroidConfig.Manifest.writeAndroidManifestAsync(file, manifest);
}
module.exports = { bindingDigest, readBuildDescriptor, readReadyDescriptor, runtimePayload, environmentOptions, applyDebugTrust, FILES, MANIFEST, CLASS };
