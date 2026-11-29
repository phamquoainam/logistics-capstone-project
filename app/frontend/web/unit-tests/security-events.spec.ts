import { test, expect } from '@playwright/test';
import { canonicalTime, eventParameters, parseOwnEventPage, utc } from '../src/admin/security-events-data';
const query = { from: '2026-11-25T00:00:00Z', to: '2026-11-26T00:00:00Z' };
const coverage = { sessionEvents: 'AVAILABLE', failedAuthentication: 'SOURCE_NOT_IMPLEMENTED', privilegeChanges: 'SOURCE_NOT_IMPLEMENTED', unusualExports: 'SOURCE_NOT_IMPLEMENTED', incidents: 'SOURCE_NOT_IMPLEMENTED' };
const event = { id: 'f0000000-0000-4000-8000-000000000001', type: 'IDENTITY_LOGIN', occurredAt: '2026-11-25T12:00:00.123002Z' };
const response = (items: unknown[] = [event]) => ({ items, nextCursor: null, scope: 'CURRENT_ACCOUNT', coverage });
test('canonical UTC and page ordering preserve microsecond precision', () => {
  expect(utc('2026-11-25T00:00:00.000Z')).toBe(false); expect(canonicalTime(Date.parse(query.from))).toBe(query.from);
  const earlier = { ...event, id: '10000000-0000-4000-8000-000000000001', occurredAt: '2026-11-25T12:00:00.123001Z' };
  expect(parseOwnEventPage(response([event, earlier]), query).items).toHaveLength(2);
  expect(() => parseOwnEventPage(response([earlier, event]), query)).toThrow('RESPONSE_INVALID');
  expect(eventParameters(query).has('actorId')).toBe(false);
});
test('PII extra fields, foreign coverage and unsupported event types are rejected', () => {
  for (const invalid of [{ ...event, reason: 'private@example.invalid' }, { ...event, type: 'STAFF_LOGIN' }, { ...event, occurredAt: query.to }, { ...event, occurredAt: '2026-11-24T00:00:00Z' }]) expect(() => parseOwnEventPage(response([invalid]), query)).toThrow('RESPONSE_INVALID');
  expect(() => parseOwnEventPage({ ...response(), scope: 'SYSTEM' }, query)).toThrow('RESPONSE_INVALID');
  expect(() => parseOwnEventPage({ ...response(), coverage: { ...coverage, incidents: 'AVAILABLE' } }, query)).toThrow('RESPONSE_INVALID');
});
test('duplicate IDs, wrong selected type and empty page with cursor fail closed', () => {
  expect(() => parseOwnEventPage(response([event, event]), query)).toThrow('RESPONSE_INVALID');
  expect(() => parseOwnEventPage(response(), { ...query, type: 'IDENTITY_LOGOUT' })).toThrow('RESPONSE_INVALID');
  expect(() => parseOwnEventPage({ ...response([]), nextCursor: 'opaque_cursor' }, query)).toThrow('RESPONSE_INVALID');
});
