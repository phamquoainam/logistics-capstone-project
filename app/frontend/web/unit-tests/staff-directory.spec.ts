import { test, expect } from '@playwright/test';
import { parseStaffDetail, parseStaffPage } from '../src/admin/staff-directory-data';
const id = '20000000-0000-4000-8000-000000000001';
const item = { id, username: 'staff.synthetic', displayName: 'Synthetic Staff', emailMasked: 's•••@example.invalid', accountStatus: 'ACTIVE', emailVerified: true, principalState: 'ACTIVE', accountVersion: 2, principalVersion: 2 };
const sources = { employment: 'SOURCE_NOT_IMPLEMENTED', unitAssignments: 'SOURCE_NOT_IMPLEMENTED', accountSecurity: 'SOURCE_NOT_IMPLEMENTED' };
test('closed Staff DTO retains separate account/principal state and unavailable sources', () => {
  expect(parseStaffDetail({ item: { ...item, principalState: 'CANCELLED' }, sources }, id).item.principalState).toBe('CANCELLED');
  expect(parseStaffPage({ items: [item], nextCursor: id, sources }).nextCursor).toBe(id);
});
test('raw contacts, unknown private fields and invented employment sources are rejected', () => {
  for (const invalid of [{ ...item, emailMasked: 'staff@example.invalid' }, { ...item, email: 'staff@example.invalid' }, { ...item, accountVersion: Number.MAX_SAFE_INTEGER + 1 }, { ...item, emailVerified: false }]) expect(() => parseStaffDetail({ item: invalid, sources }, id)).toThrow('RESPONSE_INVALID');
  expect(() => parseStaffDetail({ item, sources: { ...sources, employment: 'ACTIVE' } }, id)).toThrow('RESPONSE_INVALID');
});
test('foreign detail, duplicate or nonadvancing rows and unbound cursors are rejected', () => {
  expect(() => parseStaffDetail({ item, sources }, '20000000-0000-4000-8000-000000000002')).toThrow('RESPONSE_INVALID');
  for (const invalid of [{ items: [item, item], nextCursor: null, sources }, { items: [], nextCursor: id, sources }, { items: [item], nextCursor: '20000000-0000-4000-8000-000000000002', sources }]) expect(() => parseStaffPage(invalid)).toThrow('RESPONSE_INVALID');
  expect(() => parseStaffPage({ items: [item], nextCursor: null, sources }, id)).toThrow('RESPONSE_INVALID');
});
