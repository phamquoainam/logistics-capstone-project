// Read only. The host supplies the independently qualified build binding on stdin.
'use strict';
const fs = require('node:fs');
const trust = require('../../app/frontend/mobile/plugins/nativeTestTrust.cjs');

function check(expected, env = process.env) {
  const options = trust.environmentOptions(env);
  if (!options || env.ARGOPOST_NATIVE_SHARED_TRUST === '1'
      || env.EXPO_PUBLIC_COURIER_COLLECTION_MODE !== '1'
      || env.EXPO_PUBLIC_COURIER_COD_RECEIPTS !== '1'
      || env.EXPO_PUBLIC_API_BASE_URL !== expected.origin
      || !/^[a-f0-9]{64}$/.test(expected.jarSha256)
      || Object.entries(options.expected).some(([key, value]) => value !== expected[key])) {
    throw new Error('COD_PROFILE_CHANGED');
  }
  const ready = trust.readReadyDescriptor(options.file, expected);
  const descriptor = JSON.parse(fs.readFileSync(options.file, 'utf8'));
  if (descriptor.environment !== 'TEST' || descriptor.mode !== 'FULL_JAR'
      || !['sourceSha', 'helperSha256', 'jarSha256', 'origin', 'certificateDerSha256']
        .every(key => expected[key] === descriptor[key])
      || descriptor.phase !== 'READY' || descriptor.authorityExpiresAt !== expected.originalExpiry
      || ready.authorityExpiresAt !== Date.parse(expected.originalExpiry)
      || ['5743', '19443'].includes(new URL(ready.origin).port)) {
    throw new Error('COD_AUTHORITY_CHANGED');
  }
}

if (require.main === module) {
  try {
    check(JSON.parse(fs.readFileSync(0, 'utf8')));
    process.stdout.write('COD_READY');
  } catch { process.exitCode = 1; }
}
module.exports = { check };
