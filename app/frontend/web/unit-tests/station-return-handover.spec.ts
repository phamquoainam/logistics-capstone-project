import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import type { StationReturnCommand } from '../src/customer/return-handover';

const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const owner = { accountId: id(1), returnId: id(2), shipmentId: id(3), parcelIds: [id(4), id(5)] };
const selected = { returnId: owner.returnId, returnVersion: 2, shipmentId: owner.shipmentId, stationId: id(6), stationVersion: 1, parcelIds: [...owner.parcelIds] };
const command: StationReturnCommand = { owner, selected, key: id(7), sourceDigest: 'a'.repeat(64), confirmationId: id(8) };
const current = { ...selected, confirmationId: id(8), handoverReceiptId: null, stage: 'RECIPIENT_CONFIRMED', canConfirmRecipient: false, canCompleteHandover: true, sourceDigest: 'a'.repeat(64) };
const receipt = { ...selected, confirmationId: id(8), handoverReceiptId: id(9), stage: 'RETURNED', confirmedAt: '2026-12-25T05:00:00Z', handedOverAt: '2026-12-25T05:00:01Z' };
function fixture(enabled = true) {
  const calls: { path: string; body: unknown; key: string | null }[] = [];
  const identity = { accountId: owner.accountId, environment: 'TEST' };
  let result: (path: string) => Response | Promise<Response> = path => Response.json(path.endsWith('/current') ? current : receipt, { headers: { 'Cache-Control': 'no-store' } });
  let gate: Promise<void> | undefined;
  const now = Date.parse('2026-12-25T05:00:00Z');
  const client = createStaffClient({ physicalReturnsTest: enabled, now: () => now,
    lock: async work => { const pause = gate; gate = undefined; await pause; return work(); },
    fetch: async (input, init) => {
      const path = String(input);
      if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-return-operations-csrf' });
      if (path.endsWith('/refresh') || path.endsWith('/login')) return Response.json({ accountId: identity.accountId, accessToken: 'o'.repeat(128), expiresAt: new Date(now + 900000).toISOString() });
      if (path.endsWith('/me')) return Response.json({ ...identity, displayName: 'Synthetic Operations', principalType: 'STAFF', purpose: 'OPERATIONS' });
      if (path.endsWith('/logout')) return new Response(null, { status: 204 });
      const headers = new Headers(init?.headers);
      expect(headers.get('Authorization')).toBe('Bearer ' + 'o'.repeat(128));
      expect(headers.get('X-CSRF-Token')).toBe('synthetic-return-operations-csrf');
      expect(init?.method).toBe('POST'); expect(init?.cache).toBe('no-store');
      calls.push({ path, body: JSON.parse(String(init?.body)), key: headers.get('Idempotency-Key') });
      return result(path);
    },
  }, 'OPERATIONS');
  return { client, calls, identity, respond: (f: typeof result) => { result = f; }, pause: (p: Promise<void>) => { gate = p; } };
}
test('Station completion uses its own session, exact confirmation and minimal original body', async () => {
  const f = fixture(); await f.client.initialize();
  expect(await f.client.returnHandoverCurrent(owner, selected.stationId)).toEqual(current);
  expect(f.calls[0]).toEqual({ path: '/api/v1/ops/sites/' + selected.stationId + '/returns/' + owner.returnId + '/current', body: { shipmentId: owner.shipmentId }, key: null });
  expect(await f.client.returnHandoverComplete(command)).toEqual(receipt);
  expect(f.calls[1].body).toEqual({ returnVersion: 2, shipmentId: owner.shipmentId, stationVersion: 1,
    parcelIds: owner.parcelIds, sourceDigest: command.sourceDigest, confirmationId: command.confirmationId, acknowledged: true });
  expect(f.calls[1].key).toBe(command.key); expect(f.client.returnHandoverPending(owner.returnId)).toBeUndefined();
});
test('unknown Station completion permits only original receipt lookup and preserves unresolved204', async () => {
  const f = fixture(); await f.client.initialize(); f.respond(() => { throw Error('simulated connection loss'); });
  await expect(f.client.returnHandoverComplete(command)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  await expect(f.client.returnHandoverComplete(command)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(f.client.returnHandoverCurrent(owner, selected.stationId)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(f.client.returnHandoverReceipt({ ...command, confirmationId: id(10) })).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  f.respond(() => new Response(null, { status: 204, headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnHandoverReceipt(command)).toBeUndefined(); expect(f.client.returnHandoverPending(owner.returnId)).toEqual(command);
  f.respond(() => Response.json(receipt, { headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnHandoverReceipt(command)).toEqual(receipt);
  expect(f.calls.filter(c => c.path.endsWith('/complete'))).toHaveLength(1);
  expect(f.calls.filter(c => c.path.endsWith('/receipt')).every(c => c.key === command.key)).toBe(true);
});
test('Station read rejects foreign scope, recipient authority, extra disclosure and missing no-store', async () => {
  const f = fixture(); await f.client.initialize();
  for (const result of [{ ...current, stationId: id(10) }, { ...current, canConfirmRecipient: true }, { ...current, recipient: 'private' }]) {
    f.respond(() => Response.json(result, { headers: { 'Cache-Control': 'no-store' } }));
    await expect(f.client.returnHandoverCurrent(owner, selected.stationId)).rejects.toThrow();
  }
  f.respond(() => Response.json(current));
  await expect(f.client.returnHandoverCurrent(owner, selected.stationId)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  f.respond(() => Response.json(receipt, { status: 202, headers: { 'Cache-Control': 'no-store' } }));
  await expect(f.client.returnHandoverComplete(command)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  expect(f.client.returnHandoverPending(owner.returnId)).toEqual(command);
});
test('default-off, changed operator, invalid confirmation and logout never reopen a pending write', async () => {
  const off = fixture(false); await off.client.initialize();
  await expect(off.client.returnHandoverComplete(command)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' }); expect(off.calls).toEqual([]);
  const f = fixture(); await f.client.initialize();
  await expect(f.client.returnHandoverComplete({ ...command, confirmationId: '' })).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  let release!: () => void; f.pause(new Promise<void>(resolve => { release = resolve; }));
  const waiting = f.client.returnHandoverComplete(command);
  f.identity.accountId = id(11); await f.client.login('synthetic@example.invalid', 'synthetic-password'); release();
  await expect(waiting).rejects.toThrow(); expect(f.calls).toEqual([]);
  f.identity.accountId = owner.accountId; await f.client.login('synthetic@example.invalid', 'synthetic-password');
  f.respond(() => { throw Error('simulated connection loss'); });
  await expect(f.client.returnHandoverComplete(command)).rejects.toThrow(); expect(f.client.returnHandoverPending(owner.returnId)).toBeDefined();
  await f.client.logout(); expect(f.client.returnHandoverPending(owner.returnId)).toBeUndefined();
});

const approvalOwner = { accountId: owner.accountId, stationId: selected.stationId, returnId: owner.returnId };
const approval = { returnId: owner.returnId, returnVersion: 2, status: 'APPROVED', receiptId: id(12), decidedAt: '2026-12-25T05:00:00Z' };
test('case approval reads current state without a key and exposes only approved metadata', async () => {
  const f = fixture(); await f.client.initialize();
  const requested = { ...approval, returnVersion: 1, status: 'REQUESTED', receiptId: null, decidedAt: null };
  f.respond(() => Response.json(requested, { headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnApproval(approvalOwner, 'current')).toEqual(requested);
  expect(f.calls[0].key).toBeNull(); expect(f.calls[0].body).toEqual({ requestVersion: 1 });
  f.respond(() => Response.json(approval, { headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnApproval(approvalOwner, 'approve', command.key)).toEqual(approval);
  expect(f.calls[1].body).toEqual({ requestVersion: 1, acknowledged: true });
  expect(f.client.returnApprovalPending(owner.returnId)).toBeUndefined();
  expect(await f.client.returnApproval(approvalOwner, 'current')).toEqual(approval);
});
test('unknown approval retains original binding, blocks resubmission and only looks up the receipt', async () => {
  const f = fixture(); await f.client.initialize();
  f.respond(() => { throw Error('simulated response loss'); });
  await expect(f.client.returnApproval(approvalOwner, 'approve', command.key)).rejects.toThrow();
  expect(f.client.returnApprovalPending(owner.returnId)).toEqual({ ...approvalOwner, key: command.key });
  await expect(f.client.returnApproval(approvalOwner, 'approve', command.key)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(f.client.returnApproval(approvalOwner, 'current')).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(f.client.returnApproval({ ...approvalOwner, stationId: id(13) }, 'receipt', command.key)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  f.respond(() => new Response(null, { status: 204, headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnApproval(approvalOwner, 'receipt', command.key)).toBeUndefined();
  f.respond(() => Response.json(approval, { headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnApproval(approvalOwner, 'receipt', command.key)).toEqual(approval);
  expect(f.calls.filter(c => c.path.endsWith('/approve'))).toHaveLength(1);
});
test('approval denies disabled or changed scope, extra disclosure and clears pending on logout', async () => {
  const off = fixture(false); await off.client.initialize();
  await expect(off.client.returnApproval(approvalOwner, 'current')).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  expect(off.calls).toEqual([]);
  const f = fixture(); await f.client.initialize();
  for (const value of [{ ...approval, returnId: id(13) }, { ...approval, actor: 'private' }]) {
    f.respond(() => Response.json(value, { headers: { 'Cache-Control': 'no-store' } }));
    await expect(f.client.returnApproval(approvalOwner, 'current')).rejects.toThrow();
  }
  f.respond(() => Response.json(approval));
  await expect(f.client.returnApproval(approvalOwner, 'current')).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  f.respond(() => { throw Error('simulated response loss'); });
  await expect(f.client.returnApproval(approvalOwner, 'approve', command.key)).rejects.toThrow();
  await f.client.logout(); expect(f.client.returnApprovalPending(owner.returnId)).toBeUndefined();
});
