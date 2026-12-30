import { mockDb } from '../test-support/encryptedSqlite';
import { deliveryReceiptJournal } from '../src/platform/secure-storage/deliveryReceiptJournal';
import React from 'react';
import { AppState } from 'react-native';
import { HomeScreen } from '../src/features/tasks/HomeScreen';
import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { act, render, fireEvent } from '@testing-library/react-native';
import { CourierHandbackPanel } from '../src/features/returns/CourierHandbackPanel';
import { createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import { handbackPage } from '../src/features/returns/courierHandbacks';

jest.mock('expo-crypto', () => ({ randomUUID: () => '00000000-0000-4000-a000-000000000010' }));

const initialAppState = AppState.currentState;
beforeEach(() => { AppState.currentState = 'active'; });
afterEach(() => { AppState.currentState = initialAppState; });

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

function setup(refresh = false, durable = false) {
  const fetchImpl = jest.fn<Promise<Response>, [string, RequestInit]>();
  const api = createCourierNativeApiClient({ baseUrl: origin, handbackRouting: true,
    fetchImpl: async (url, init) => {
      const reply = await fetchImpl(String(url), init!);
      return { ...reply, url: reply.url ?? String(url) };
    } });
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
  }, undefined, durable ? deliveryReceiptJournal : undefined);
  const manager = new CourierAuthSessionManager({ api, tokenStore: {
    getRefreshToken: async () => null, setRefreshToken: async () => {}, clearRefreshToken: async () => {},
  } });
  return { service, fetchImpl, manager, subject: snapshot.subject, change: (next: Partial<CourierAuthSnapshot>) => {
    snapshot = { ...snapshot, ...next }; publish(snapshot);
  }, async select() {
    fetchImpl.mockResolvedValueOnce(response(list));
    return (await service.pendingHandbacks(site)).items[0];
  } };
}

afterAll(() => mockDb.close());
test('guards inbox, journal and confirmation by current handback authority at the original station', async () => {
  const f = setup();
  const allowed = { ...station, permissions: ['DELIVERY_HANDBACK_CONFIRM'] };
  f.change({ sites: [allowed] });
  const row = await f.select();
  f.change({ sites: [{ ...station, permissions: ['DELIVERY_FAILURE_CONFIRM'] }, { ...allowed, id: id(88) }] });
  await expect(f.service.pendingHandbacks(site)).rejects.toMatchObject({ status: 403 });
  expect(() => f.service.unresolvedHandbacks(site)).toThrow();
  await expect(f.service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 403 });
  expect(f.fetchImpl).toHaveBeenCalledTimes(1);
});
test('recovers a lost confirmation after restart even when it left the live inbox', async () => {
  const original = setup(false, true);
  const row = await original.select();
  original.fetchImpl.mockRejectedValueOnce(new Error('lost'));
  await expect(original.service.confirmHandback(row, command, active)).rejects.toThrow();
  original.service.dispose();
  const next = setup(false, true);
  next.fetchImpl.mockResolvedValueOnce(response({ items: [], nextAfter: null })).mockResolvedValueOnce(response(proof));
  await next.service.pendingHandbacks(site);
  const [saved] = next.service.unresolvedHandbacks(site);
  await expect(next.service.confirmHandback(saved, command, active)).rejects.toThrow();
  await expect(next.service.confirmHandback(saved, 'receipt', active)).resolves.toEqual(proof);
  expect(next.fetchImpl.mock.calls[1]).toEqual([confirm + '/receipt', original.fetchImpl.mock.calls[1][1]]);
  expect(await deliveryReceiptJournal({ origin, siteId: site, courierId: courier }, rows => rows.length, true)).toBe(0);
});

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

test('two handback requests may share an assignment but must not share a parcel', () => {
  const other = { ...item, requestId: id(11), parcels: [{ ...item.parcels[0], parcelId: id(12) }] };
  const page = { items: [item, other], nextAfter: null };
  expect(handbackPage(page, site, 4, null)).toEqual(page);
  const conflict = { ...other, parcels: [{ ...item.parcels[1], assignmentId: id(13), assignmentVersion: 3 }] };
  expect(() => handbackPage({ ...page, items: [item, conflict] }, site, 4, null)).toThrow('INVALID_HANDBACK');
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

test('shows both parcels before confirmation and distinguishes Courier confirmation from Station receipt', async () => {
  const { service, fetchImpl, change } = setup();
  fetchImpl.mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response(proof));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  for (const parcel of item.parcels) expect(view.getByText(parcel.parcelId)).toBeTruthy();
  expect(fetchImpl).toHaveBeenCalledTimes(1);
  await fireEvent.press(view.getByText('Xác nhận đã bàn giao 2 kiện'));
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeTruthy();
  expect(view.getByText('Yêu cầu ' + item.requestId)).toBeOnTheScreen();
  expect(view.getByText(/Trạm ghi nhận riêng/)).toBeTruthy();
  expect(fetchImpl.mock.calls[1][0]).toBe(confirm);
  await act(() => change({ sites: [] }));
  expect(view.queryByText(new RegExp(item.requestId))).toBeNull();
  expect(view.queryByText(new RegExp(proof.confirmationId))).toBeNull();
});

test.each([false, true])('rechecks the original Courier receipt after removal from the Station inbox (lost=%s)', async lost => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValueOnce(response(list));
  if (lost) fetchImpl.mockRejectedValueOnce(new Error('lost'));
  fetchImpl.mockResolvedValueOnce(response(proof))
    .mockResolvedValueOnce(response({ items: [], nextAfter: null })).mockResolvedValueOnce(response(proof));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  await fireEvent.press(view.getByText('Xác nhận đã bàn giao 2 kiện'));
  if (lost) await fireEvent.press(view.getByText('Tra biên nhận'));
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeOnTheScreen();
  await fireEvent.press(view.getByText('Tải lại danh sách'));
  expect(view.queryByText(/Chưa rõ kết quả|Xác nhận đã bàn giao/)).toBeNull();
  expect(view.queryByText(new RegExp(proof.confirmationId))).toBeNull();
  await fireEvent.press(view.getByText('Đối chiếu lại · ' + item.requestId));
  expect(view.getByText('Đã đối chiếu xác nhận của bạn')).toBeOnTheScreen();
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeOnTheScreen();
  expect(view.getByText(/Trạm ghi nhận riêng/)).toBeOnTheScreen();
  const calls = fetchImpl.mock.calls;
  expect(calls.filter(([url]) => url === confirm)).toHaveLength(1);
  const reads = calls.filter(([url]) => url === confirm + '/receipt');
  expect(reads).toHaveLength(lost ? 2 : 1);
  for (const [, request] of reads) {
    expect(request.body).toBe(calls[1][1].body);
    expect(request.headers).toEqual(calls[1][1].headers);
  }
});

test.each([{ ...proof, confirmationId: id(99) }, { ...proof, confirmedAt: '2026-12-18T03:20:04.202157Z' }])(
  'never replaces a known handback confirmation with a different id or instant %#', async altered => {
    const { service, fetchImpl, select } = setup();
    const row = await select();
    fetchImpl.mockResolvedValueOnce(response(proof)).mockResolvedValueOnce(response(altered))
      .mockResolvedValueOnce(response({}, 404)).mockResolvedValueOnce(response(proof));
    await service.confirmHandback(row, command, active);
    await expect(service.confirmHandback(row, 'receipt', active)).rejects.toMatchObject({ status: 502 });
    await expect(service.confirmHandback(row, 'receipt', active)).rejects.toMatchObject({ status: 404 });
    expect(service.unresolvedHandbacks(site)).toEqual([]);
    await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 409 });
    await expect(service.confirmHandback(row, 'receipt', active)).resolves.toEqual(proof);
    expect(fetchImpl.mock.calls.slice(2).map(([url]) => url)).toEqual(Array(3).fill(confirm + '/receipt'));
  });

test('a missing readback and a stale pending page cannot reopen a confirmed request', async () => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response(proof))
    .mockResolvedValueOnce(response({}, 404)).mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response(proof));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  await fireEvent.press(view.getByText('Xác nhận đã bàn giao 2 kiện'));
  await fireEvent.press(view.getByText('Đối chiếu lại xác nhận'));
  expect(view.getByText(/Chưa đối chiếu được xác nhận gốc/)).toBeOnTheScreen();
  expect(view.queryByText(new RegExp(proof.confirmationId))).toBeNull();
  await fireEvent.press(view.getByText('Tải lại danh sách'));
  expect(view.queryByText('2 kiện · ' + item.requestId)).toBeNull();
  await fireEvent.press(view.getByText('Đối chiếu lại · ' + item.requestId));
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeOnTheScreen();
  expect(fetchImpl.mock.calls.filter(([url]) => url === confirm)).toHaveLength(1);
});

test('receipt-only handback reread hides denied evidence and cannot cross restored Station access', async () => {
  const { service, fetchImpl, change } = setup();
  fetchImpl.mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response(proof))
    .mockResolvedValueOnce(response({}, 403)).mockResolvedValueOnce(response({ items: [], nextAfter: null }));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  await fireEvent.press(view.getByText('Xác nhận đã bàn giao 2 kiện'));
  const check = view.getByRole('button', { name: 'Đối chiếu lại xác nhận' }).props.onClick;
  await act(async () => { check(); check(); });
  expect(view.getByText(/không còn quyền/)).toBeOnTheScreen();
  expect(view.queryByText(new RegExp(proof.confirmationId))).toBeNull();
  expect(view.queryByText(new RegExp(item.requestId))).toBeNull();
  await act(() => { change({ sites: [] }); change({ sites: [station] }); });
  await act(async () => { check(); });
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(view.queryByText(/Đối chiếu lại/)).toBeNull();
  expect(fetchImpl.mock.calls.map(([url]) => url)).toEqual([root + '/pending', confirm, confirm + '/receipt', root + '/pending']);
});

test('unknown remains receipt-only across a reload, including an empty server list', async () => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValueOnce(response(list)).mockRejectedValueOnce(new Error('lost'))
    .mockResolvedValueOnce(response({ items: [], nextAfter: null })).mockResolvedValueOnce(response(proof));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  await fireEvent.press(view.getByText('Xác nhận đã bàn giao 2 kiện'));
  expect(view.getByText('Tra biên nhận')).toBeTruthy();
  await fireEvent.press(view.getByText('Tải lại danh sách'));
  expect(view.queryByText('Xác nhận đã bàn giao 2 kiện')).toBeNull();
  await fireEvent.press(view.getByText('Tra biên nhận · ' + item.requestId));
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeTruthy();
  expect(fetchImpl.mock.calls.map(c => c[0])).toEqual([root + '/pending', confirm, root + '/pending', confirm + '/receipt']);
});

test('a failed inbox reload leaves only the original receipt available for an unknown confirmation', async () => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValueOnce(response(list)).mockRejectedValueOnce(new TypeError('lost'))
    .mockResolvedValueOnce(response({}, 503)).mockResolvedValueOnce(response(proof));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  await fireEvent.press(view.getByText('Xác nhận đã bàn giao 2 kiện'));
  await fireEvent.press(view.getByText('Tải lại danh sách'));
  expect(view.queryByText('Xác nhận đã bàn giao 2 kiện')).toBeNull();
  expect(view.queryByText(new RegExp(item.requestId))).toBeNull();
  expect(view.queryByText(item.parcels[0].parcelId)).toBeNull();
  expect(fetchImpl).toHaveBeenCalledTimes(3);
  await fireEvent.press(view.getByText('Tra biên nhận'));
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeOnTheScreen();
  expect(fetchImpl.mock.calls.map(([url]) => url)).toEqual([root + '/pending', confirm, root + '/pending', confirm + '/receipt']);
  expect(fetchImpl.mock.calls[3][1]).toEqual(fetchImpl.mock.calls[1][1]);
});

test('an unavailable inbox never chooses between two unresolved requests', async () => {
  const { service, fetchImpl } = setup();
  const other = { ...item, requestId: id(11), parcels: [{ ...item.parcels[0], parcelId: id(12) }] };
  fetchImpl.mockResolvedValueOnce(response({ items: [item, other], nextAfter: null }));
  const { items } = await service.pendingHandbacks(site);
  for (const [n, row] of items.entries()) {
    fetchImpl.mockRejectedValueOnce(new TypeError('lost'));
    await expect(service.confirmHandback(row, { ...command, key: id(20 + n) }, active)).rejects.toMatchObject({ status: 503 });
  }
  fetchImpl.mockResolvedValueOnce(response({}, 503));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(view.queryByText(/Tra biên nhận/)).toBeNull();
  expect(service.unresolvedHandbacks(site)).toEqual(items);
  fetchImpl.mockResolvedValueOnce(response({ items: [], nextAfter: null }))
    .mockResolvedValueOnce(response({}, 404)).mockResolvedValueOnce(response({}, 503))
    .mockResolvedValueOnce(response(proof));
  await fireEvent.press(view.getByText('Tải lại danh sách'));
  await fireEvent.press(view.getByText('Tra biên nhận · ' + other.requestId));
  await fireEvent.press(view.getByText('Tải lại danh sách'));
  expect(view.queryByText(new RegExp(other.requestId))).toBeNull();
  await fireEvent.press(view.getByText('Tra biên nhận'));
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeOnTheScreen();
  expect(view.getByText('Yêu cầu ' + other.requestId)).toBeOnTheScreen();
  expect(view.queryByText(new RegExp(item.requestId))).toBeNull();
  const lookups = fetchImpl.mock.calls.filter(([url]) => url.endsWith('/receipt'));
  expect(lookups).toHaveLength(2);
  for (const [url, init] of lookups) {
    expect(url).toBe(root + '/' + other.requestId + '/confirmation/receipt');
    expect(init).toEqual(fetchImpl.mock.calls[2][1]);
  }
  expect(service.unresolvedHandbacks(site)).toEqual([items[0]]);
});

test('rechecks scope after an unavailable inbox and removes receipt access on revocation', async () => {
  const { service, fetchImpl, select, change } = setup();
  const row = await select();
  fetchImpl.mockRejectedValueOnce(new TypeError('lost')).mockRejectedValueOnce(new TypeError('offline'));
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 503 });
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(view.getByText('Tra biên nhận')).toBeOnTheScreen();
  await act(() => change({ sites: [] }));
  expect(view.queryByText('Tra biên nhận')).toBeNull();
  await act(() => change({ sites: [station] }));
  expect(service.unresolvedHandbacks(site)).toEqual([]);
  expect(fetchImpl).toHaveBeenCalledTimes(3);
});

test('a prior receipt button cannot cross a later Station selection', async () => {
  const { service, fetchImpl, select } = setup();
  const row = await select();
  fetchImpl.mockRejectedValueOnce(new TypeError('lost'));
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 503 });
  fetchImpl.mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response({}, 403));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  const stale = view.getByRole('button', { name: 'Tra biên nhận · ' + item.requestId }).props.onClick;
  await fireEvent.press(view.getByText('Chọn trạm khác'));
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(view.getByText(/không còn quyền/)).toBeOnTheScreen();
  expect(view.queryByText(/Tra biên nhận/)).toBeNull();
  await act(async () => { stale(); });
  expect(fetchImpl).toHaveBeenCalledTimes(4);
  expect(view.getByText(/không còn quyền/)).toBeOnTheScreen();
});

test('never consumes pending, confirmation or receipt data without the exact response URL', async () => {
  const { service, fetchImpl, select } = setup();
  const missing = (body: unknown) => ({ ...response(body), url: '' });
  fetchImpl.mockResolvedValueOnce(missing(list));
  await expect(service.pendingHandbacks(site)).rejects.toMatchObject({ status: 502 });
  const row = await select();
  fetchImpl.mockResolvedValueOnce(missing(proof)).mockResolvedValueOnce(missing(proof))
    .mockResolvedValueOnce({ ...response(proof), url: confirm }).mockResolvedValueOnce(response(proof));
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 502 });
  for (let i = 0; i < 2; i++)
    await expect(service.confirmHandback(row, 'receipt', active)).rejects.toMatchObject({ status: 502 });
  expect(service.unresolvedHandbacks(site)).toEqual([row]);
  await expect(service.confirmHandback(row, 'receipt', active)).resolves.toEqual(proof);
  expect(fetchImpl.mock.calls.filter(([url]) => url === confirm)).toHaveLength(1);
});

test('denial hides the request and prevents the review action', async () => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response({}, 403));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  await fireEvent.press(view.getByText('Xác nhận đã bàn giao 2 kiện'));
  expect(view.getByText(/không còn quyền/)).toBeTruthy();
  expect(view.queryByText(item.parcels[0].parcelId)).toBeNull();
  expect(view.queryByText('Tra biên nhận')).toBeNull();
});

test('a late response after leaving the view can still be reconciled without another write', async () => {
  const { service, fetchImpl, select } = setup();
  const row = await select();
  let visible = true;
  fetchImpl.mockImplementationOnce(async () => { visible = false; return response(proof); });
  await service.confirmHandback(row, command, () => visible);
  expect(service.unresolvedHandbacks(site)).toEqual([row]);
  fetchImpl.mockResolvedValueOnce(response(proof));
  await expect(service.confirmHandback(row, 'receipt', active)).resolves.toEqual(proof);
  expect(fetchImpl.mock.calls[2][0]).toBe(confirm + '/receipt');
});

test('Home opens the dedicated return tab and retirement removes the visible parcel set', async () => {
  const { service, fetchImpl, change, manager, subject } = setup();
  fetchImpl.mockResolvedValueOnce(response({ items: [], nextAfter: null })).mockResolvedValueOnce(response(list));
  const view = await render(<HomeScreen subject={subject} sites={[station]} sessionManager={manager} deliveryAssignments={service} />);
  await fireEvent.press(view.getByRole('tab', { name: 'Trả về trạm' }));
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  expect(view.getByText(item.parcels[0].parcelId)).toBeTruthy();
  await act(() => change({ sites: [] }));
  expect(view.queryByText(item.parcels[0].parcelId)).toBeNull();
  expect(view.queryByText('Xác nhận đã bàn giao 2 kiện')).toBeNull();
});

test('unconfirmed draft is retired on background and cannot be submitted on resume', async () => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValueOnce(response(list));
  const events = jest.mocked(AppState.addEventListener);
  events.mockClear();
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  const lifecycle = events.mock.calls.find(([event]) => event === 'change')![1];
  const press = view.getByRole('button', { name: 'Xác nhận đã bàn giao 2 kiện' }).props.onClick;
  await act(() => { lifecycle('background'); lifecycle('active'); press(); });
  expect(view.queryByText('Xác nhận đã bàn giao 2 kiện')).toBeNull();
  expect(view.queryByText(item.parcels[0].parcelId)).toBeNull();
  expect(fetchImpl).toHaveBeenCalledTimes(1);
});

test('a late list reload or Station switch cannot displace a Courier confirmation', async () => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response(proof))
    .mockResolvedValueOnce(response(list));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  const reload = view.getByRole('button', { name: 'Tải lại từ đầu' }).props.onClick;
  const switchStation = view.getByRole('button', { name: 'Chọn trạm khác' }).props.onClick;
  await fireEvent.press(view.getByText('2 kiện · ' + item.requestId));
  const press = view.getByRole('button', { name: 'Xác nhận đã bàn giao 2 kiện' }).props.onClick;
  await act(async () => { press(); reload(); switchStation(); });
  expect(fetchImpl.mock.calls.map(([url]) => url)).toEqual([root + '/pending', confirm]);
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeOnTheScreen();
});

test('an obscured Station selector cannot load requests until focus returns and the Courier chooses again', async () => {
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValue(response(list));
  const events = jest.mocked(AppState.addEventListener);
  events.mockClear();
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  const event = (type: 'blur' | 'focus' | 'change') => events.mock.calls.find(([name]) => name === type)?.[1];
  const stale = view.getByRole('button', { name: 'Trạm · A' }).props.onClick;
  await act(async () => { event('blur')!('active'); event('change')!('active'); });
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(fetchImpl).not.toHaveBeenCalled();
  await act(async () => { event('focus')?.('active'); stale(); });
  expect(fetchImpl).not.toHaveBeenCalled();
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(fetchImpl).toHaveBeenCalledTimes(1);
  expect(view.getByText('2 kiện · ' + item.requestId)).toBeOnTheScreen();
});

test('a station press queued before losing and regaining authority cannot open the old request list', async () => {
  const { service, fetchImpl, change } = setup();
  fetchImpl.mockResolvedValue(response(list));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  const stale = view.getByRole('button', { name: 'Trạm · A' }).props.onClick;
  await act(async () => { change({ sites: [] }); change({ sites: [station] }); stale(); });
  expect(fetchImpl).not.toHaveBeenCalled();
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(fetchImpl).toHaveBeenCalledTimes(1);
});

test('mounting in the background permits no handback reads', async () => {
  AppState.currentState = 'background';
  const { service, fetchImpl } = setup();
  fetchImpl.mockResolvedValue(response(list));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  expect(fetchImpl).not.toHaveBeenCalled();
});

test('a simultaneous reload cannot replace a pending receipt lookup or a recovered confirmation', async () => {
  const { service, fetchImpl, select } = setup();
  const row = await select();
  fetchImpl.mockRejectedValueOnce(new TypeError('lost'));
  await expect(service.confirmHandback(row, command, active)).rejects.toMatchObject({ status: 503 });
  fetchImpl.mockResolvedValueOnce(response(list)).mockResolvedValueOnce(response(proof))
    .mockResolvedValueOnce(response(list));
  const view = await render(<CourierHandbackPanel sites={[station]} service={service} />);
  await fireEvent.press(view.getByText('Trạm · A'));
  const check = view.getByRole('button', { name: 'Tra biên nhận · ' + item.requestId }).props.onClick;
  const reload = view.getByRole('button', { name: 'Tải lại từ đầu' }).props.onClick;
  await act(async () => { check(); reload(); });
  expect(fetchImpl.mock.calls.slice(3).map(([url]) => url)).toEqual([confirm + '/receipt']);
  expect(view.getByText('Mã xác nhận ' + proof.confirmationId)).toBeOnTheScreen();
});
