import { test, expect } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';

const source = readFileSync('runtime-tests/e-counter-observe.cjs', 'utf8');
const inputGuard = source.slice(source.indexOf('  const { origin, certificate'), source.indexOf('  const remaining='));
const input = {
  origin: 'https://127.0.0.1:55422',
  site: '11111111-1111-4111-8111-111111111111',
  ops: ['synthetic-manager', 'synthetic-test-only'],
  clerk: ['synthetic-cashier', 'synthetic-test-only'],
};

test('counter observer admits delegated Android only with a real separate Web operator', () => {
  const manual = { E_MANUAL_OPERATOR: 'PRESENT_E_FIN02_FIN03' };
  const delegated = { E_ANDROID_OPERATOR: 'OWNER_DELEGATED', E_WEB_OPERATOR: 'PRESENT_FIN03_WEB' };
  const cases = [
    { env: manual, value: input, allowed: true },
    { env: delegated, value: input, allowed: true },
    { env: {}, value: input, allowed: false },
    { env: { E_ANDROID_OPERATOR: 'OWNER_DELEGATED' }, value: input, allowed: false },
    { env: { E_WEB_OPERATOR: 'PRESENT_FIN03_WEB' }, value: input, allowed: false },
    { env: { ...delegated, E_MANUAL_OPERATOR: 'PRESENT_E_FIN02_FIN03' }, value: input, allowed: false },
    { env: { ...manual, E_WEB_OPERATOR: 'PRESENT_FIN03_WEB' }, value: input, allowed: false },
    { env: { ...delegated, E_WEB_OPERATOR: 'OWNER_DELEGATED' }, value: input, allowed: false },
    { env: { ...delegated, E_MANUAL_OPERATOR: '' }, value: input, allowed: false },
    { env: delegated, value: { ...input, clerk: undefined }, allowed: false },
    { env: delegated, value: { ...input, origin: 'https://foreign.invalid:55422' }, allowed: false },
    { env: { E_COUNTER_CHECK: 'PREFLIGHT_ONLY' }, value: { ...input, ops: undefined, clerk: undefined }, allowed: true },
    { env: delegated, value: { ...input, ops: undefined, clerk: undefined }, allowed: false },
  ];
  expect(inputGuard).toContain("const operator=Boolean(ops)");
  for (const row of cases) {
    const execute = () => runInNewContext(inputGuard, {
      input: row.value, process: { env: row.env }, URL,
      fail: () => { throw new Error('INPUT_REJECTED'); },
    }, { timeout: 1000 });
    if (row.allowed) expect(execute).not.toThrow();
    else expect(execute).toThrow('INPUT_REJECTED');
  }
});
