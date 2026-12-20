// LOCAL/TEST tooling only. Never imported by the application bundle.
const fs = require('node:fs');
const path = require('node:path');
const { X509Certificate, createHash } = require('node:crypto');

const ENV = 'ARGOPOST_NATIVE_TEST_';
const REFERENCE = '@xml/argopost_native_test_trust';
const XML = 'app/src/debug/res/xml/argopost_native_test_trust.xml';
const PEM = 'app/src/debug/res/raw/argopost_native_test_leaf.pem';
const MANIFEST = 'app/src/debug/AndroidManifest.xml';
const deny = (reason) => { throw new Error(`NATIVE_TEST_TRUST_${reason}`); };
const hex = (value, size) => typeof value === 'string' && new RegExp(`^[a-f0-9]{${size}}$`).test(value);

function instant(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z$/.test(value)) deny('TIME');
  const result = Date.parse(value);
  if (!Number.isFinite(result) || new Date(result).toISOString().slice(0, 19) !== value.slice(0, 19)) deny('TIME');
  return result;
}

function regularFile(file, maximum) {
  if (typeof file !== 'string' || !path.isAbsolute(file)) deny('FILE');
  try {
    const stat = fs.lstatSync(file);
    if (!stat.isFile() || stat.isSymbolicLink() || stat.size > maximum) deny('FILE');
    return fs.readFileSync(file, 'utf8');
  } catch { deny('FILE'); }
}

function readDescriptor(file, expected, now, buildOnly) {
  if (!Number.isFinite(now)) deny('TIME');
  if (!expected || typeof expected !== 'object') deny('SOURCE');
  let descriptor;
  try { descriptor = JSON.parse(regularFile(file, 16384)); } catch { deny('DESCRIPTOR'); }
  if (!descriptor || Array.isArray(descriptor) || descriptor.schemaVersion !== 1) deny('SCHEMA');
  if (descriptor.phase !== 'READY' && !(buildOnly && descriptor.phase === 'PREPARED')) deny('PHASE');
  if (!['LOCAL', 'TEST'].includes(descriptor.environment)) deny('ENVIRONMENT');
  if (!['SOURCE_TEST', 'FULL_JAR'].includes(descriptor.mode)) deny('MODE');
  if (!hex(expected.sourceSha, 40) || descriptor.sourceSha !== expected.sourceSha) deny('SOURCE');
  if (!hex(expected.helperSha256, 64) || descriptor.helperSha256 !== expected.helperSha256) deny('HELPER');
  if (descriptor.mode === 'FULL_JAR') {
    if (!hex(expected.jarSha256, 64) || descriptor.jarSha256 !== expected.jarSha256) deny('JAR');
  } else if (descriptor.jarSha256 != null || expected.jarSha256 != null) deny('JAR');
  // Exact syntax also rejects path/query/userinfo, alternate IPs and implicit/default ports.
  if (typeof descriptor.origin !== 'string' || !/^https:\/\/127\.0\.0\.1:([1-9]\d{0,4})$/.test(descriptor.origin)) deny('ORIGIN');
  const origin = new URL(descriptor.origin);
  if (origin.origin !== descriptor.origin || Number(origin.port) > 65535) deny('ORIGIN');
  let certificate;
  const pem = regularFile(descriptor.certificatePemPath, 16384);
  if (!/^-----BEGIN CERTIFICATE-----\r?\n[A-Za-z0-9+/=\r\n]+\r?\n-----END CERTIFICATE-----\s*$/.test(pem)) deny('PEM');
  try { certificate = new X509Certificate(pem); } catch { deny('CERTIFICATE'); }
  const digest = createHash('sha256').update(certificate.raw).digest('hex');
  if (!hex(descriptor.certificateDerSha256, 64) || digest !== descriptor.certificateDerSha256) deny('DIGEST');
  if (certificate.ca || certificate.subject !== certificate.issuer || !certificate.verify(certificate.publicKey)
      || certificate.publicKey.asymmetricKeyType !== 'rsa' || certificate.publicKey.asymmetricKeyDetails.modulusLength !== 3072
      || !certificate.keyUsage?.includes('1.3.6.1.5.5.7.3.1')) deny('CERTIFICATE');
  if (certificate.subjectAltName?.split(', ').sort().join(', ') !== 'DNS:localhost, IP Address:127.0.0.1'
      || certificate.checkHost('localhost', { subject: 'never', wildcards: false }) !== 'localhost'
      || certificate.checkIP('127.0.0.1') !== '127.0.0.1') deny('SAN');
  const before = instant(descriptor.certificateNotBefore);
  const after = instant(descriptor.certificateNotAfter);
  const deadline = descriptor.phase === 'READY' ? instant(descriptor.authorityExpiresAt) : null;
  if (before !== Date.parse(certificate.validFrom) || after !== Date.parse(certificate.validTo)
      || after - before !== 86400000 || now < before || now >= after
      || (deadline != null && (now >= deadline || deadline > after || deadline <= before))) deny('EXPIRED');
  if (descriptor.phase === 'PREPARED' && descriptor.authorityExpiresAt != null) deny('PHASE');
  if (!buildOnly && (descriptor.origin !== expected.origin || digest !== expected.certificateDerSha256)) deny('BUILD_BINDING');
  // Return only the public material needed by this consumer; never serialize the descriptor.
  return Object.freeze({ origin: descriptor.origin, pem: certificate.toString(), certificateDerSha256: digest, authorityExpiresAt: deadline });
}

// PREPARED permits certificate/APK preparation only, before genuine cohort leases
// start. Runtime use always requires READY, the actual deadline and build binding.
function readBuildDescriptor(file, expected, now = Date.now()) {
  return readDescriptor(file, expected, now, true);
}
function readReadyDescriptor(file, expected, now = Date.now()) {
  return readDescriptor(file, expected, now, false);
}

function environmentOptions(env = process.env) {
  const get = (name) => env[ENV + name];
  const enabled = get('TRUST') === '1';
  const anyInput = ['DESCRIPTOR', 'SOURCE_SHA', 'HELPER_SHA256', 'JAR_SHA256'].some((name) => get(name) != null);
  if ((!enabled && anyInput) || ![undefined, '', '0', '1'].includes(get('TRUST'))) deny('CONFIGURATION');
  if (enabled && env.EAS_BUILD) deny('ENVIRONMENT');
  return enabled ? { file: get('DESCRIPTOR'), expected: { sourceSha: get('SOURCE_SHA'), helperSha256: get('HELPER_SHA256'), jarSha256: get('JAR_SHA256') } } : null;
}

function ownedPath(root, relative) {
  const absolute = path.resolve(root);
  const stat = fs.lstatSync(absolute);
  if (!stat.isDirectory() || stat.isSymbolicLink()) deny('GENERATED_PATH');
  let current = absolute;
  for (const piece of relative.split('/')) {
    current = path.join(current, piece);
    if (fs.existsSync(current) && fs.lstatSync(current).isSymbolicLink()) deny('GENERATED_PATH');
  }
  return current;
}

async function applyDebugTrust(androidRoot, env = process.env) {
  const { AndroidConfig } = require('expo/config-plugins');
  const manifestFile = ownedPath(androidRoot, MANIFEST);
  const xmlFile = ownedPath(androidRoot, XML);
  const pemFile = ownedPath(androidRoot, PEM);
  const manifest = await AndroidConfig.Manifest.readAndroidManifestAsync(manifestFile);
  const app = manifest.manifest.application?.[0]?.$;
  if (!app) deny('MANIFEST');
  // Clear ONLY this plugin's old outputs before evaluating possibly stale input.
  if (app['android:networkSecurityConfig'] === REFERENCE) {
    delete app['android:networkSecurityConfig'];
    await AndroidConfig.Manifest.writeAndroidManifestAsync(manifestFile, manifest);
  }
  fs.rmSync(xmlFile, { force: true });
  fs.rmSync(pemFile, { force: true });
  const options = environmentOptions(env);
  if (!options) return;
  if (app['android:networkSecurityConfig']) deny('EXISTING_POLICY');
  const main = await AndroidConfig.Manifest.readAndroidManifestAsync(ownedPath(androidRoot, 'app/src/main/AndroidManifest.xml'));
  const mainApp = main.manifest.application?.[0]?.$;
  if (!mainApp || mainApp['android:networkSecurityConfig']) deny('EXISTING_POLICY');
  const ready = readBuildDescriptor(options.file, options.expected);
  const cleartext = app['android:usesCleartextTraffic'] ?? mainApp['android:usesCleartextTraffic'] ?? 'false';
  if (!['true', 'false'].includes(cleartext)) deny('EXISTING_POLICY');
  // Preserve the existing debug/Metro cleartext policy verbatim. The API client
  // still requires HTTPS. Only the two exact loopback domains gain the test leaf.
  const xml = `<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
  <base-config cleartextTrafficPermitted="${cleartext}"><trust-anchors><certificates src="system" /></trust-anchors></base-config>
  <domain-config>
    <domain includeSubdomains="false">localhost</domain>
    <domain includeSubdomains="false">127.0.0.1</domain>
    <trust-anchors><certificates src="@raw/argopost_native_test_leaf" /></trust-anchors>
  </domain-config>
</network-security-config>
`;
  fs.mkdirSync(path.dirname(xmlFile), { recursive: true });
  fs.mkdirSync(path.dirname(pemFile), { recursive: true });
  fs.writeFileSync(pemFile, ready.pem, { encoding: 'utf8', mode: 0o600 });
  fs.writeFileSync(xmlFile, xml, 'utf8');
  app['android:networkSecurityConfig'] = REFERENCE;
  await AndroidConfig.Manifest.writeAndroidManifestAsync(manifestFile, manifest);
}

module.exports = { readBuildDescriptor, readReadyDescriptor, environmentOptions, applyDebugTrust, REFERENCE, XML, PEM, MANIFEST };
