import { createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import { handbackPage } from '../src/features/returns/courierHandbacks';

const id = (n: number) => '00000000-0000-4000-a000-' + String(n).padStart(12, '0');
const site = id(1), courier = id(2), origin = 'https://127.0.0.1:17521';
const station = { id: site, name: 'Trạm', type: 'STATION' as const, code: 'A', version: 4 };
const item = { stationId: site, stationVersion: 4, requestId: id(3), requestVersion: 1,
  parcels: [{ parcelId: id(7), assignmentId: id(5), assignmentVersion: 1 },
    { parcelId: id(6), assignmentId: id(8), assignmentVersion: 2 }] };
const list = { items: [item], nextAfter: null };
const proof = { confirmationId: id(9), confirmedAt: '2026-12-18T03:20:04.202156Z' };
const command = { key: id(10), confirmed: true as const };
const active = () => true;
const root = origin + '/api/v1/courier/sites/' + site + '/handbacks';
const confirm = root + '/' + item.requestId + '/confirmation';
function response(body: unknown, status = 200, cache = 'no-store') {
  return { status, headers: { get: (name: string) => name === 'Cache-Control' ? cache : null },
    json: async () => body } as Response;
}

function setup(refresh = false) {
  const fetchImpl = jest.fn<Promise<Response>, [string, RequestInit]>();
  const api = createCourierNativeApiClient({ baseUrl: origin, handbackRouting: true,
    fetchImpl: fetchImpl as unknown as typeof fetch });
  let snapshot: CourierAuthSnapshot = { status: 'AUTHENTICATED', accountId: courier, notice: null,
    subject: { accountId: courier, displayName: 'Courier', securityVersion: 2 }, sites: [station] };
  let publish = (_next: CourierAuthSnapshot) => {};
  const service = new CourierDeliveryAssignmentService(api, {
    getSnapshot: () => snapshot,
    subscribe: listener => { publish = listener; return () => {}; },
    runAuthenticated: async <T,>(call: (token: string) => Promise<T>) => {
      try { return await call('token'); }
      catch (error) { if (refresh) return call('new-token'); throw error; }
    },
  });
  return { service, fetchImpl, change: (next: Partial<CourierAuthSnapshot>) => {
    snapshot = { ...snapshot, ...next }; publish(snapshot);
  }, async select() {
    fetchImpl.mockResolvedValueOnce(response(list));
    return (await service.pendingHandbacks(site)).items[0];
  } };
}

test('disabled by default, no delivery or COD flag implicitly enables handbacks', () => {
  const api = createCourierNativeApiClient({ baseUrl: origin, collectionRouting: true, failureRouting: true });
  expect(api.pendingHandbacks).toBeUndefined();
  expect(api.courierHandback).toBeUndefined();
});

test('exact server selection and no-store on an independent handback permission', async () => {
  const { service, fetchImpl, select } = setup();
  const row = await select();
  expect(Object.isFrozen(row.parcels[0])).toBe(true);
  expect(fetchImpl.mock.calls[0][0]).toBe(root + '/pending');
  expect(fetchImpl.mock.calls[0][1].body).toBe('{"after":null}');
  fetchImpl.mockResolvedValueOnce(response(proof));
  await expect(service.confirmHandback(row, command, active)).resolves.toEqual(proof);
  expect(fetchImpl.mock.calls[1][0]).toBe(confirm);
  expect(fetchImpl.mock.calls[1][1]).toMatchObject({ method: 'POST', credentials: 'omit', redirect: 'error',
    headers: { 'If-Match': '"1"', 'Idempotency-Key': command.key, 'Cache-Control': 'no-store' },
    body: JSON.stringify({ stationVersion: 4, parcels: item.parcels, confirmed: true }) });
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 409 });
  expect(service.unresolvedHandbacks(site)).toEqual([]);
  expect(fetchImpl).toHaveBeenCalledTimes(2);
});

test('refresh re-enters only the original receipt path and never posts twice', async () => {
  const { service, fetchImpl, select } = setup(true);
  const row = await select();
  fetchImpl.mockResolvedValueOnce(response({}, 401)).mockResolvedValueOnce(response(proof));
  await expect(service.confirmHandback(row, command, active)).resolves.toEqual(proof);
  expect(fetchImpl.mock.calls.map(c => c[0])).toEqual([root + '/pending', confirm, confirm + '/receipt']);
  expect(fetchImpl.mock.calls[2][1].body).toEqual(fetchImpl.mock.calls[1][1].body);
  expect(fetchImpl.mock.calls[2][1].headers).toMatchObject({ Authorization: 'Bearer new-token', 'Idempotency-Key': command.key });
});

test('when the pending row disappears, a 404 never clears or retries an unknown confirmation', async () => {
  const { service, fetchImpl, select } = setup();
  const row = await select();
  fetchImpl.mockRejectedValueOnce(new Error('lost'));
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 503 });
  fetchImpl.mockResolvedValueOnce(response({ items: [], nextAfter: null }));
  expect((await service.pendingHandbacks(site)).items).toEqual([]);
  const [saved] = service.unresolvedHandbacks(site);
  expect(saved).toBe(row);
  fetchImpl.mockResolvedValueOnce(response({}, 404));
  await expect(service.confirmHandback(saved, 'receipt', active)).rejects.toMatchObject({ status: 404 });
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 409 });
  fetchImpl.mockResolvedValueOnce(response(proof));
  await expect(service.confirmHandback(saved, 'receipt', active)).resolves.toEqual(proof);
  expect(fetchImpl.mock.calls.filter(c => c[0] === confirm)).toHaveLength(1);
});

test('simultaneous clicks, hand-built selection and revoked station cannot authorize a command', async () => {
  const { service, fetchImpl, select, change } = setup();
  const row = await select();
  await expect(service.confirmHandback({ ...row }, command, active)).rejects.toMatchObject({ status: 409 });
  fetchImpl.mockResolvedValueOnce(response(proof));
  const first = service.confirmHandback(row, command, active);
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 409 });
  await first;
  change({ sites: [] });
  await expect(service.pendingHandbacks(site)).rejects.toMatchObject({ status: 403 });
  change({ sites: [station] });
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 409 });
  expect(fetchImpl).toHaveBeenCalledTimes(2);
});

test('a change of account during a write drops the late receipt and session memory', async () => {
  const { service, fetchImpl, select, change } = setup();
  const row = await select();
  fetchImpl.mockImplementationOnce(async () => {
    change({ accountId: id(55), subject: { accountId: id(55), displayName: 'B', securityVersion: 1 } });
    return response(proof);
  });
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 401 });
  expect(service.unresolvedHandbacks(site)).toEqual([]);
  expect(fetchImpl).toHaveBeenCalledTimes(2);
});

test('rejects stale versions, hidden cursors, repeated parcels and unexpected evidence fields', () => {
  for (const invalid of [{ ...item, stationId: id(11) }, { ...item, stationVersion: 2 }, { ...item, address: 'private' },
    { ...item, parcels: [] }, { ...item, parcels: [item.parcels[0], item.parcels[0]] },
    { ...item, parcels: [{ ...item.parcels[0], assignmentVersion: Number.MAX_SAFE_INTEGER + 1 }] }]) {
    expect(() => handbackPage({ items: [invalid], nextAfter: null }, site, 4, null)).toThrow();
  }
  expect(() => handbackPage({ ...list, nextAfter: id(99) }, site, 4, null)).toThrow();
  expect(() => handbackPage(list, site, 4, item.requestId)).toThrow();
});

test('never interprets echoed key, Station receipt or cacheable response as confirmation', async () => {
  const { service, fetchImpl, select } = setup();
  const row = await select();
  for (const [index, reply] of [response({ ...proof, confirmationId: command.key }), response({ ...proof, receiptId: id(22) }),
    response(proof, 200, 'public')].entries()) {
    fetchImpl.mockResolvedValueOnce(reply);
    await expect(service.confirmHandback(row, index ? 'receipt' : command, active)).rejects.toMatchObject({ status: 502 });
  }
  expect(service.unresolvedHandbacks(site)).toEqual([row]);
});
