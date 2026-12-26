import { test, expect } from '@playwright/test';
import { createCustomerClient, type ReturnCommand } from '../src/customer/client';

const id = () => crypto.randomUUID();
const accountId = id(), shipmentId = id();
const command: ReturnCommand = { accountId, shipmentId, parcelIds: [id(), id()], key: id() };
const headers = { 'Cache-Control': 'no-store' };
const receipt = { shipmentId, parcelIds: [...command.parcelIds].sort(), requestId: id(), requestVersion: 1,
  receiptId: id(), recordedAt: '2026-12-24T17:00:00Z' };
async function fixture(reply: (path: string, init: RequestInit) => Response, enabled = true, physical = false) {
  const calls: { path: string; init: RequestInit }[] = [];
  const client = createCustomerClient({ returnsTest: enabled, physicalReturnsTest: physical, lock: work => work(), now: Date.now, fetch: async (url, init = {}) => {
    const path = String(url);
    if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' });
    if (path.endsWith('/refresh')) return Response.json({ accountId, accessToken: 'synthetic-access', expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return Response.json({ accountId, displayName: 'Synthetic', verifiedEmail: 'test@example.invalid', securityVersion: 1 });
    calls.push({ path, init }); return reply(path, init);
  } });
  await client.initialize(); return { client, calls };
}

test('Return transport is default-off and binds Personal and Business commands to the canonical contract', async () => {
  const off = await fixture(() => Response.json(receipt, { headers }), false);
  await expect(off.client.returnAction('request', command)).rejects.toMatchObject({ code: 'ACTION_UNAVAILABLE' });
  expect(off.calls).toHaveLength(0);
  for (const business of [undefined, { organizationId: id(), facilityId: id() }]) {
    const { client, calls } = await fixture(path => Response.json(path.endsWith('/preview')
      ? { shipmentId, parcelIds: command.parcelIds, state: 'CAN_REQUEST' } : receipt, { headers }));
    expect(await client.returnAction('preview', { ...command, business })).toBe('CAN_REQUEST');
    expect(await client.returnAction('request', { ...command, business })).toEqual(receipt);
    expect(await client.returnAction('history', { ...command, business })).toEqual(receipt);
    expect(calls.map(c => c.path)).toEqual(['preview', 'request', 'history'].map(op => '/api/v1/customer/shipments/' + shipmentId + '/actions/' + op));
    for (const [index, { init }] of calls.entries()) {
      expect(init).toMatchObject({ method: 'POST', cache: 'no-store', credentials: 'same-origin', redirect: 'error' });
      expect(JSON.parse(String(init.body))).toEqual({ kind: 'RETURN', ...(index === 2 ? {} : { parcelIds: [...command.parcelIds].sort() }), ...business });
      expect(init.headers).toMatchObject({ Authorization: 'Bearer synthetic-access', 'X-CSRF-Token': 'synthetic-csrf' });
      expect((init.headers as Record<string, string>)['Idempotency-Key']).toBe(index === 1 ? command.key : undefined);
    }
    client.dispose();
  }
});

test('lost Return response keeps the original binding and only permits receipt recovery', async () => {
  let count = 0;
  const { client, calls } = await fixture(() => {
    if (++count === 1) throw new Error('disconnected');
    return count === 2 ? new Response(null, { status: 204, headers }) : Response.json(receipt, { headers });
  });
  await expect(client.returnAction('request', command)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  const saved = client.returnLookup(shipmentId)!; saved.key = id();
  await expect(client.returnAction('request', saved)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  for (const delta of [{ key: id() }, { parcelIds: [command.parcelIds[0]] }, { business: { organizationId: id(), facilityId: id() } }])
    await expect(client.returnAction('receipt', { ...command, ...delta })).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  expect(calls).toHaveLength(1);
  expect(await client.returnAction('receipt', command)).toBeUndefined();
  expect(await client.returnAction('receipt', command)).toEqual(receipt);
  expect(client.returnLookup(shipmentId)?.key).toBe(command.key);
  client.dispose(); expect(client.returnLookup(shipmentId)).toBeUndefined();
});

test('empty history is not eligibility and partial history cannot introduce another Parcel', async () => {
  const { client } = await fixture(path => path.endsWith('/history')
    ? new Response(null, { status: 204, headers }) : Response.json({ code: 'RETURN_SOURCE_UNAVAILABLE' }, { status: 503, headers }));
  expect(await client.returnAction('history', command)).toBeUndefined();
  await expect(client.returnAction('preview', command)).rejects.toMatchObject({ status: 503 });
  const partial = await fixture(() => Response.json({ ...receipt, parcelIds: [command.parcelIds[0]] }, { headers }));
  expect(await partial.client.returnAction('history', command)).toMatchObject({ parcelIds: [command.parcelIds[0]] });
  await expect(partial.client.returnAction('request', command)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  const wrong = await fixture(() => Response.json({ ...receipt, parcelIds: [id()] }, { headers }));
  await expect(wrong.client.returnAction('history', command)).rejects.toThrow();
});

test('Return rejects stale identity, malformed scope, excess disclosure and cacheable receipts', async () => {
  const { client, calls } = await fixture(() => Response.json(receipt, { headers }));
  for (const delta of [{ accountId: id() }, { parcelIds: [] }, { parcelIds: [id(), id()].fill(command.parcelIds[0]) }, { business: { organizationId: id(), facilityId: '' } }])
    await expect(client.returnAction('preview', { ...command, ...delta })).rejects.toThrow();
  expect(calls).toHaveLength(0);
  for (const response of [Response.json(receipt), Response.json({ ...receipt, actorId: id() }, { headers }),
    Response.json({ ...receipt, shipmentId: id() }, { headers }), Response.json({ ...receipt, requestVersion: 2 }, { headers }),
    new Response(null, { status: 204, headers })]) {
    const f = await fixture(() => response);
    await expect(f.client.returnAction('request', command)).rejects.toThrow();
  }
  const revoked = await fixture(() => Response.json({ code: 'RESOURCE_NOT_FOUND' }, { status: 404, headers }));
  await expect(revoked.client.returnAction('request', command)).rejects.toMatchObject({ status: 404 });
  expect(revoked.client.returnLookup(shipmentId)).toBeUndefined();
});

test('Return form preserves read-only Business access and stays absent when disabled', async () => {
  const { createElement } = await import('react');
  const { renderToStaticMarkup } = await import('react-dom/server');
  const { ShipmentReturn } = await import('../src/customer/ShipmentReturn');
  const { customerClient } = await import('../src/customer/client');
  const { toolsItem, toolsContext } = await import('../ui-unit-tests/support/business-tools-fixture');
  const old = customerClient.returnsEnabled;
  const snapshot = customerClient.getSnapshot;
  customerClient.getSnapshot = () => ({ status: 'authenticated', subject: { accountId, displayName: 'Synthetic', verifiedEmail: 'test@example.invalid', securityVersion: 1 }, error: null });
  try {
    customerClient.returnsEnabled = false;
    expect(renderToStaticMarkup(createElement(ShipmentReturn, { shipment: toolsItem().record.shipment, context: toolsContext }))).toBe('');
    customerClient.returnsEnabled = true;
    const html = renderToStaticMarkup(createElement(ShipmentReturn, { shipment: toolsItem().record.shipment, context: { ...toolsContext, permissions: ['shipment.draft.read'] } }));
    expect(html).toContain('Cần quyền quản lý yêu cầu'); expect(html).not.toContain('<button');
  } finally { customerClient.returnsEnabled = old; customerClient.getSnapshot = snapshot; }
});

const physicalOwner = { accountId, shipmentId, returnId: receipt.requestId, parcelIds: command.parcelIds };
const selected = { returnId: physicalOwner.returnId, returnVersion: 2, shipmentId, stationId: id(), stationVersion: 1, parcelIds: [...command.parcelIds].sort() };
const ready = { ...selected, sourceDigest: 'a'.repeat(64), confirmationId: null, handoverReceiptId: null,
  stage: 'AVAILABLE' as const, canConfirmRecipient: true, canCompleteHandover: false };
const confirmed = { ...selected, confirmationId: id(), confirmedAt: '2026-12-25T05:00:00Z',
  handoverReceiptId: null, handedOverAt: null, stage: 'RECIPIENT_CONFIRMED' as const };
const confirmation = { owner: physicalOwner, selected, key: id(), sourceDigest: ready.sourceDigest };

test('physical Return discovers server resources with current Customer session and stays default off', async () => {
  const off = await fixture(() => Response.json(ready, { headers }));
  await expect(off.client.returnHandoverCurrent(physicalOwner)).rejects.toMatchObject({ code: 'ACTION_UNAVAILABLE' });
  expect(off.calls).toHaveLength(0);
  const f = await fixture(() => Response.json(ready, { headers }), true, true);
  expect(await f.client.returnHandoverCurrent(physicalOwner)).toEqual(ready);
  expect(f.calls[0].path).toBe('/api/v1/customer/returns/' + physicalOwner.returnId + '/current');
  expect(JSON.parse(String(f.calls[0].init.body))).toEqual({ shipmentId });
  expect(f.calls[0].init).toMatchObject({ method: 'POST', cache: 'no-store', credentials: 'same-origin', redirect: 'error',
    headers: { Authorization: 'Bearer synthetic-access', 'X-CSRF-Token': 'synthetic-csrf' } });
  expect((f.calls[0].init.headers as Record<string, string>)['Idempotency-Key']).toBeUndefined();
  await expect(f.client.returnHandoverCurrent({ ...physicalOwner, accountId: id() })).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
  expect(f.calls).toHaveLength(1); f.client.dispose(); off.client.dispose();
});

test('physical Return lost response retains one exact command and only permits original receipt recovery', async () => {
  let writes = 0, lookups = 0;
  const f = await fixture(path => {
    if (path.endsWith('/confirm')) { writes++; throw Error('disconnected'); }
    lookups++; return lookups === 1 ? new Response(null, { status: 204, headers }) : Response.json(confirmed, { headers });
  }, true, true);
  await expect(f.client.returnHandoverConfirm(confirmation)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  const saved = f.client.returnHandoverPending(physicalOwner.returnId)!; saved.key = id();
  await expect(f.client.returnHandoverConfirm(confirmation)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(f.client.returnHandoverCurrent(physicalOwner)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  for (const changed of [{ ...confirmation, key: id() }, { ...confirmation, sourceDigest: 'b'.repeat(64) },
    { ...confirmation, selected: { ...selected, stationId: id() } }])
    await expect(f.client.returnHandoverReceipt(changed)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  expect(await f.client.returnHandoverReceipt(confirmation)).toBeUndefined();
  expect(f.client.returnHandoverPending(physicalOwner.returnId)?.key).toBe(confirmation.key);
  expect(await f.client.returnHandoverReceipt(confirmation)).toEqual(confirmed);
  expect(writes).toBe(1); expect(lookups).toBe(2); expect(f.calls).toHaveLength(3);
  for (const call of f.calls) {
    expect((call.init.headers as Record<string, string>)['Idempotency-Key']).toBe(confirmation.key);
    expect(JSON.parse(String(call.init.body))).toEqual({ returnVersion: 2, shipmentId, stationId: selected.stationId,
      stationVersion: 1, parcelIds: selected.parcelIds, sourceDigest: ready.sourceDigest, acknowledged: true });
  }
  expect(f.client.returnHandoverPending(physicalOwner.returnId)).toBeUndefined(); f.client.dispose();
});

test('physical Return rejects wrong resources, internal disclosure, invalid stage and foreign receipts', async () => {
  for (const value of [{ ...ready, actorId: id() }, { ...ready, parcelIds: [command.parcelIds[0]] },
    { ...ready, returnVersion: 3 }, { ...ready, stage: 'RETURNED' }, { ...ready, canCompleteHandover: true }, { ...ready, sourceDigest: 'invalid' }]) {
    const f = await fixture(() => Response.json(value, { headers }), true, true);
    await expect(f.client.returnHandoverCurrent(physicalOwner)).rejects.toThrow(); f.client.dispose();
  }
  for (const reply of [Response.json(confirmed), Response.json({ ...confirmed, stationId: id() }, { headers }),
    Response.json({ ...confirmed, stage: 'AVAILABLE' }, { headers }), Response.json({ ...confirmed, recipientId: id() }, { headers })]) {
    const f = await fixture(() => reply, true, true);
    await expect(f.client.returnHandoverConfirm(confirmation)).rejects.toThrow();
    expect(f.client.returnHandoverPending(physicalOwner.returnId)?.key).toBe(confirmation.key);
    f.client.dispose(); expect(f.client.returnHandoverPending(physicalOwner.returnId)).toBeUndefined();
  }
  const f = await fixture(() => Response.json({ code: 'RESOURCE_NOT_FOUND' }, { status: 404, headers }), true, true);
  await expect(f.client.returnHandoverConfirm(confirmation)).rejects.toMatchObject({ status: 404 });
  expect(f.client.returnHandoverPending(physicalOwner.returnId)).toBeUndefined(); f.client.dispose();
});
