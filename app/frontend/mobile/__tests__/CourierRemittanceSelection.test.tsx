import React from 'react';
import { act, fireEvent, render } from '@testing-library/react-native';
import { CourierApiError, createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { CourierAuthSessionManager, type CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import { CourierRemittanceSelectionPanel } from '../src/features/delivery/CourierRemittanceSelectionPanel';

const id = (n: number) => '00000000-0000-4000-8000-' + String(n).padStart(12, '0');
const station = { id: id(1), type: 'STATION' as const, version: 1, name: 'Trạm Bắc', code: 'ST1' };
const actor = id(2);
const revision = { shiftId: id(3), shiftVersion: 2, shiftAssignmentId: id(4), shiftAssignmentVersion: 1 };
const shift = { ...revision, startsAt: '2026-12-17T03:00:00Z', endsAt: '2026-12-17T08:00:00Z' };
const first = { shifts: [shift], collectionIds: [], next: null };
const start = { shift: null, after: null };
const origin = 'https://courier.example.invalid';
const url = origin + '/api/v1/courier/sites/' + station.id + '/remittances/selection';
const ok = (value: unknown, status = 200, cache = 'no-store') => ({
  url, status, headers: { get: (name: string) => name === 'Cache-Control' ? cache : null },
  json: jest.fn(async () => value),
});
const api = (fetchImpl: jest.Mock) => createCourierNativeApiClient({ baseUrl: origin, fetchImpl, remittanceSelection: true });

function fixture(fetch: jest.Mock) {
  let token = 'native';
  let revision = Symbol();
  const snapshot: CourierAuthSnapshot = { status: 'AUTHENTICATED', accountId: actor, notice: null,
    sites: [station], subject: { accountId: actor, displayName: 'Courier', securityVersion: 1 } };
  const service = new CourierDeliveryAssignmentService(api(fetch), {
    getSnapshot: () => snapshot, getCredentialRevision: () => revision, subscribe: () => () => {},
    runAuthenticated: <T,>(request: (token: string) => Promise<T>) => request(token),
  });
  return { service, change: () => { token = 'new'; revision = Symbol(); }, snapshot };
}

it('rejects a shift list without a response URL before disclosing any selection', async () => {
  const unbound = { ...ok(first), url: '' };
  const fetch = jest.fn().mockResolvedValueOnce(unbound);
  await expect(api(fetch).remittanceSelection!('native', station.id, start)).rejects.toMatchObject({ status: 502 });
  expect(unbound.json).not.toHaveBeenCalled();
});

it('keeps selection off by default and sends only the approved query fields', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }));
  expect(createCourierNativeApiClient({ baseUrl: origin, fetchImpl: fetch }).remittanceSelection).toBeUndefined();
  const read = api(fetch).remittanceSelection!;
  await read('native', station.id, start);
  await read('native', station.id, { shift, after: id(6) });
  expect(fetch.mock.calls.map(([u, init]) => [u, JSON.parse(init.body)])).toEqual([[url, start], [url, { shift: revision, after: id(6) }]]);
  for (const [, init] of fetch.mock.calls) {
    expect(init).toMatchObject({ method: 'POST', credentials: 'omit', redirect: 'error' });
    expect(init.headers).toEqual({ Accept: 'application/json', 'Content-Type': 'application/json',
      'Cache-Control': 'no-store', Authorization: 'Bearer native' });
  }
});

it.each([
  { ...first, collectionIds: [id(6)] }, { ...first, next: id(7) }, { ...first, shifts: [shift, shift] },
  { ...first, shifts: [{ ...shift, startsAt: shift.endsAt }] }, { ...first, shifts: [{ ...shift, cashier: id(5) }] },
  { ...first, shifts: Array.from({ length: 26 }, (_, i) => ({ ...shift, shiftId: id(10 + i) })) },
  { ...first, next: shift.shiftId }, { ...first, next: undefined }, { ...first, amount: 2 },
])('rejects invalid or overbroad shift page %#', async page => {
  const read = api(jest.fn().mockResolvedValue(ok(page))).remittanceSelection!;
  await expect(read('native', station.id, start)).rejects.toMatchObject({ status: 502 });
});

it.each([
  { ...first, shifts: [] }, { ...first, shifts: [{ ...shift, shiftVersion: 3 }] },
  { ...first, shifts: [{ ...shift, shiftAssignmentId: id(8) }] },
  { ...first, collectionIds: [id(8), id(8)] }, { ...first, collectionIds: [id(7)] },
  { ...first, collectionIds: Array.from({ length: 26 }, (_, i) => id(100 + i)) },
])('rejects changed shift, repeated cursor and invalid items %#', async page => {
  const read = api(jest.fn().mockResolvedValue(ok(page))).remittanceSelection!;
  await expect(read('native', station.id, { shift, after: id(7) })).rejects.toMatchObject({ status: 502 });
});

it.each([
  { scope: 'shift', after: null, ids: [id(9), id(8)] },
  { scope: 'shift', after: id(7), ids: [id(6)] },
  { scope: 'collection', after: null, ids: [id(9), id(8)] },
  { scope: 'collection', after: id(7), ids: [id(6), id(8)] },
])('rejects a backward $scope sequence even without a repeated ID %#', async ({ scope, after, ids }) => {
  const shifts = scope === 'shift';
  const page = shifts ? { ...first, shifts: ids.map(shiftId => ({ ...shift, shiftId })) }
    : { ...first, collectionIds: ids };
  const read = api(jest.fn().mockResolvedValue(ok(page))).remittanceSelection!;
  await expect(read('native', station.id, { shift: shifts ? null : shift, after }))
    .rejects.toMatchObject({ status: 502 });
});

it('accepts Finance UUID order across the high bit and an empty remainder', async () => {
  const after = '7fffffff-ffff-4fff-8fff-ffffffffffff';
  const nextId = '80000000-0000-4000-8000-000000000000';
  const read = api(jest.fn().mockResolvedValueOnce(ok({ ...first, collectionIds: [nextId] }))
    .mockResolvedValueOnce(ok(first))).remittanceSelection!;
  await expect(read('native', station.id, { shift, after })).resolves.toMatchObject({ collectionIds: [nextId] });
  await expect(read('native', station.id, { shift, after: nextId })).resolves.toMatchObject({ collectionIds: [] });
});

it('denies a different Station, changed session and resuming a failed selection', async () => {
  const fetch = jest.fn().mockResolvedValue(ok(first));
  const { service, change } = fixture(fetch);
  await expect(service.remittancePages(actor, id(9))(start, () => true)).rejects.toMatchObject({ status: 403 });
  const read = service.remittancePages(actor, station.id);
  await read(start, () => true);
  change();
  await expect(read({ shift, after: null }, () => true)).rejects.toMatchObject({ status: 403 });
  await expect(read(start, () => true)).rejects.toMatchObject({ status: 403 });
  expect(fetch).toHaveBeenCalledTimes(1);
});

it('drops a late response when the user leaves the station', async () => {
  let resolve!: (value: unknown) => void;
  const fetch = jest.fn().mockImplementation(() => new Promise(done => { resolve = done; }));
  const { service } = fixture(fetch);
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  await fireEvent.press(ui.getByText('Chọn lại trạm'));
  await act(async () => { resolve(ok(first)); });
  expect(ui.queryByText(/Chọn ca đang mở/)).toBeNull();
  expect(ui.getByText('Trạm Bắc · ST1')).toBeTruthy();
});

it('keeps the selected shift identifiable across pages when two shifts share the same hours', async () => {
  const other = { ...shift, shiftId: id(5), shiftAssignmentId: id(6) };
  const shifts = { ...first, shifts: [shift, other] };
  const page = Array.from({ length: 25 }, (_, i) => id(10 + i));
  const fetch = jest.fn().mockResolvedValueOnce(ok(shifts))
    .mockResolvedValueOnce(ok({ shifts: [other], collectionIds: page, next: id(34) }))
    .mockResolvedValueOnce(ok({ shifts: [other], collectionIds: [id(35)], next: null }))
    .mockResolvedValueOnce(ok(shifts))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: [id(10)] }));
  const { service } = fixture(fetch);
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  await fireEvent.press(await ui.findByText(new RegExp(other.shiftId)));
  expect(await ui.findByText('Mã ca ' + other.shiftId)).toBeOnTheScreen();
  expect(ui.queryByText(new RegExp(shift.shiftId))).toBeNull();
  await fireEvent.press(ui.getByLabelText('Mã khoản ' + id(10)));
  await fireEvent.press(ui.getByText('Xem thêm khoản'));
  await fireEvent.press(await ui.findByLabelText('Mã khoản ' + id(35)));
  expect(ui.getByText('Mã ca ' + other.shiftId)).toBeOnTheScreen();
  await fireEvent.press(ui.getByText('Xem khoản đã chọn'));
  expect(ui.getAllByRole('checkbox')).toHaveLength(2);
  expect(ui.queryByLabelText('Mã khoản ' + id(11))).toBeNull();
  await fireEvent.press(ui.getByLabelText('Mã khoản ' + id(35)));
  expect(ui.getAllByRole('checkbox')).toHaveLength(1);
  await fireEvent.press(ui.getByText('Trở lại danh sách khoản thu'));
  expect(ui.getAllByRole('checkbox')).toHaveLength(26);
  expect(fetch).toHaveBeenCalledTimes(3);
  await fireEvent.press(ui.getByText('Chọn lại ca'));
  await fireEvent.press(await ui.findByText(new RegExp(shift.shiftId)));
  expect(await ui.findByText('Mã ca ' + shift.shiftId)).toBeOnTheScreen();
  expect(ui.queryByText(new RegExp(other.shiftId))).toBeNull();
  expect(ui.getByText('Đã chọn 0 khoản')).toBeOnTheScreen();
  expect(ui.getByLabelText('Mã khoản ' + id(10))).not.toBeChecked();
  await fireEvent.press(ui.getByLabelText('Mã khoản ' + id(10)));
  await fireEvent.press(ui.getByText('Xem khoản đã chọn'));
  await fireEvent.press(ui.getByLabelText('Mã khoản ' + id(10)));
  expect(ui.queryByText('Trở lại danh sách khoản thu')).toBeNull();
  expect(ui.getByLabelText('Mã khoản ' + id(10))).not.toBeChecked();
  expect(fetch.mock.calls.map(([u, init]) => [u, JSON.parse(init.body).shift?.shiftId])).toEqual([
    [url, undefined], [url, other.shiftId], [url, other.shiftId], [url, undefined], [url, shift.shiftId],
  ]);
});

it('requires explicit choices, paginates and removes prior choices on revocation', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: Array.from({ length: 25 }, (_, i) => id(6 + i)), next: id(30) }))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: Array.from({ length: 25 }, (_, i) => id(31 + i)), next: id(55) }))
    .mockResolvedValueOnce(ok(null, 403));
  const { service } = fixture(fetch);
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  expect(fetch).not.toHaveBeenCalled();
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  await fireEvent.press(await ui.findByText(new RegExp(shift.shiftId)));
  expect(await ui.findByText('Đã chọn 0 khoản')).toBeTruthy();
  await fireEvent.press(ui.getByLabelText('Mã khoản ' + id(6)));
  await fireEvent.press(ui.getByText('Xem thêm khoản'));
  expect(await ui.findByLabelText('Mã khoản ' + id(31))).toBeTruthy();
  expect(ui.getByText('Đã chọn 1 khoản')).toBeTruthy();
  await fireEvent.press(ui.getByText('Xem thêm khoản'));
  expect(await ui.findByText(/không còn quyền/)).toBeTruthy();
  expect(ui.queryByLabelText('Mã khoản ' + id(6))).toBeNull();
  expect(fetch.mock.calls.map(([, init]) => JSON.parse(init.body).after)).toEqual([null, null, id(30), id(55)]);
});

it('keeps a failed read local and does not leak items when the reply is cacheable', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first, 200, 'private')).mockResolvedValueOnce(ok(first, 409));
  await expect(api(fetch).remittanceSelection!('native', station.id, start)).rejects.toMatchObject({ status: 502 });
  await expect(api(fetch).remittanceSelection!('native', station.id, start)).rejects.toMatchObject({ status: 409 });
});

it('does not expose any collection when there is no open shift and hides Hubs', async () => {
  const fetch = jest.fn().mockResolvedValue(ok({ ...first, shifts: [] }));
  const { service } = fixture(fetch);
  const hub = { ...station, id: id(65), name: 'Điểm trung chuyển', type: 'HUB' as const };
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station, hub]} service={service} />);
  expect(ui.queryByText(/Điểm trung chuyển/)).toBeNull();
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  expect(await ui.findByText('Trạm chưa có ca đang mở.')).toBeTruthy();
  expect(fetch).toHaveBeenCalledTimes(1);
});

it('drops the complete listing on an overlapping page instead of selecting an item twice', async () => {
  const ids = Array.from({ length: 25 }, (_, i) => id(i + 5));
  const fetch = jest.fn().mockResolvedValueOnce(ok(first))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: ids, next: ids[24] }))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: [ids[0]] }));
  const { service } = fixture(fetch);
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  await fireEvent.press(await ui.findByText(new RegExp(shift.shiftId)));
  await fireEvent.press(await ui.findByText('Xem thêm khoản'));
  expect(await ui.findByText(/Không thể xác minh danh sách/)).toBeTruthy();
  expect(ui.queryByLabelText('Mã khoản ' + ids[0])).toBeNull();
});

async function signedIn(fetch: jest.Mock, revoked = false) {
  const credentials = { accountId: actor, accessToken: 'first', refreshToken: 'initial',
    expiresAt: shift.startsAt, absoluteExpiresAt: shift.endsAt };
  const client = { ...api(fetch),
    login: async () => credentials,
    refresh: async () => {
      if (revoked) throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
      return { ...credentials, accessToken: 'second', refreshToken: 'rotated' };
    },
    getMe: async () => ({ accountId: actor, securityVersion: 1, displayName: 'Courier' }),
    getSites: async () => ({ items: [station] }),
  };
  const session = new CourierAuthSessionManager({ api: client, tokenStore: {
    origin, getRefreshToken: async () => credentials.refreshToken,
    setRefreshToken: async () => {}, clearRefreshToken: async () => {},
  } });
  await session.login('courier@example.invalid', 'test');
  return { session, service: new CourierDeliveryAssignmentService(client, session) };
}

it.each([true, false])('never forwards a cursor after a 401, revoked=%s', async revoked => {
  const ids = Array.from({ length: 25 }, (_, i) => id(10 + i));
  const fetch = jest.fn().mockResolvedValueOnce(ok(first))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: ids, next: ids[24] }))
    .mockResolvedValueOnce(ok(null, 401));
  const { service, session } = await signedIn(fetch, revoked);
  const read = service.remittancePages(actor, station.id);
  await read(start, () => true);
  const { next } = await read({ shift, after: null }, () => true);
  await expect(read({ shift, after: next }, () => true)).rejects.toMatchObject({
    // Clearing the revoked credential invalidates the original in-flight operation.
    code: revoked ? 'SESSION_CHANGED' : 'REMITTANCE_CONTEXT_CHANGED',
  });
  expect(fetch).toHaveBeenCalledTimes(3);
  expect(session.getSnapshot().status).toBe(revoked ? 'UNAUTHENTICATED' : 'AUTHENTICATED');
  if (revoked) {
    expect(session.getAccessToken()).toBeNull();
    expect(session.getSnapshot().sites).toEqual([]);
  }
});

it('discards a page that returns after another operation rotated credentials for the same Courier', async () => {
  let finish!: (value: unknown) => void;
  const fetch = jest.fn().mockImplementation(() => new Promise(done => { finish = done; }));
  const { session, service } = await signedIn(fetch);
  const read = service.remittancePages(actor, station.id);
  const result = read(start, () => true);
  await session.refresh();
  finish(ok(first));
  await expect(result).rejects.toMatchObject({ code: 'REMITTANCE_CONTEXT_CHANGED' });
  await expect(read(start, () => true)).rejects.toMatchObject({ code: 'REMITTANCE_CONTEXT_CHANGED' });
  expect(fetch).toHaveBeenCalledTimes(1);
  expect(session.getSnapshot().status).toBe('AUTHENTICATED');
});

it('clears visible selections on rotation even when account, permissions and Station are unchanged', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
    .mockResolvedValueOnce(ok(first));
  const { session, service } = await signedIn(fetch);
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  await fireEvent.press(await ui.findByText(new RegExp(shift.shiftId)));
  await fireEvent.press(await ui.findByLabelText('Mã khoản ' + id(7)));
  expect(ui.getByText('Đã chọn 1 khoản')).toBeTruthy();
  await fireEvent.press(ui.getByText('Xem khoản đã chọn'));
  await act(async () => { await session.refresh(); });
  expect(ui.queryByText('Mã ca ' + shift.shiftId)).toBeNull();
  expect(ui.queryByText('Trở lại danh sách khoản thu')).toBeNull();
  expect(ui.queryByLabelText('Mã khoản ' + id(7))).toBeNull();
  expect(fetch).toHaveBeenCalledTimes(2);
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  expect(await ui.findByText(new RegExp(shift.shiftId))).toBeTruthy();
  expect(JSON.parse(fetch.mock.calls[2][1].body)).toEqual(start);
});
