import { expect, test } from '@playwright/test';
import { CustomerApiError } from '../src/customer/client';
import { readTogether, refreshLinehaul } from '../src/customer/linehaul-refresh';

test('session expiry ends a refresh even with a stalled detail request', async () => {
  const expired = new CustomerApiError('SESSION_INVALID', 401);
  const stalled = new Promise<never>(() => { /* No response until after the session ends. */ });
  await expect(refreshLinehaul(stalled, Promise.reject(expired))).rejects.toBe(expired);
});

test('a transient error cannot mask revocation from the other read', async () => {
  const denied = new CustomerApiError('AUTHORITY_REQUIRED', 403);
  const unavailable = new CustomerApiError('TRANSFER_UNAVAILABLE', 503);
  await expect(refreshLinehaul(Promise.reject(unavailable), Promise.reject(denied))).rejects.toBe(denied);
});

test('ordinary read errors still allow independently verified data after a write', async () => {
  const unavailable = new CustomerApiError('TRANSFER_UNAVAILABLE', 503);
  const detail = { version: 7 };
  const [current, page] = await refreshLinehaul(Promise.resolve(detail), Promise.reject(unavailable));
  expect(current).toEqual({ status: 'fulfilled', value: detail });
  expect(page).toEqual({ status: 'rejected', reason: unavailable });
});

test('a later denial wins over a transient failure even when the third read never settles', async () => {
  const unavailable = new CustomerApiError('SERVICE_UNAVAILABLE', 503);
  const denied = new CustomerApiError('AUTHORITY_REQUIRED', 403);
  const stalled = new Promise<never>(() => { /* still pending when access is revoked */ });
  let rejectHistory!: (error: unknown) => void;
  const history = new Promise<never>((_, reject) => { rejectHistory = reject; });
  const pending = readTogether([Promise.reject(unavailable), stalled, history]);
  await Promise.resolve();
  rejectHistory(denied);
  await expect(pending).rejects.toBe(denied);
});

test('a complete read requires every value and preserves the original non-authority error', async () => {
  const first = Promise.resolve({ version: 7 });
  const unavailable = new CustomerApiError('SERVICE_UNAVAILABLE', 503);
  await expect(readTogether([first, Promise.reject(unavailable)])).rejects.toBe(unavailable);
  const [detail, history] = await readTogether([first, Promise.resolve(['event'])]);
  expect(detail.version).toBe(7);
  expect(history).toEqual(['event']);
});
