import { EventEmitter } from 'node:events';
import { test, expect, type Page } from '@playwright/test';
import { observeDeliveryEntry } from '../runtime-tests/support/delivery-entry';

const origin = 'https://127.0.0.1:12345';
const shipment = '/api/v1/customer/shipments/hidden';
const detail = '/personal/shipments/hidden?tab=tracking';

function setup(location: string) {
  const page = Object.assign(new EventEmitter(), { url: () => location });
  const observation = observeDeliveryEntry(page as unknown as Page, origin, shipment, detail);
  function start(path: string, method = 'GET', host = origin) {
    const request = { url: () => host + path, method: () => method };
    page.emit('request', request);
    return {
      response: (status: number) => page.emit('response', { request: () => request, status: () => status }),
      fail: () => page.emit('requestfailed', request),
    };
  }
  return { observation, start, page };
}

test('a rejected cold refresh and a lost detail refresh remain distinct after login', () => {
  const { observation, start, page } = setup(origin + '/login?next=hidden');
  start('/api/v1/customer-auth/refresh', 'POST').response(401);
  observation.signingIn();
  start('/api/v1/customer-auth/login', 'POST').response(200);
  const me = start('/api/v1/customer-auth/me');
  observation.openingDetail();
  start('/api/v1/customer-auth/csrf').response(200);
  me.response(200);
  start('/api/v1/customer-auth/refresh', 'POST').fail();
  const report = observation.finish();
  expect(report.screen).toBe('LOGIN');
  expect(report.requests.map(({ stage, step, status, failed }) => [stage, step, status, failed])).toEqual([
    ['LOGIN_PAGE', 'REFRESH', 401, undefined], ['SIGN_IN', 'LOGIN', 200, undefined],
    ['SIGN_IN', 'ME', 200, undefined], ['OPEN_DETAIL', 'CSRF', 200, undefined],
    ['OPEN_DETAIL', 'REFRESH', undefined, true],
  ]);
  expect(page.eventNames()).toEqual([]);
  expect(JSON.stringify(report)).not.toContain('hidden');
});

for (const failure of ['CSRF', 'LOGIN', 'ME']) {
  test('a 503 during sign-in identifies only the failed step ' + failure, () => {
    const { observation, start } = setup(origin + '/login');
    start('/api/v1/customer-auth/refresh', 'POST').response(401);
    observation.signingIn();
    for (const step of ['CSRF', 'LOGIN', 'ME']) {
      start('/api/v1/customer-auth/' + step.toLowerCase(), step === 'LOGIN' ? 'POST' : 'GET')
        .response(step === failure ? 503 : 200);
      if (step === failure) break;
    }
    const report = observation.finish();
    expect(report.screen).toBe('LOGIN');
    expect(report.requests.filter(r => r.status === 503)).toEqual([
      { stage: 'SIGN_IN', step: failure, status: 503, startedMs: expect.any(Number) },
    ]);
  });
}

test('only same-origin milestones for the requested shipment are recorded without identifiers', () => {
  const { observation, start } = setup(origin + detail);
  observation.openingDetail();
  start('/api/v1/customer-auth/me', 'GET', 'https://unrelated.invalid').response(200);
  start('/api/v1/customer-auth/login', 'GET').response(401);
  start(shipment + '-foreign').response(200);
  start(shipment + '/tracking?schemaVersion=hidden').response(200);
  start(shipment + '?private=hidden').response(200);
  start(shipment + '/tracking?schemaVersion=PRIVATE_LINEHAUL_TRACKING_2').response(200);
  start(shipment + '/tracking?schemaVersion=PRIVATE_DELIVERY_TRACKING_1&key=hidden').response(503);
  const report = observation.finish();
  expect(report.screen).toBe('DETAIL');
  expect(report.requests.map(r => [r.step, r.status])).toEqual([['SHIPMENT', 200], ['LINEHAUL', 200], ['DELIVERY', 503]]);
  expect(JSON.stringify(report)).not.toMatch(/hidden|foreign|127\.0\.0\.1|unrelated|api\/v1/);
});

test('the entry log is bounded and listeners stop with the observation', () => {
  const { observation, start } = setup('about:blank');
  for (let i = 0; i < 36; i++) start(shipment).response(200);
  const result = observation.finish();
  start(shipment).response(500);
  expect(result.screen).toBe('OTHER');
  expect(result.truncated).toBe(true);
  expect(result.requests).toHaveLength(32);
  expect(result.requests.every(r => r.status === 200)).toBe(true);
});
