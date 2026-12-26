import { test, expect } from '@playwright/test';
import { createCustomerClient } from '../src/customer/client';

const id = () => crypto.randomUUID();
const accountId = id(), shipmentId = id(), key = id();
const original = { accountId, shipmentId, parcelIds: [id(), id()], key };
const receipt = { id: id(), recordedAt: '2026-12-20T03:46:11.000Z' };
const headers = { 'Cache-Control': 'no-store' };

async function fixture(reply: () => Response, enabled = true) {
  const calls: { path: string; init: RequestInit }[] = [];
  const client = createCustomerClient({ preIntakeTest: enabled, lock: work => work(), now: Date.now, fetch: async (url, init) => {
    const path = String(url);
    if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' });
    if (path.endsWith('/refresh')) return Response.json({ accountId, accessToken: 'synthetic-access', expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return Response.json({ accountId, displayName: 'Synthetic', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
    calls.push({ path, init: init ?? {} });
    return reply();
  } });
  await client.initialize();
  return { client, calls };
}

test('personal cancellation never repeats the write on response loss or an absent receipt', async () => {
  let step = 0;
  const { client, calls } = await fixture(() => {
    if (++step === 1) throw new Error('disconnected');
    if (step === 2) return new Response(null, { status: 204, headers });
    return Response.json(receipt, { headers });
  });
  await expect(client.cancellation('submit', original)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  const saved = client.cancellationLookup(shipmentId)!;
  expect(saved.key).toBe(key);
  saved.key = id();
  await expect(client.cancellation('submit', saved)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(client.cancellation('receipt', saved)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  expect(client.cancellationLookup(shipmentId)?.key).toBe(key);
  expect(calls).toHaveLength(1);
  expect(await client.cancellation('receipt', original)).toBeUndefined();
  expect(await client.cancellation('receipt', original)).toEqual(receipt);
  client.dispose();
  expect(client.cancellationLookup(shipmentId)).toBeUndefined();
  const path = '/api/v1/customer/shipments/' + shipmentId + '/cancellation';
  expect(calls.map(c => c.path)).toEqual([path, path + '/receipt', path + '/receipt']);
  for (const { init } of calls) {
    expect(init).toMatchObject({ method: 'POST', cache: 'no-store', credentials: 'same-origin', redirect: 'error' });
    expect(init.headers).toMatchObject({ 'Idempotency-Key': key, 'X-CSRF-Token': 'synthetic-csrf', Authorization: 'Bearer synthetic-access' });
    expect(JSON.parse(String(init.body))).toEqual({ parcelIds: [...original.parcelIds].sort() });
  }
});

test('a cancellation committed elsewhere has no receipt under this tab’s key', async () => {
  for (const business of [undefined, { organizationId: id(), facilityId: id() }]) {
    const command = { ...original, business };
    const { client, calls } = await fixture(() => Response.json({ code: 'SHIPMENT_CANCELLED' }, { status: 409, headers }));
    await expect(client.cancellation('submit', command)).rejects.toMatchObject({ status: 409, code: 'SHIPMENT_CANCELLED' });
    expect(client.cancellationLookup(shipmentId)).toBeUndefined();
    expect(client.cancellationConflict(shipmentId)).toBe(true);
    expect(client.cancellationConflict(id())).toBe(false);
    await expect(client.cancellation('receipt', command)).rejects.toMatchObject({ code: 'SHIPMENT_CANCELLED' });
    await expect(client.cancellation('submit', { ...command, key: id() })).rejects.toMatchObject({ code: 'SHIPMENT_CANCELLED' });
    expect(calls).toHaveLength(1);
    client.dispose();
    expect(client.cancellationConflict(shipmentId)).toBe(false);
  }
});

test('business binds only the original facility, organization and exact parcel set', async () => {
  const { client, calls } = await fixture(() => Response.json(receipt, { headers }));
  const business = { organizationId: id(), facilityId: id() };
  expect(await client.cancellation('submit', { ...original, business })).toEqual(receipt);
  expect(calls[0].path).toBe('/api/v1/merchant-organizations/' + business.organizationId + '/shipments/' + shipmentId + '/cancellation');
  expect(JSON.parse(String(calls[0].init.body))).toEqual({ facilityId: business.facilityId, parcelIds: [...original.parcelIds].sort() });
  for (const bad of [{ accountId: id() }, { parcelIds: [key, key] }, { parcelIds: [] }, { business: { ...business, facilityId: '' } }])
    await expect(client.cancellation('submit', { ...original, ...bad })).rejects.toThrow();
  expect(calls).toHaveLength(1);
});

test('disabled transport, rejection, cacheable or excessive responses never confirm cancellation', async () => {
  const off = await fixture(() => Response.json(receipt, { headers }), false);
  await expect(off.client.cancellation('submit', original)).rejects.toMatchObject({ code: 'ACTION_UNAVAILABLE' });
  expect(off.calls).toHaveLength(0);
  for (const response of [Response.json(receipt), Response.json({ ...receipt, actor: accountId }, { headers }),
    new Response(null, { status: 204, headers }), Response.json({ code: 'CANCEL_NOT_ELIGIBLE' }, { status: 409, headers })]) {
    const { client, calls } = await fixture(() => response);
    await expect(client.cancellation('submit', original)).rejects.toThrow();
    expect(calls).toHaveLength(1);
  }
});

test('cancellation does not hide permitted Business detail from a member without action authority', async () => {
  const { createElement } = await import('react');
  const { renderToStaticMarkup } = await import('react-dom/server');
  const { ShipmentCancellation } = await import('../src/customer/ShipmentCancellation');
  const { customerClient } = await import('../src/customer/client');
  const { toolsItem, toolsContext } = await import('../ui-unit-tests/support/business-tools-fixture');
  const enabled = customerClient.preIntakeEnabled;
  customerClient.preIntakeEnabled = true;
  try {
    const html = renderToStaticMarkup(createElement(ShipmentCancellation, {
      shipment: toolsItem().record.shipment,
      context: { ...toolsContext, permissions: ['shipment.draft.read'] },
      children: createElement('h2', null, 'Permitted Business shipment detail'),
    }));
    expect(html).toContain('Permitted Business shipment detail');
    expect(html).toContain('Quyền xem vận đơn không bao gồm hủy');
    expect(html).not.toContain('Đang kiểm tra trạng thái hủy');
    expect(html).not.toContain('<button');
  } finally { customerClient.preIntakeEnabled = enabled; }
});
