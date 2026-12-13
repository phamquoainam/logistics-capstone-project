import { expect, test } from '@playwright/test';
import { CustomerApiError } from '../src/customer/client';
import { refreshLinehaul } from '../src/customer/linehaul-refresh';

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
