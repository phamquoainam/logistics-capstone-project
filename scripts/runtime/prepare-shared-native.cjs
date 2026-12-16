// LOCAL/TEST public build preparation only. No listener, key, target or authority.
const fs = require('node:fs');
const path = require('node:path');
const { createHash, X509Certificate } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const fail = (code) => { throw new Error(`SHARED_NATIVE_PREPARATION_${code}`); };
const sha = (bytes) => createHash('sha256').update(bytes).digest('hex');
const names = ['root', 'origin', 'source-sha', 'client-source-sha', 'jar', 'jar-sha256',
  'ca', 'ca-der-sha256', 'leaf', 'leaf-der-sha256', 'output'];
function regular(file, limit) {
  if (!path.isAbsolute(file)) fail('PATH');
  let current = path.parse(file).root;
  for (const piece of path.relative(current, file).split(path.sep)) {
    current = path.join(current, piece);
    if (fs.lstatSync(current).isSymbolicLink()) fail('SYMLINK');
  }
  const stat = fs.lstatSync(file);
  if (!stat.isFile() || stat.size > limit) fail('FILE');
  return fs.readFileSync(file);
}
function prepare(args) {
  const options = {};
  for (let i = 0; i < args.length; i += 2) {
    const key = args[i]?.slice(2);
    if (!args[i]?.startsWith('--') || !names.includes(key) || key in options || !args[i + 1]) fail('ARGUMENTS');
    options[key] = args[i + 1];
  }
  if (Object.keys(options).length !== names.length) fail('ARGUMENTS');
  for (const key of ['source-sha', 'client-source-sha']) if (!/^[a-f0-9]{40}$/.test(options[key])) fail('SOURCE');
  for (const key of ['jar-sha256', 'ca-der-sha256', 'leaf-der-sha256']) if (!/^[a-f0-9]{64}$/.test(options[key])) fail('DIGEST');
  if (!path.isAbsolute(options.root) || !path.isAbsolute(options.output)) fail('PATH');
  const root = fs.realpathSync(options.root), output = path.resolve(options.output);
  if (root !== path.resolve(options.root) || fs.existsSync(output)
      || fs.realpathSync(path.dirname(output)) !== path.dirname(output)) fail('OUTPUT');
  // Independently supplied qualified producer/client commits must match actual source.
  for (const [key, scope] of [['source-sha', 'app/backend'], ['client-source-sha', 'app/frontend/mobile']]) {
    try {
      execFileSync('git', ['cat-file', '-e', `${options[key]}^{commit}`], { cwd: root, stdio: 'pipe' });
      execFileSync('git', ['diff', '--quiet', options[key], '--', scope], { cwd: root, stdio: 'pipe' });
      if (execFileSync('git', ['status', '--porcelain', '--untracked-files=all', '--', scope],
        { cwd: root, encoding: 'utf8' }).trim()) fail('SOURCE');
    } catch { fail('SOURCE'); }
  }
  const jar = regular(options.jar, 256 * 1024 * 1024);
  if (sha(jar) !== options['jar-sha256']) fail('JAR');
  const caBytes = regular(options.ca, 16384), leafBytes = regular(options.leaf, 16384);
  const certificatePem = /^-----BEGIN CERTIFICATE-----\r?\n[A-Za-z0-9+/=\r\n]+\r?\n-----END CERTIFICATE-----\s*$/;
  if (!certificatePem.test(caBytes.toString('utf8')) || !certificatePem.test(leafBytes.toString('utf8'))) fail('CERTIFICATE');
  const ca = new X509Certificate(caBytes), leaf = new X509Certificate(leafBytes);
  if (sha(ca.raw) !== options['ca-der-sha256'] || sha(leaf.raw) !== options['leaf-der-sha256']) fail('DIGEST');
  const consumerPath = path.join(root, 'app/frontend/mobile/plugins/nativeSharedTrust.cjs');
  regular(consumerPath, 65536);
  const consumer = require(consumerPath);
  const expected = { origin: options.origin, sourceSha: options['source-sha'], clientSourceSha: options['client-source-sha'],
    helperSha256: sha(regular(__filename, 65536)), jarSha256: options['jar-sha256'],
    caDerSha256: options['ca-der-sha256'], certificateDerSha256: options['leaf-der-sha256'] };
  fs.mkdirSync(output, { mode: 0o700 });
  const write = (name, value) => fs.writeFileSync(path.join(output, name), value, { flag: 'wx', mode: 0o600 });
  write('target-public-ca.pem', caBytes); write('target-public-leaf.pem', leafBytes);
  const descriptor = { schemaVersion: 1, profile: 'SHARED_TARGET', phase: 'PREPARED', environment: 'LOCAL', ...expected,
    caPemPath: path.join(output, 'target-public-ca.pem'), certificatePemPath: path.join(output, 'target-public-leaf.pem'),
    certificateNotBefore: new Date(leaf.validFrom).toISOString(), certificateNotAfter: new Date(leaf.validTo).toISOString() };
  descriptor.buildBindingSha256 = consumer.bindingDigest(descriptor);
  const file = path.join(output, 'native-shared-prepared-public.json');
  write(path.basename(file), JSON.stringify(descriptor, null, 2) + '\n');
  const validated = consumer.readBuildDescriptor(file, expected);
  if (validated.authorityExpiresAtEpochMs !== null) fail('AUTHORITY');
  // Save independently captured expectations separately; never obtain them from a later descriptor.
  write('independent-build-expected-public.json', JSON.stringify({ ...expected,
    buildBindingSha256: validated.buildBindingSha256 }, null, 2) + '\n');
  write('preparation-qualified-public.json', JSON.stringify({ status: 'BUILD_ONLY_NO_RUNTIME_AUTHORITY',
    phase: 'PREPARED', buildBindingSha256: validated.buildBindingSha256,
    targetStarted: false, privateKeyRead: false, authorityIssued: false }, null, 2) + '\n');
  return { status: 'PREPARED_BUILD_ONLY', descriptor: file, buildBindingSha256: validated.buildBindingSha256 };
}
if (require.main === module) {
  try { console.log(JSON.stringify(prepare(process.argv.slice(2)))); }
  catch (error) {
    const code = /^SHARED_NATIVE_PREPARATION_[A-Z_]+$/.test(error.message) ? error.message : 'SHARED_NATIVE_PREPARATION_DENIED';
    console.error(code); process.exitCode = 1;
  }
}
module.exports = { prepare };
