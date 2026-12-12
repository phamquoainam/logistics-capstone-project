import { test, expect } from '@playwright/test';
import { parseReleaseWorkspace, parseReleaseResult, validReleaseCommand } from '../src/customer/station-delivery-release';
import { createStaffClient } from '../src/customer/staff-client';
import { assignmentFixture, assignmentId as id, assignmentSite as site, assignmentCourier as courier, assignmentTime as time } from './fixtures/delivery-assignments';
function workspace(count = 2) {
  const full = assignmentFixture(count);
  return { load: { reference: { assignmentId: id, assignmentVersion: 1 }, siteId: site, courierId: courier, items: full.assignment.items }, side: 'OPS' as const,
    scans: { parcelIds: full.assignment.items.map(item => item.binding.parcelId) }, courierConfirmed: true, opsConfirmed: false, completed: null, canConfirm: true };
}
test('release preserves complete201 bindings and rejects foreign incomplete unknown or reordered source', () => {
  const full = assignmentFixture(201), source = workspace(201);expect(parseReleaseWorkspace(source, full).load.items).toHaveLength(201);
  for (const wrong of [{ ...source, native: {} }, { ...source, side: 'COURIER' }, { ...source, load: { ...source.load, siteId: courier } }, { ...source, load: { ...source.load, items: source.load.items.slice(0, 100) } },
    { ...source, load: { ...source.load, items: [...source.load.items].reverse() } }, { ...source, scans: { parcelIds: [source.scans.parcelIds[0], source.scans.parcelIds[0]] } }, { ...source, scans: { parcelIds: [courier] } }]) expect(() => parseReleaseWorkspace(wrong, full)).toThrow('RESPONSE_INVALID');
});
test('one party or partial scans cannot represent final Ops authority or completed custody', () => {
  const full = assignmentFixture(), source = workspace();
  for (const wrong of [{ ...source, courierConfirmed: false }, { ...source, scans: { parcelIds: source.scans.parcelIds.slice(0, 1) } }, { ...source, opsConfirmed: true },
    { ...source, completed: { movementId: site, confirmedAt: time } }, { ...source, completed: { movementId: site, confirmedAt: time }, opsConfirmed: true }]) expect(() => parseReleaseWorkspace(wrong, full)).toThrow('RESPONSE_INVALID');
  expect(parseReleaseWorkspace({ ...source, courierConfirmed: false, canConfirm: false }, full).completed).toBeNull();
  expect(parseReleaseWorkspace({ ...source, opsConfirmed: true, completed: { movementId: site, confirmedAt: time }, canConfirm: false }, full).opsConfirmed).toBe(true);
});
test('a release receipt needs a real calendar instant on both read and confirmation replay', () => {
  const full = assignmentFixture(), source = workspace(), key = '55555555-5555-4555-8555-555555555555';
  const command = { reference: source.load.reference, operation: 'CONFIRM' as const, loadChecked: true as const };
  const receipt = { operationId: key, ...command.reference, operation: command.operation, replayed: true };
  const released = (confirmedAt: string) => ({
    ...source, opsConfirmed: true, completed: { movementId: site, confirmedAt }, canConfirm: false,
  });
  for (const invalid of ['2026-02-29T08:00:00Z', '2026-04-31T23:45:00-05:00', '2026-12-06', '2026-12-06T24:00:00Z', '2026-12-06T08:00:00']) {
    const response = released(invalid);
    expect(() => parseReleaseWorkspace(response, full), invalid).toThrow('RESPONSE_INVALID');
    expect(() => parseReleaseResult({ workspace: response, receipt }, full, key, command), invalid).toThrow('RESPONSE_INVALID');
  }
  for (const valid of [time, '2028-02-29T00:01:02.123456+07:00', '2028-02-29T23:59:59.123456789Z']) {
    const response = released(valid);
    expect(parseReleaseWorkspace(response, full).completed?.confirmedAt).toBe(valid);
    expect(parseReleaseResult({ workspace: response, receipt }, full, key, command).receipt.replayed).toBe(true);
  }
});
test('release original result binds operation key reference whole assignment and actual final movement', () => {
  const full = assignmentFixture(), key = '55555555-5555-4555-8555-555555555555';
  const command = { reference: { assignmentId: id, assignmentVersion: 1 }, operation: 'CONFIRM' as const, loadChecked: true as const };
  const result = { workspace: { ...workspace(), opsConfirmed: true, completed: { movementId: site, confirmedAt: time }, canConfirm: false }, receipt: { operationId: key, assignmentId: id, operation: 'CONFIRM', assignmentVersion: 1, replayed: true } };
  expect(parseReleaseResult(result, full, key, command).receipt.replayed).toBe(true);
  for (const wrong of [{ ...result, workspace: workspace() }, { ...result, receipt: { ...result.receipt, operationId: site } }, { ...result, receipt: { ...result.receipt, assignmentVersion: 2 } }, { ...result, receipt: { ...result.receipt, actorId: site } }]) expect(() => parseReleaseResult(wrong, full, key, command)).toThrow('RESPONSE_INVALID');
  expect(validReleaseCommand({ ...command, reference: { ...command.reference, assignmentVersion: 2 } }, full)).toBe(false);
  expect(validReleaseCommand({ reference: command.reference, operation: 'SCAN', scan: { ...full.labels[0], barcode: full.labels[1].barcode } }, full)).toBe(false);
});
test('release transport is closed to three Ops paths with original key and numeric IfMatch', async () => {
  const calls: { path: string; init?: RequestInit }[] = [];
  const client = createStaffClient({ now: () => Date.parse(time), lock: async work => work(), fetch: async (url, init) => {
    const path = String(url);calls.push({ path, init });const value = path.endsWith('/csrf') ? { csrfToken: 'synthetic-release-csrf' } : path.endsWith('/login') ? { accessToken: 'o'.repeat(128), accountId: courier, expiresAt: new Date(Date.parse(time) + 900000).toISOString() } : path.endsWith('/me') ? { accountId: courier, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' } : {};
    return Response.json(value, { headers: { 'Cache-Control': 'no-store' } });
  } }, 'OPERATIONS');
  await client.login('ops@example.invalid', 'synthetic-password');const prefix = `ops/sites/${site}/delivery-assignments/${id}/release`;
  await client.deliveryReleaseRequest(prefix, value => value);
  await client.deliveryReleaseRequest(prefix + '/confirm', value => value, 'POST', { loadChecked: true }, id, 1);
  expect(calls.at(-1)?.init?.headers).toMatchObject({ 'If-Match': '"1"', 'Idempotency-Key': id });expect(calls.at(-1)?.init?.headers).not.toHaveProperty('Accept');
  const before = calls.length;
  for (const path of [prefix + '?mode=REPLAY', prefix + '/commands/' + id, prefix + '/revoke', `courier/delivery-assignments/${id}/release`]) await expect(client.deliveryReleaseRequest(path, value => value)).rejects.toThrow('AUTHORITY_REQUIRED');
  await expect(client.deliveryReleaseRequest(prefix + '/confirm', value => value, 'POST', { loadChecked: true }, id)).rejects.toThrow('VALIDATION_FAILED');
  await expect(client.deliveryReleaseRequest(prefix, value => value, 'DELETE')).rejects.toThrow('AUTHORITY_REQUIRED');expect(calls).toHaveLength(before);
  const support = createStaffClient({ lock: async work => work(), fetch: async () => { throw new Error('UNEXPECTED_FETCH'); } }, 'SUPPORT');
  await expect(support.deliveryReleaseRequest(prefix, value => value)).rejects.toThrow('AUTHORITY_REQUIRED');
});
