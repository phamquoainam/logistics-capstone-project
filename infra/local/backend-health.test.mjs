import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

// Exercise the same shell logic without mounting real material or contacting a service.
const probe = readFileSync(new URL('./backend-health.sh', import.meta.url), 'utf8')
  .replaceAll('/run/runtime', '.');
const commands = `
psql() { echo sql >> calls; [ "$SQL_STATUS" = 0 ] || echo private-db-error >&2; echo 1; return "$SQL_STATUS"; }
curl() { echo https >> calls; [ "$TLS_STATUS" = 0 ] || echo private-tls-error >&2; return "$TLS_STATUS"; }
`;

function check(t, { missing, empty, sql = 0, tls = 0 } = {}) {
  const cwd = mkdtempSync(join(tmpdir(), 'argopost-health-'));
  t.after(() => rmSync(cwd, { recursive: true }));
  for (const name of ['database-name', 'pgpass', 'ca.crt']) {
    if (name !== missing) writeFileSync(join(cwd, name), name === empty ? '' : 'test-only');
  }
  writeFileSync(join(cwd, 'calls'), '');
  const result = spawnSync('sh', ['-s'], {
    cwd, input: commands + probe, encoding: 'utf8',
    env: { ...process.env, SQL_STATUS: String(sql), TLS_STATUS: String(tls) },
  });
  if (result.error) throw result.error;
  assert.equal(result.stdout, '');
  return [result.status, result.stderr.trim(), readFileSync(join(cwd, 'calls'), 'utf8').trim()];
}

test('missing or empty runtime material stops before SQL or HTTPS', t => {
  for (const missing of ['database-name', 'pgpass', 'ca.crt']) {
    for (const options of [{ missing }, { empty: missing }]) {
      assert.deepEqual(check(t, options), [1, 'ARGOPOST_BACKEND_RUNTIME_MISSING', '']);
    }
  }
});

test('database failure blocks HTTPS and hides connection diagnostics', t => {
  assert.deepEqual(check(t, { sql: 2 }), [1, 'ARGOPOST_BACKEND_DATABASE_UNAVAILABLE', 'sql']);
});

test('HTTPS failure after successful SQL does not expose TLS diagnostics', t => {
  assert.deepEqual(check(t, { tls: 60 }), [1, 'ARGOPOST_BACKEND_HTTPS_UNAVAILABLE', 'sql\nhttps']);
});

test('healthy backend requires both probes in order', t => {
  assert.deepEqual(check(t), [0, '', 'sql\nhttps']);
});
