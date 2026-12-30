import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { EventEmitter } from 'node:events';
import { existsSync, mkdirSync, readFileSync } from 'node:fs';
import { FacilityTiming, facilityRequestKind, observeAssignmentTiming, observeFacilityTiming } from '../runtime-tests/support/customer-facility-timing';

test('diagnostics retain only codes and numbers, never raw URL, merchant input or error', async () => {
  const lines: string[] = []; let clock = 0;
  const timing = new FacilityTiming({ enabled: true, clock: () => clock, sink: line => lines.push(line) });
  const secret = 'SYNTHETIC_SECRET_MUST_NOT_APPEAR';
  timing.mark(secret); timing.http(secret, secret, 403, 12, 8, 1);
  const failure = new Error(secret);
  await expect(timing.action(123, 7, async () => { clock = 11; throw failure; })).rejects.toBe(failure);
  timing.finish(secret);
  expect(lines.join('')).not.toContain(secret);
  const records = lines.map(line => JSON.parse(line));
  expect(records.at(-1)).toMatchObject({ code: 'RESULT', result: 'UNKNOWN' });
  expect(records.find(v => v.code === 'ACTION_END')).toMatchObject({ line: 123, column: 7, result: 'ERROR', durationMs: 11 });
  expect(facilityRequestKind('https://127.0.0.1/api/v1/merchant-organizations/private/shipments?token=' + secret)).toBe('BOOKING');
  expect(facilityRequestKind('https://127.0.0.1/api/v1/handovers/private')).toBe('HANDOVER');
  expect(facilityRequestKind('invalid')).toBeUndefined();
});

test('bounded records and monotonic timing preserve successful action return values', async () => {
  const lines: string[] = []; let clock = 100;
  const timing = new FacilityTiming({ enabled: true, clock: () => clock, sink: line => lines.push(line), maxRecords: 6 });
  timing.mark('HANDOVER');
  expect(await timing.action(7, 8, async () => { clock = 106; return 42; })).toBe(42);
  clock = 102; timing.mark('DONE'); timing.finish('passed'); timing.finish('failed');
  expect(lines).toHaveLength(6);
  const elapsed = lines.map(line => JSON.parse(line).elapsedMs);
  expect(elapsed).toEqual([...elapsed].sort((a, b) => a - b));
  expect(lines.map(line => JSON.parse(line)).find(v => v.code === 'ACTION_END')).toMatchObject({ result: 'OK', durationMs: 6 });
});

test('disabled diagnostics perform no output and cannot replace the original outcome', async () => {
  const lines: string[] = [];
  const timing = new FacilityTiming({ enabled: false, sink: line => lines.push(line) });
  timing.mark('HANDOVER'); timing.http('QUOTE', 'POST', 201, 1);
  expect(await timing.action(1, 1, () => 'unchanged')).toBe('unchanged'); timing.finish('passed');
  expect(lines).toEqual([]);
});

test('caller cannot expand the hard record cap past1024', () => {
  const lines: string[] = [];
  const timing = new FacilityTiming({ enabled: true, sink: line => lines.push(line), maxRecords: 99999 });
  for (let i = 0; i < 1200; i++) timing.ready('LOAD');
  expect(lines).toHaveLength(1024);
});

test('unavailable sink cannot mask the original failure or manufacture successful diagnostics', async () => {
  const failure = new Error('SYNTHETIC_PRIVATE_ASSERTION');
  const timing = new FacilityTiming({ enabled: true, sink: () => { throw new Error('SINK_FAILURE'); } });
  await expect(timing.action(5, 6, () => { throw failure; })).rejects.toBe(failure);
  expect(() => timing.finish('failed')).not.toThrow();
});

test('page observer redacts a rejected response and closes owned output/listeners exactly once', async ({}, testInfo) => {
  const directory = testInfo.outputPath('owned-diagnostics'); mkdirSync(directory, { recursive: true });
  process.env.FACILITY_BOUNDED_DIAGNOSTICS = '1';
  try {
    const page = new EventEmitter(); const secret = 'SYNTHETIC_PRIVATE_QUERY_AND_ERROR';
    const observation = observeFacilityTiming(page as unknown as Page, 'https://127.0.0.1', directory);
    const request = { url: () => 'https://127.0.0.1/api/v1/handovers/private?token=' + secret, method: () => 'POST', timing: () => ({ requestStart: 1, responseStart: 4, responseEnd: 6 }), response: async () => { throw new Error(secret); } };
    page.emit('request', request); page.emit('requestfinished', request); page.emit('download');
    await new Promise(resolve => setImmediate(resolve));
    observation.finish('timedOut'); expect(() => observation.finish('failed')).not.toThrow();
    const output = readFileSync(directory + '/facility-timing.jsonl', 'utf8');
    expect(output).not.toContain(secret); expect(output).not.toContain('private');
    expect(output.split('\n').filter(Boolean).map(line => JSON.parse(line))).toEqual(expect.arrayContaining([
      expect.objectContaining({ code: 'HTTP_END', kind: 'HANDOVER', status: 0 }),
      expect.objectContaining({ code: 'DOWNLOAD' }), expect.objectContaining({ code: 'RESULT', result: 'timedOut' }),
    ]));
    expect(page.eventNames()).toEqual([]);
  } finally { delete process.env.FACILITY_BOUNDED_DIAGNOSTICS; }
});

test('disabled page observer creates no artifact or listeners', async ({}, testInfo) => {
  delete process.env.FACILITY_BOUNDED_DIAGNOSTICS;
  const page = new EventEmitter(), directory = testInfo.outputPath('disabled-no-directory');
  const observation = observeFacilityTiming(page as unknown as Page, 'https://127.0.0.1', directory);
  observation.finish('passed'); expect(page.eventNames()).toEqual([]); expect(existsSync(directory)).toBe(false);
});

for (const failurePoint of ['open', 'close'] as const) {
  test(failurePoint + ' IO failure cannot replace original success/failure and still removes listeners', async ({}, testInfo) => {
    process.env.FACILITY_BOUNDED_DIAGNOSTICS = '1';
    try {
      const page = new EventEmitter(), lines: string[] = []; let closeCalls = 0;
      const observation = observeFacilityTiming(page as unknown as Page, 'https://127.0.0.1', testInfo.outputPath('injected-io'), {
        open: () => { if (failurePoint === 'open') throw new Error('SYNTHETIC_PRIVATE_PATH'); return 123; },
        write: (_file, line) => { lines.push(line); },
        close: () => { closeCalls++; throw new Error('SYNTHETIC_PRIVATE_IO'); },
      });
      expect(await observation.timing.action(1, 1, () => 'ORIGINAL_SUCCESS')).toBe('ORIGINAL_SUCCESS');
      const original = new Error('ORIGINAL_FAILURE');
      await expect(observation.timing.action(2, 1, () => { throw original; })).rejects.toBe(original);
      expect(() => observation.finish('failed')).not.toThrow(); expect(() => observation.finish('passed')).not.toThrow();
      expect(observation.outputAvailable()).toBe(false); expect(page.eventNames()).toEqual([]);
      expect(closeCalls).toBe(failurePoint === 'open' ? 0 : 1);
      expect(lines.join('')).not.toContain('SYNTHETIC_PRIVATE');
    } finally { delete process.env.FACILITY_BOUNDED_DIAGNOSTICS; }
  });
}

test('onward diagnostics separate failed, finished and pending GETs without identifiers', async ({}, info) => {
  const origin = 'https://127.0.0.1:9000';
  const directory = info.outputPath('ops');
  mkdirSync(directory);
  const page = new EventEmitter();
  const site = '11111111-2222-4333-8444-555555555555';
  const path = '/api/v1/ops/sites';
  const secret = 'NEVER_LOG_THIS';
  const req = (suffix: string, method = 'GET', host = origin) => ({
    method: () => method, url: () => host + path + suffix + '?query=' + secret,
    timing: () => ({ requestStart: 1, responseStart: 4, responseEnd: 8 }),
  });
  const previous = { ...process.env };
  try {
    process.env.S003_BROWSER_ORIGIN = origin;
    process.env.S003_BROWSER_PRIVATE_DIRECTORY = directory;
    delete process.env.S003_TEST_ASSIGNMENT_TIMING;
    observeAssignmentTiming(page as unknown as Page, 'assignment').finish('passed');
    expect(page.eventNames()).toEqual([]);
    expect(existsSync(directory + '/assignment-timing.jsonl')).toBe(false);
    process.env.S003_TEST_ASSIGNMENT_TIMING = '1';
    const intake = observeAssignmentTiming(page as unknown as Page, 'intake');
    const key = '22222222-1111-4444-9999-333333333333';
    const receipt = req('/' + site + '/receipts/' + key);
    const history = req('/' + site + '/shipments/' + key + '/intake-receipt');
    for (const r of [receipt, history, req('/' + site + '/receipts/' + key, 'POST'), req('/' + site + '/delivery-assignments')]) page.emit('request', r);
    page.emit('response', { request: () => receipt, status: () => 200 });
    page.emit('requestfinished', receipt);
    intake.finish('failed');
    const output = readFileSync(directory + '/intake-timing.jsonl', 'utf8');
    for (const value of [secret, site, origin, key, path]) expect(output).not.toContain(value);
    expect(output.trim().split('\n').map(line => JSON.parse(line).kind)).toEqual(['INTAKE_RECEIPT', 'INTAKE_HISTORY', undefined]);
    const release = observeAssignmentTiming(page as unknown as Page, 'release-write');
    for (const [route, method, status] of [
      ['csrf', 'GET', 200], ['login', 'POST', 403], ['me', 'GET', 401],
      ['login', 'GET', 400], ['refresh', 'POST', 401], ['logout', 'POST', 204],
    ] as const) {
      const r = { ...req('', method), url: () => origin + '/api/v1/ops-auth/' + route + '?private=' + secret };
      page.emit('request', r);
      page.emit('response', { request: () => r, status: () => status });
      page.emit('requestfinished', r);
    }
    release.finish('failed');
    const auth = readFileSync(directory + '/release-write-timing.jsonl', 'utf8');
    for (const value of [secret, origin, '/api/', 'private=']) expect(auth).not.toContain(value);
    expect(auth.trim().split('\n').map(line => JSON.parse(line)).map(r => [r.kind, r.status])).toEqual([
      ['OPS_CHALLENGE', 200], ['OPS_LOGIN', 403], ['OPS_SUBJECT', 401], [undefined, undefined],
    ]);
    const observer = observeAssignmentTiming(page as unknown as Page, 'assignment');
    const sites = req(''), list = req('/' + site + '/delivery-assignments');
    const pool = req('/' + site + '/delivery-eligibility');
    const candidates = req('/' + site + '/delivery-assignment-candidates');
    for (const r of [sites, list, pool, candidates, req('', 'POST'), req('', 'GET', 'https://example.invalid'),
      req('/' + site + '/delivery-assignments/' + secret)]) page.emit('request', r);
    page.emit('response', { request: () => sites, status: () => 503 });
    page.emit('requestfinished', sites);
    page.emit('requestfailed', list);
    page.emit('response', { request: () => pool, status: () => 200 });
    observer.finish('failed');
    observer.finish('passed');
    expect(page.eventNames()).toEqual([]);
    const raw = readFileSync(directory + '/assignment-timing.jsonl', 'utf8');
    for (const privateValue of [secret, site, origin, path]) expect(raw).not.toContain(privateValue);
    const rows = raw.trim().split('\n').map(line => JSON.parse(line));
    expect(rows.map(r => [r.code, r.kind, r.status])).toEqual([
      ['HTTP_END', 'SITES', 503], ['HTTP_FAILED', 'ASSIGNMENTS', 0],
      ['HTTP_PENDING', 'ELIGIBILITY', 200], ['HTTP_PENDING', 'CANDIDATES', 0],
      ['RESULT', undefined, undefined],
    ]);
    for (const row of rows.slice(0, -1)) expect(row.durationMs).toBeGreaterThanOrEqual(0);
    expect(rows.at(-1).result).toBe('failed');
  } finally {
    for (const key of ['S003_BROWSER_ORIGIN', 'S003_BROWSER_PRIVATE_DIRECTORY', 'S003_TEST_ASSIGNMENT_TIMING']) {
      if (previous[key] === undefined) delete process.env[key]; else process.env[key] = previous[key];
    }
  }
});
