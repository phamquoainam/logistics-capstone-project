import { mockDb, mockKeys } from '../test-support/encryptedSqlite';
import { deliveryReceiptJournal } from '../src/platform/secure-storage/deliveryReceiptJournal';
import React from 'react';
import { AppState } from 'react-native';
import { act, fireEvent, render } from '@testing-library/react-native';
import { CourierApiError, createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { CourierAuthSessionManager, type CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import { CourierRemittanceSelectionPanel } from '../src/features/delivery/CourierRemittanceSelectionPanel';

const initialAppState = AppState.currentState;
beforeEach(() => { AppState.currentState = 'active'; });
afterEach(() => { AppState.currentState = initialAppState; });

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

it('shows both local dates for an overnight shift and keeps its full ID separate and accessible', async () => {
  const overnight = { ...shift, startsAt: '2026-12-17T16:30:00Z', endsAt: '2026-12-17T18:15:00Z' };
  const { service } = fixture(jest.fn().mockResolvedValue(ok({ ...first, shifts: [overnight] })));
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  expect(await ui.findByText(shift.shiftId)).toBeOnTheScreen();
  expect(ui.getByRole('button', { name: /Từ .*23:30.*17\/12\/2026\s+Đến .*01:15.*18\/12\/2026.*Mã ca/ })).toBeOnTheScreen();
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

async function signedIn(fetch: jest.Mock, revoked = false, submission = false, durable = false, sites: CourierAuthSnapshot['sites'] = [station]) {
  const credentials = { accountId: actor, accessToken: 'first', refreshToken: 'initial',
    expiresAt: shift.startsAt, absoluteExpiresAt: shift.endsAt };
  const client = { ...createCourierNativeApiClient({ baseUrl: origin, fetchImpl: fetch,
    remittanceSelection: true, remittanceHistory: submission, remittanceSubmission: submission }),
    login: async () => credentials,
    refresh: async () => {
      if (revoked) throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
      return { ...credentials, accessToken: 'second', refreshToken: 'rotated' };
    },
    getMe: async () => ({ accountId: actor, securityVersion: 1, displayName: 'Courier' }),
    getSites: async () => ({ items: sites }),
  };
  const session = new CourierAuthSessionManager({ api: client, tokenStore: {
    origin, getRefreshToken: async () => credentials.refreshToken,
    setRefreshToken: async () => {}, clearRefreshToken: async () => {},
  } });
  await session.login('courier@example.invalid', 'test');
  return { session, service: new CourierDeliveryAssignmentService(client, session, undefined, durable ? deliveryReceiptJournal : undefined) };
}

jest.mock('expo-crypto', () => ({ randomUUID: () => '00000000-0000-4000-a000-000000000010' }));
const submitUrl = url.slice(0, -'/selection'.length);
const response = (path: string, body: unknown, status = 200) => ({ ...ok(body, status), url: submitUrl + path });
const due = { collectionId: id(7), assignmentVersion: 3, dueVnd: 125000 };
const declaration = { collectionId: id(7), declaredVnd: 120000 };
const reviewed = { ...revision, cashierOpened: true, submitAuthorized: true, items: [due] };
const pending = { requestId: id(11), submittedAt: '2026-12-17T04:00:00Z', lines: [{ ...declaration, count: null }] };
const readReview = () => response('/review', reviewed);
const active = () => true;

const verifiedCount = {
  receiptId: id(20), countedAt: '2026-12-17T04:02:00Z', countedVnd: 125000,
  acceptedVnd: 125000, outstandingVnd: 0, excessVnd: 0, discrepancy: true,
};
const counted = { ...pending, lines: [{ ...declaration, count: verifiedCount }] };

it('never combines remittance rights from different stations', async () => {
  const fetch = jest.fn().mockResolvedValue(ok({ ...first, shifts: [] }));
  const { service, snapshot } = fixture(fetch);
  const read = { ...station, permissions: ['COD_REMITTANCE_READ'] };
  const write = { ...station, id: id(64), code: 'ST2', permissions: ['COD_REMITTANCE_SUBMIT'] };
  const both = { ...station, id: id(65), code: 'ST3', permissions: [...read.permissions, ...write.permissions] };
  snapshot.sites = [read, write, both];
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={snapshot.sites} service={service} />);
  expect(ui.queryByRole('button', { name: /ST1|ST2/ })).toBeNull();
  expect(ui.queryByText(/ST2/)).toBeNull();
  expect(ui.getByText(/ST3/)).toBeOnTheScreen();
  for (const site of [read, write]) {
    await expect(service.remittancePages(actor, site.id)(start, active)).rejects.toMatchObject({ status: 403 });
  }
  expect(fetch).not.toHaveBeenCalled();
});

afterAll(() => mockDb.close());
it('checks encrypted original deposit and cash-holder statements after restart and releases only counted entries', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockRejectedValueOnce(new Error('lost')).mockResolvedValueOnce(response('/receipt', pending))
    .mockRejectedValueOnce(new Error('lost')).mockResolvedValueOnce(response('/receipt', pending))
    .mockResolvedValueOnce(response('/holder/receipt', { holder: 'CASHIER', receiptId: id(15), recordedAt: pending.submittedAt }))
    .mockResolvedValueOnce(response('/receipt', counted));
  const { service } = await signedIn(fetch, false, true, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  await expect(service.submitRemittance(quote, [declaration], id(12), active)).rejects.toThrow();
  service.dispose();
  const readOnly = { ...station, permissions: ['COD_REMITTANCE_READ'] };
  const readFetch = jest.fn().mockResolvedValueOnce(response('/receipt', pending));
  const historyOnly = (await signedIn(readFetch, false, true, true, [readOnly])).service;
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[readOnly]} service={historyOnly} />);
  await fireEvent.press(await ui.findByText('Tra biên nhận lần nộp 1 · ST1'));
  expect(await ui.findByText('Chưa có biên nhận kiểm đếm')).toBeOnTheScreen();
  expect(ui.queryByText(/Thu ngân đang giữ/)).toBeNull();
  expect(ui.getByText('Biên nhận nộp quỹ')).toBeOnTheScreen();
  readFetch.mockResolvedValueOnce(response('/receipt', pending));
  const readHistory = await historyOnly.remittanceReceipt(id(12), active);
  await expect(historyOnly.remittanceHolder(id(12), readHistory, id(7), { holder: 'CASHIER', key: id(13) }, active))
    .rejects.toMatchObject({ status: 403 });
  await expect(historyOnly.reviewRemittance(actor, station.id, shift, [id(7)], active)).rejects.toMatchObject({ status: 403 });
  expect(readFetch).toHaveBeenCalledTimes(2);
  await ui.unmount();
  historyOnly.dispose();
  const restored = (await signedIn(fetch, false, true, true)).service;
  await expect(restored.restoreRemittances(id(29), station.id)).rejects.toThrow();
  await restored.restoreRemittances(actor, station.id);
  expect(restored.remittanceKeys(actor, station.id)).toEqual([id(12)]);
  const history = await restored.remittanceReceipt(id(12), active);
  await expect(restored.remittanceHolder(id(12), history, id(7), { holder: 'CASHIER', key: id(13) }, active)).rejects.toThrow();
  restored.dispose();
  const next = (await signedIn(fetch, false, true, true)).service;
  await next.restoreRemittances(actor, station.id);
  const latest = await next.remittanceReceipt(id(12), active);
  expect(next.hasHolderCommand(id(12), id(7))).toBe(true);
  await expect(next.remittanceHolder(id(12), latest, id(7), 'receipt', active)).resolves.toMatchObject({ holder: 'CASHIER' });
  await next.remittanceReceipt(id(12), active);
  expect(fetch.mock.calls[3]).toEqual([submitUrl + '/receipt', fetch.mock.calls[2][1]]);
  expect(fetch.mock.calls[6]).toEqual([submitUrl + '/holder/receipt', fetch.mock.calls[4][1]]);
  expect(await deliveryReceiptJournal({ origin, courierId: actor, siteId: station.id }, rows => rows.length, true)).toBe(0);
});

describe('Courier correction of a counted remittance', () => {
  const site = { ...station, permissions: ['COD_REMITTANCE_READ', 'COD_REMITTANCE_SUBMIT'] };
  const offer = { caseId: id(53), caseRevision: 1, collectionId: due.collectionId,
    differenceVnd: 5000, step: 'SUBMIT_SHORTAGE' as const };
  const receipt = { item: offer, receiptId: id(54), recordedAt: '2026-12-17T08:30:00Z' };
  const entry = { collectionId: due.collectionId, declaredVnd: due.dueVnd };
  const correctionPath = '/corrections/';
  const discrepancy = (excess: boolean) => ({ ...pending, lines: [{ ...entry, count: {
    ...verifiedCount, countedVnd: excess ? 130000 : 120000, acceptedVnd: excess ? 125000 : 120000,
    outstandingVnd: excess ? 0 : 5000, excessVnd: excess ? 5000 : 0,
  } }] });
  async function prepare(excess = false) {
    const history = discrepancy(excess);
    const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
      .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValueOnce(response('/receipt', history));
    const { service, session } = await signedIn(fetch, false, true, true, [site]);
    const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
    const saved = await service.submitRemittance(quote, [entry], id(12), active);
    fetch.mockClear();
    return { service, history, fetch, saved, session };
  }
  afterEach(() => { mockDb.exec('DROP TABLE IF EXISTS originals'); mockKeys.clear(); });

  it.each([false, true])('requires an assigned preview and an explicit physical confirmation, excess=%s', async excess => {
    const { service, history, fetch } = await prepare(excess);
    const item = { ...offer, step: excess ? 'ACK_EXCESS' : 'SUBMIT_SHORTAGE' };
    fetch.mockResolvedValueOnce(response('/receipt', history)).mockResolvedValueOnce(response(correctionPath + 'preview', item))
      .mockResolvedValueOnce(response(correctionPath + 'confirm', { ...receipt, item }));
    const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[site]} service={service} />);
    await fireEvent.press(await ui.findByText('Tra biên nhận lần nộp 1 · ST1'));
    const confirm = excess ? 'Tôi đã nhận lại tiền dư' : 'Tôi đã nộp bù';
    expect(ui.queryByText(confirm)).toBeNull();
    await fireEvent.press(await ui.findByText('Kiểm tra cách xử lý chênh lệch'));
    const button = await ui.findByText(confirm);
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(JSON.parse(fetch.mock.calls[1][1].body)).toEqual({ collectionId: due.collectionId });
    expect(fetch.mock.calls[1][1].headers['Idempotency-Key']).toBeUndefined();
    await fireEvent.press(button);
    expect(await ui.findByText(new RegExp(receipt.receiptId))).toBeOnTheScreen();
    expect(ui.getByText('Tra biên nhận điều chỉnh')).toBeOnTheScreen();
    expect(ui.queryByText(confirm)).toBeNull();
    expect(fetch.mock.calls[2][0]).toBe(submitUrl + correctionPath + 'confirm');
    expect(JSON.parse(fetch.mock.calls[2][1].body)).toEqual(item);
    expect(fetch.mock.calls[2][1].headers['Idempotency-Key']).toBeTruthy();
    await ui.unmount();
  });

  it('restores the same key after response loss and rejects a changed receipt without another write', async () => {
    const { service, fetch, saved, history } = await prepare();
    fetch.mockResolvedValueOnce(response(correctionPath + 'preview', offer)).mockRejectedValueOnce(new Error('lost'));
    const item = await service.remittanceCorrection(id(12), saved, id(7), 'preview', active);
    if ('receiptId' in item) throw new Error('Expected preview');
    const confirm = () => service.remittanceCorrection(id(12), saved, id(7), { item, key: id(80) }, active);
    await expect(confirm()).rejects.toThrow();
    await expect(confirm()).rejects.toThrow();
    service.dispose();
    const next = (await signedIn(fetch, false, true, true, [site])).service;
    await next.restoreRemittances(actor, station.id);
    fetch.mockResolvedValueOnce(response('/receipt', history))
      .mockResolvedValueOnce(response(correctionPath + 'receipt', { ...receipt, item: { ...offer, caseId: id(86) } }))
      .mockResolvedValueOnce(response(correctionPath + 'receipt', receipt));
    const original = await next.remittanceReceipt(id(12), active);
    const recover = () => next.remittanceCorrection(id(12), original, id(7), 'receipt', active);
    await expect(next.remittanceCorrection(id(12), original, id(7), 'preview', active)).rejects.toThrow();
    await expect(recover()).rejects.toThrow();
    await expect(recover()).resolves.toEqual(receipt);
    expect(fetch.mock.calls.slice(3)).toEqual(Array(2).fill([submitUrl + correctionPath + 'receipt', fetch.mock.calls[1][1]]));
  });

  it('only reads the original correction receipt on a session retry and rejects simultaneous confirmation', async () => {
    const { service, fetch, saved } = await prepare();
    fetch.mockResolvedValueOnce(response(correctionPath + 'preview', offer))
      .mockResolvedValueOnce(response(correctionPath + 'confirm', null, 401))
      .mockResolvedValueOnce(response(correctionPath + 'receipt', receipt));
    const item = await service.remittanceCorrection(id(12), saved, id(7), 'preview', active);
    if ('receiptId' in item) throw new Error('Expected preview');
    const confirm = () => service.remittanceCorrection(id(12), saved, id(7), { item, key: id(80) }, active);
    const first = confirm();
    await expect(confirm()).rejects.toThrow();
    await expect(first).resolves.toEqual(receipt);
    expect(fetch.mock.calls.map(([path]) => path)).toEqual(['preview', 'confirm', 'receipt']
      .map(action => submitUrl + correctionPath + action));
    expect(fetch.mock.calls[2][1].headers['Idempotency-Key']).toBe(id(80));
    expect(fetch.mock.calls[2][1].body).toBe(fetch.mock.calls[1][1].body);
  });

  it('denies cashier steps, mismatched amounts, foreign collections, stale previews and revoked sessions', async () => {
    const { service, fetch, saved, session } = await prepare();
    const preview = () => service.remittanceCorrection(id(12), saved, id(7), 'preview', active);
    for (const changed of [{ step: 'ACCEPT_SHORTAGE' }, { step: 'ACK_EXCESS' }, { caseRevision: 2 },
      { collectionId: id(8) }, { differenceVnd: 5001 }, { differenceVnd: -1 }, { cashier: actor }]) {
      fetch.mockResolvedValueOnce(response(correctionPath + 'preview', { ...offer, ...changed }));
      await expect(preview()).rejects.toThrow();
    }
    fetch.mockResolvedValueOnce(response(correctionPath + 'preview', offer));
    const item = await preview();
    if ('receiptId' in item) throw new Error('Expected preview');
    const confirm = (candidate: typeof item) => service.remittanceCorrection(id(12), saved, id(7),
      { item: candidate, key: id(80) }, active);
    await expect(confirm({ ...item })).rejects.toThrow();
    await session.logout();
    await expect(confirm(item)).rejects.toThrow();
    expect(fetch.mock.calls.every(([path]) => !path.endsWith('/confirm'))).toBe(true);
  });
});

it.each([
  ['submission time', { ...counted, submittedAt: '2026-12-17T04:00:00.000000001Z' }],
  ['missing count', pending],
  ['receipt ID', { ...counted, lines: [{ ...declaration, count: { ...verifiedCount, receiptId: id(21) } }] }],
  ['count time', { ...counted, lines: [{ ...declaration, count: {
    ...verifiedCount, countedAt: '2026-12-17T04:02:00.000000001Z',
  } }] }],
  ['cash amount', { ...counted, lines: [{ ...declaration, count: {
    ...verifiedCount, countedVnd: 124000, acceptedVnd: 124000, outstandingVnd: 1000,
  } }] }],
] as const)('rejects a changed %s after a verified count and keeps the original receipt lookup', async (_, changed) => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('', { requestId: pending.requestId }))
    .mockResolvedValueOnce(response('/receipt', pending))
    .mockResolvedValueOnce(response('/receipt', counted))
    .mockResolvedValueOnce(response('/receipt', changed))
    .mockResolvedValueOnce(response('/receipt', pending))
    .mockResolvedValueOnce(response('/receipt', { ...counted, submittedAt: '2026-12-17T04:00:00.000Z' }));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  const initial = await service.submitRemittance(quote, [declaration], id(12), active);
  const refresh = () => service.remittanceReceipt(id(12), active);
  expect(initial.lines[0].count).toBeNull();
  await expect(refresh()).resolves.toMatchObject(counted);
  await expect(refresh()).rejects.toThrow('REMITTANCE_CONTEXT_CHANGED');
  await expect(refresh()).rejects.toThrow('REMITTANCE_CONTEXT_CHANGED');
  await expect(service.remittanceHolder(id(12), initial, id(7), { holder: 'COURIER', key: id(13) }, active)).rejects.toThrow();
  expect((await refresh()).lines[0].count).toEqual(verifiedCount);
  expect(fetch.mock.calls.filter(([url]) => url === submitUrl)).toHaveLength(1);
  for (const [url, options] of fetch.mock.calls.slice(3)) {
    expect(url).toBe(submitUrl + '/receipt');
    expect(options.body).toBe(fetch.mock.calls[3][1].body);
  }
  service.dispose();
});

it('retires the earlier declaration control when a refresh contradicts the pending request', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('', { requestId: pending.requestId }))
    .mockResolvedValueOnce(response('/receipt', pending))
    .mockResolvedValueOnce(response('/receipt', { ...pending, submittedAt: verifiedCount.countedAt }))
    .mockResolvedValueOnce(response('/receipt', counted));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  const initial = await service.submitRemittance(quote, [declaration], id(12), active);
  await expect(service.remittanceReceipt(id(12), active)).rejects.toThrow('REMITTANCE_CONTEXT_CHANGED');
  await expect(service.remittanceHolder(id(12), initial, id(7), { holder: 'COURIER', key: id(13) }, active))
    .rejects.toThrow('REMITTANCE_CONTEXT_CHANGED');
  await expect(service.remittanceReceipt(id(12), active)).resolves.toMatchObject(counted);
  expect(fetch.mock.calls.slice(3).map(([url]) => url)).toEqual(Array(3).fill(submitUrl + '/receipt'));
  service.dispose();
});

it('keeps each counted amount bound to its collection even if Finance reorders the lines', async () => {
  const second = { ...declaration, collectionId: id(8) };
  const review = response('/review', { ...reviewed, items: [due, { ...due, collectionId: id(8) }] });
  const short = { ...verifiedCount, countedVnd: 120000, acceptedVnd: 120000, outstandingVnd: 5000 };
  const lines = [counted.lines[0], { ...second, count: short }];
  const fetch = jest.fn().mockResolvedValueOnce(review).mockResolvedValueOnce(review)
    .mockResolvedValueOnce(response('', { requestId: pending.requestId }))
    .mockResolvedValueOnce(response('/receipt', { ...pending, lines }))
    .mockResolvedValueOnce(response('/receipt', { ...pending, lines: [...lines].reverse() }))
    .mockResolvedValueOnce(response('/receipt', { ...pending, lines: [
      { ...declaration, count: short }, { ...second, count: verifiedCount },
    ] }));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7), id(8)], active);
  const original = await service.submitRemittance(quote, [declaration, second], id(12), active);
  await expect(service.remittanceReceipt(id(12), active)).resolves.toEqual(original);
  await expect(service.remittanceReceipt(id(12), active)).rejects.toThrow('REMITTANCE_CONTEXT_CHANGED');
  service.dispose();
});

it('keeps commands disabled unless both selection and receipt recovery are enabled', () => {
  for (const missing of ['remittanceHistory', 'remittanceSelection', 'remittanceSubmission']) {
    const client = createCourierNativeApiClient({ baseUrl: origin, fetchImpl: jest.fn(), remittanceHistory: true,
      remittanceSubmission: true, remittanceSelection: true, [missing]: false });
    expect(client.remittanceCommands).toBeUndefined();
  }
});

it('refuses cross-origin holder commands and never treats a different holder as confirmation', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(response('/holder', {
    receiptId: id(20), holder: 'CASHIER', recordedAt: pending.submittedAt,
  }));
  const client = createCourierNativeApiClient({ baseUrl: origin, fetchImpl: fetch, remittanceHistory: true,
    remittanceSubmission: true, remittanceSelection: true });
  const api = client.remittanceCommands!('first');
  const statement = { origin, courierId: actor, stationId: station.id, shift, requestId: id(11),
    collectionId: id(7), holder: 'UNKNOWN' as const, key: id(13) };
  await expect(api.holder({ ...statement, origin: 'https://another.example.invalid' }, 'declare')).rejects.toThrow();
  expect(fetch).not.toHaveBeenCalled();
  await expect(api.holder(statement, 'declare')).rejects.toThrow();
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({ ...revision, requestId: id(11), collectionId: id(7), holder: 'UNKNOWN' });
});

it.each(['2026-12-17T02:59:59.999999999Z', shift.endsAt])(
  'keeps the original holder lookup when declaration and receipt return an out-of-shift time %s', async recordedAt => {
    const statement = { holder: 'COURIER' as const, key: id(13) };
    const invalid = { receiptId: id(22), holder: statement.holder, recordedAt };
    const original = { ...invalid, recordedAt: '2026-12-17T07:59:59.999999999Z' };
    const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
      .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValueOnce(response('/receipt', pending))
      .mockResolvedValueOnce(response('/holder', invalid)).mockResolvedValueOnce(response('/holder/receipt', invalid))
      .mockResolvedValueOnce(response('/holder/receipt', original));
    const { service } = await signedIn(fetch, false, true);
    const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
    const receipt = await service.submitRemittance(quote, [declaration], id(12), active);
    const check = () => service.remittanceHolder(id(12), receipt, id(7), 'receipt', active);
    await expect(service.remittanceHolder(id(12), receipt, id(7), statement, active)).rejects.toThrow();
    await expect(service.remittanceHolder(id(12), receipt, id(7), statement, active)).rejects.toThrow();
    await expect(check()).rejects.toThrow();
    await expect(check()).resolves.toEqual(original);
    const calls = fetch.mock.calls.slice(4);
    expect(calls.map(([path]) => path)).toEqual([submitUrl + '/holder', submitUrl + '/holder/receipt', submitUrl + '/holder/receipt']);
    for (const [, request] of calls) {
      expect(request.headers['Idempotency-Key']).toBe(statement.key);
      expect(request.body).toBe(calls[0][1].body);
    }
  },
);

it('accepts a holder receipt at the inclusive start of the original shift', async () => {
  const original = { receiptId: id(22), holder: 'UNKNOWN' as const, recordedAt: '2026-12-17T03:00:00.000000000Z' };
  const fetch = jest.fn().mockResolvedValueOnce(response('/holder/receipt', original));
  const client = createCourierNativeApiClient({ baseUrl: origin, fetchImpl: fetch, remittanceHistory: true,
    remittanceSubmission: true, remittanceSelection: true });
  await expect(client.remittanceCommands!('first').holder({ origin, courierId: actor, stationId: station.id, shift,
    requestId: id(11), collectionId: id(7), holder: original.holder, key: id(13) }, 'receipt')).resolves.toEqual(original);
});

it('retains the original holder receipt lookup across a later count but cannot declare on a counted line', async () => {
  const statement = { holder: 'COURIER' as const, key: id(13) };
  const counted = { ...pending, lines: [{ ...declaration, count: { receiptId: id(21), countedAt: pending.submittedAt,
    countedVnd: 120000, acceptedVnd: 120000, outstandingVnd: 5000, excessVnd: 0, discrepancy: true } }] };
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValueOnce(response('/receipt', pending))
    .mockRejectedValueOnce(new Error('lost')).mockResolvedValueOnce(response('/receipt', counted))
    .mockResolvedValueOnce(response('/holder/receipt', { receiptId: id(22), holder: 'COURIER', recordedAt: pending.submittedAt }));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  const receipt = await service.submitRemittance(quote, [declaration], id(12), active);
  await expect(service.remittanceHolder(id(12), receipt, id(7), statement, active)).rejects.toThrow();
  const fresh = await service.remittanceReceipt(id(12), active);
  await expect(service.remittanceHolder(id(12), fresh, id(7), statement, active)).rejects.toThrow();
  expect((await service.remittanceHolder(id(12), fresh, id(7), 'receipt', active)).receiptId).toBe(id(22));
  expect(fetch.mock.calls.filter(([route]) => route === submitUrl + '/holder')).toHaveLength(1);
});

it('permits one submission across two overlapping taps and rejects an unrelated receipt ID', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(readReview()).mockResolvedValueOnce(response('', { requestId: id(24) }))
    .mockResolvedValueOnce(response('/receipt', pending));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  const results = await Promise.allSettled([id(12), id(13)].map(key =>
    service.submitRemittance(quote, [declaration], key, active)));
  expect(results.map(r => r.status)).toEqual(['rejected', 'rejected']);
  expect(fetch.mock.calls.filter(([route]) => route === submitUrl)).toHaveLength(1);
  expect(service.remittanceKeys(actor, station.id)).toHaveLength(1);
  expect(service.remittanceKeys(id(29), station.id)).toEqual([]);
});

it('does not reissue a remittance on 401 and discards it on revocation', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('', null, 401)).mockResolvedValueOnce(response('/receipt', pending));
  const { service, session } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  await expect(service.submitRemittance(quote, [declaration], id(12), active)).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(3);
  expect((await service.remittanceReceipt(id(12), active)).requestId).toBe(pending.requestId);
  expect(fetch.mock.calls[3][1].headers.Authorization).toBe('Bearer second');
  await session.logout();
  await expect(service.remittanceReceipt(id(12), active)).rejects.toThrow();
  expect(service.remittanceKeys(actor, station.id)).toEqual([]);
});

it('blocks a late review and does not post after session rotation', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview());
  const { service, session } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  await session.refresh();
  await expect(service.submitRemittance(quote, [declaration], id(12), active)).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(1);
});

it('recovers three equal collections after loss without accepting duplicate IDs or resubmitting', async () => {
  const ids = [id(7), id(8), id(9)];
  const items = ids.map(collectionId => ({ ...due, collectionId, dueVnd: 345678 }));
  const entries = ids.map(collectionId => ({ collectionId, declaredVnd: 345678 }));
  const lines = entries.map(entry => ({ ...entry, count: {
    ...verifiedCount, countedVnd: 345678, acceptedVnd: 345678, discrepancy: false,
  } }));
  const review = () => response('/review', { ...reviewed, items });
  const fetch = jest.fn().mockResolvedValueOnce(review()).mockResolvedValueOnce(review())
    .mockRejectedValueOnce(new Error('lost'))
    .mockResolvedValueOnce(response('/receipt', { ...pending, lines: [lines[0], lines[1], lines[1]] }))
    .mockResolvedValueOnce(response('/receipt', { ...pending, lines: [...lines].reverse() }));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, ids, active);
  await expect(service.submitRemittance(quote, entries, id(12), active)).rejects.toMatchObject({ status: 503 });
  await expect(service.remittanceReceipt(id(12), active)).rejects.toThrow();
  const receipt = await service.remittanceReceipt(id(12), active);
  expect(receipt.lines.map(line => line.collectionId)).toEqual(ids);
  expect(receipt.lines.reduce((sum, line) => sum + line.count!.acceptedVnd, 0)).toBe(1037034);
  expect(fetch.mock.calls.slice(2).map(([route]) => route)).toEqual([submitUrl, submitUrl + '/receipt', submitUrl + '/receipt']);
  for (const [, request] of fetch.mock.calls.slice(3)) {
    expect(request.body).toBe(fetch.mock.calls[2][1].body);
    expect(request.headers['Idempotency-Key']).toBe(id(12));
  }
});

it('checks the exact review twice, prevents duplicate writes and only reconciles the original after loss', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockRejectedValueOnce(new Error('lost')).mockResolvedValueOnce(response('/receipt', null, 404))
    .mockResolvedValueOnce(response('/receipt', pending)).mockResolvedValueOnce(response('/holder', null, 401))
    .mockResolvedValueOnce(response('/holder/receipt', { holder: 'CASHIER', receiptId: id(15), recordedAt: pending.submittedAt }));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  await expect(service.submitRemittance(quote, [declaration], id(12), active)).rejects.toMatchObject({ status: 503 });
  expect(service.remittanceKeys(actor, station.id)).toEqual([id(12)]);
  await expect(service.remittanceReceipt(id(12), active)).rejects.toMatchObject({ status: 404 });
  const receipt = await service.remittanceReceipt(id(12), active);
  expect(receipt.lines[0].count).toBeNull();
  expect(fetch.mock.calls[0][0]).toBe(submitUrl + '/review');
  expect(JSON.parse(fetch.mock.calls[0][1].body)).toEqual({ ...revision, collectionIds: [id(7)] });
  const submit = fetch.mock.calls[2][1];
  expect(JSON.parse(submit.body)).toEqual({ ...revision, items: [{ ...due, ...declaration }] });
  for (const [route, request] of fetch.mock.calls.slice(3)) {
    expect(route).toBe(submitUrl + '/receipt');
    expect(request.body).toBe(submit.body);
    expect(request.headers['Idempotency-Key']).toBe(id(12));
  }
  const choice = { holder: 'CASHIER' as const, key: id(13) };
  const result = await service.remittanceHolder(id(12), receipt, id(7), choice, active);
  expect(result.holder).toBe('CASHIER');
  expect(fetch.mock.calls.slice(5).map(([route]) => route)).toEqual([submitUrl + '/holder', submitUrl + '/holder/receipt']);
  expect(fetch.mock.calls[5][1].body).toEqual(fetch.mock.calls[6][1].body);
  expect(fetch.mock.calls[6][1].headers['Idempotency-Key']).toBe(id(13));
  await expect(service.remittanceHolder(id(12), receipt, id(7), choice, active)).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(7);
});

it.each([{ items: [] }, { items: [{ ...due, assignmentVersion: 4 }] }, { items: [{ ...due, dueVnd: 125001 }] },
  { shiftVersion: 3 }, { submitAuthorized: false }, { cashierOpened: false }, { items: [{ ...due, collectionId: id(8) }] }])
('blocks stale review before posting %j', async change => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('/review', { ...reviewed, ...change }));
  const { service } = await signedIn(fetch, false, true);
  const quote = await service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  await expect(service.submitRemittance(quote, [declaration], id(12), active)).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(2);
  expect(service.remittanceKeys(actor, station.id)).toHaveLength(0);
});

it.each(['covered', 'background', 'stale press'])('requires a fresh, visible remittance selection after %s', async scenario => {
  const fetch = jest.fn().mockResolvedValue(ok(first));
  const { service } = await signedIn(fetch, false, true);
  const events = jest.mocked(AppState.addEventListener);
  events.mockClear();
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  const event = (type: 'blur' | 'focus' | 'change') => events.mock.calls.find(([name]) => name === type)![1];
  const stale = ui.getByRole('button', { name: 'Trạm Bắc · ST1' }).props.onClick;
  await act(async () => {
    event('blur')('active');
    event('change')(scenario === 'background' ? 'background' : 'active');
    if (scenario !== 'covered') event('focus')('active');
  });
  if (scenario === 'stale press') await act(async () => { stale(); });
  else await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  expect(fetch).not.toHaveBeenCalled();
  await act(async () => { event('change')('active'); event('focus')('active'); });
  expect(fetch).not.toHaveBeenCalled();
  await fireEvent.press(ui.getByText('Trạm Bắc · ST1'));
  expect(await ui.findByText(new RegExp(shift.shiftId))).toBeTruthy();
  expect(fetch).toHaveBeenCalledTimes(1);
});

it('directs the Courier to the cashier after losing the original command without issuing a new request', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockRejectedValueOnce(new Error('lost'));
  const previous = await signedIn(fetch, false, true);
  const quote = await previous.service.reviewRemittance(actor, station.id, shift, [id(7)], active);
  await expect(previous.service.submitRemittance(quote, [declaration], id(12), active)).rejects.toThrow();
  expect(previous.service.remittanceKeys(actor, station.id)).toEqual([id(12)]);
  await previous.session.logout();
  const { service } = await signedIn(fetch, false, true);
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  expect(ui.getByText(/nhờ thu ngân tại trạm đối chiếu sổ ca\. Không nộp lại/)).toBeTruthy();
  expect(ui.queryByText(/Tra biên nhận lần nộp/)).toBeNull();
  expect(fetch.mock.calls.map(([route]) => route).filter(route => route === submitUrl)).toEqual([submitUrl]);
});

async function openReview(service: CourierDeliveryAssignmentService, keys = [id(7)]) {
  const ui = await render(<CourierRemittanceSelectionPanel courierId={actor} sites={[station]} service={service} />);
  const tap = async (label: string | RegExp) => fireEvent.press(await ui.findByText(label));
  await tap('Trạm Bắc · ST1');
  await tap(new RegExp(shift.shiftId));
  for (const key of keys) await fireEvent.press(await ui.findByLabelText('Mã khoản ' + key));
  await tap('Kiểm tra khoản phải nộp');
  return { ui, tap };
}

it('keeps the selected shift and Station identifiable up to confirmation for overlapping hours', async () => {
  const other = { ...shift, shiftId: id(5), shiftAssignmentId: id(6) };
  const fetch = jest.fn().mockResolvedValueOnce(ok({ ...first, shifts: [shift, other] }))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] })).mockResolvedValueOnce(readReview());
  const { service } = await signedIn(fetch, false, true);
  const { ui, tap } = await openReview(service);
  await fireEvent.changeText(await ui.findByLabelText('Số tiền khai nộp ' + id(7)), '120000');
  await tap('Xem lại trước khi gửi');
  expect(ui.getByText('Mã ca ' + shift.shiftId)).toBeOnTheScreen();
  expect(ui.getByText('Trạm Bắc · ST1')).toBeOnTheScreen();
  expect(ui.queryByText(new RegExp(other.shiftId))).toBeNull();
  expect(fetch).toHaveBeenCalledTimes(3);
});

it('identifies the exact line in holder actions when a receipt has two outstanding collections', async () => {
  const quote = { ...reviewed, items: [due, { ...due, collectionId: id(8) }] };
  const receipt = { ...pending, lines: [...pending.lines, { ...pending.lines[0], collectionId: id(8) }] };
  const fetch = jest.fn().mockResolvedValueOnce(ok(first))
    .mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7), id(8)] }))
    .mockResolvedValueOnce(response('/review', quote)).mockResolvedValueOnce(response('/review', quote))
    .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValueOnce(response('/receipt', receipt));
  const { service } = await signedIn(fetch, false, true);
  const keys = [id(7), id(8)];
  const { ui, tap } = await openReview(service, keys);
  for (const key of keys) await fireEvent.changeText(await ui.findByLabelText('Số tiền khai nộp ' + key), '120000');
  await tap('Xem lại trước khi gửi');
  await tap('Xác nhận gửi đề nghị nộp quỹ');
  expect(await ui.findAllByText('Chưa có biên nhận kiểm đếm')).toHaveLength(2);
  await fireEvent.press(ui.getByLabelText('Thu ngân đang giữ · Khoản ' + id(8)));
  expect(ui.getByLabelText('Xác nhận người giữ tiền · Khoản ' + id(8))).toBeOnTheScreen();
  expect(ui.queryByLabelText('Xác nhận người giữ tiền · Khoản ' + id(7))).toBeNull();
  expect(fetch).toHaveBeenCalledTimes(6);
});

it('rejects invalid edits instead of retaining the last valid amount and identifies the line difference', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
    .mockResolvedValueOnce(readReview());
  const { service } = await signedIn(fetch, false, true);
  const { ui } = await openReview(service);
  const input = await ui.findByLabelText('Số tiền khai nộp ' + id(7));
  await fireEvent.changeText(input, '120000');
  expect(ui.getByText(/Khai thiếu/)).toBeOnTheScreen();
  for (const value of ['130.000', '-10', '1e5', '9007199254740992']) {
    await fireEvent.changeText(input, value);
    expect(ui.getByText(/Số tiền không hợp lệ/)).toBeOnTheScreen();
    expect(ui.queryByText('Xem lại trước khi gửi')).toBeNull();
  }
  await fireEvent.changeText(input, '130000');
  expect(ui.getByText(/Khai thừa/)).toBeOnTheScreen();
  expect(fetch).toHaveBeenCalledTimes(3);
});

it('keeps the latest amount if the last digit arrives alongside a review press', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
    .mockResolvedValueOnce(readReview());
  const { service } = await signedIn(fetch, false, true);
  const { ui } = await openReview(service);
  const input = await ui.findByLabelText('Số tiền khai nộp ' + id(7));
  await fireEvent.changeText(input, '12000');
  const review = ui.getByLabelText('Xem lại trước khi gửi');
  await act(async () => {
    await fireEvent.changeText(input, '120000');
    await fireEvent.press(review);
  });
  expect(ui.getByDisplayValue('120000')).toBeOnTheScreen();
  expect(ui.queryByText('Xác nhận gửi đề nghị nộp quỹ')).toBeNull();
  expect(fetch).toHaveBeenCalledTimes(3);
});

it.each(['amount', 'holder'])('drops a queued confirmation immediately when editing the %s', async field => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
    .mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValueOnce(response('/receipt', pending));
  const { service } = await signedIn(fetch, false, true);
  const { ui, tap } = await openReview(service);
  const submit = 'Xác nhận gửi đề nghị nộp quỹ';
  await fireEvent.changeText(await ui.findByLabelText('Số tiền khai nộp ' + id(7)), '120000');
  await tap('Xem lại trước khi gửi');
  if (field === 'holder') {
    await tap(submit);
    await fireEvent.press(await ui.findByLabelText('Tôi đang giữ'));
  }
  const edit = await ui.findByLabelText(field === 'amount' ? 'Sửa số tiền' : 'Thu ngân đang giữ');
  const confirm = ui.getByLabelText(field === 'amount' ? submit : 'Xác nhận người giữ tiền');
  const before = fetch.mock.calls.length;
  await act(async () => {
    await fireEvent.press(edit);
    await fireEvent.press(confirm);
  });
  expect(fetch).toHaveBeenCalledTimes(before);
  if (field === 'amount') {
    expect(ui.getByLabelText('Số tiền khai nộp ' + id(7))).toBeOnTheScreen();
    await tap('Xem lại trước khi gửi');
    await tap(submit);
    expect(await ui.findByText('Chưa có biên nhận kiểm đếm')).toBeOnTheScreen();
    expect(fetch.mock.calls.filter(([route]) => route === submitUrl)).toHaveLength(1);
  } else {
    expect(ui.getByLabelText('Thu ngân đang giữ')).toBeChecked();
    fetch.mockResolvedValueOnce(response('/holder', { holder: 'CASHIER', receiptId: id(15), recordedAt: pending.submittedAt }));
    await tap('Xác nhận người giữ tiền');
    expect(await ui.findByText(new RegExp(id(15)))).toBeOnTheScreen();
    expect(fetch).toHaveBeenCalledTimes(before + 1);
    expect(fetch).toHaveBeenLastCalledWith(submitUrl + '/holder',
      expect.objectContaining({ body: expect.stringContaining('CASHIER') }));
  }
});

it('requires a declaration and explicit review, shows pending after closure without assuming a count', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
    .mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValueOnce(response('/receipt', pending))
    .mockResolvedValueOnce(response('/receipt', pending));
  const { service } = await signedIn(fetch, false, true);
  const { ui, tap } = await openReview(service);
  const input = await ui.findByLabelText('Số tiền khai nộp ' + id(7));
  expect(ui.queryByText('Xem lại trước khi gửi')).toBeNull();
  await fireEvent.changeText(input, '120000');
  await tap('Xem lại trước khi gửi');
  expect(ui.getByText(/Có khoản khai khác/)).toBeTruthy();
  expect(fetch).toHaveBeenCalledTimes(3);
  await tap('Xác nhận gửi đề nghị nộp quỹ');
  await tap('Cập nhật biên nhận');
  expect(await ui.findByText('Chưa có biên nhận kiểm đếm')).toBeTruthy();
  expect(fetch.mock.calls.filter(([route]) => route === submitUrl)).toHaveLength(1);
});

it('requires a fresh receipt press after blur and reads only the original command', async () => {
  const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
    .mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
    .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValue(response('/receipt', pending));
  const { service } = await signedIn(fetch, false, true);
  const events = jest.mocked(AppState.addEventListener);
  events.mockClear();
  const { ui, tap } = await openReview(service);
  await fireEvent.changeText(await ui.findByLabelText('Số tiền khai nộp ' + id(7)), '120000');
  await tap('Xem lại trước khi gửi');
  await tap('Xác nhận gửi đề nghị nộp quỹ');
  await tap('Chọn lại trạm');
  const label = 'Tra biên nhận lần nộp 1 · ST1';
  const stale = ui.getByRole('button', { name: label }).props.onClick;
  await act(async () => { events.mock.calls.find(([name]) => name === 'blur')![1]('active'); });
  await act(async () => { events.mock.calls.find(([name]) => name === 'focus')![1]('active'); stale(); });
  expect(fetch).toHaveBeenCalledTimes(6);
  expect(ui.queryByText(/Mã lần nộp/)).toBeNull();
  await tap(label);
  expect(await ui.findByText('Mã lần nộp ' + pending.requestId)).toBeTruthy();
  expect(fetch.mock.calls.slice(4).map(([route]) => route)).toEqual([submitUrl, submitUrl + '/receipt', submitUrl + '/receipt']);
  expect(fetch.mock.calls[6][1].body).toEqual(fetch.mock.calls[4][1].body);
  expect(fetch.mock.calls[6][1].headers['Idempotency-Key']).toBe(fetch.mock.calls[4][1].headers['Idempotency-Key']);
});

it('keeps the station picker unavailable until the previous review settles after rotation', async () => {
  let finish!: (value: unknown) => void;
  const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
    .mockImplementationOnce(() => new Promise(done => { finish = done; })).mockResolvedValueOnce(ok(first));
  const { session, service } = await signedIn(fetch, false, true);
  const { ui, tap } = await openReview(service);
  await act(async () => { await session.refresh(); });
  expect(ui.queryByText('Trạm Bắc · ST1')).toBeNull();
  expect(ui.getByText('Đang đối chiếu với trạm…')).toBeTruthy();
  await act(async () => { finish(readReview()); });
  await tap('Trạm Bắc · ST1');
  expect(await ui.findByText(new RegExp(shift.shiftId))).toBeTruthy();
  expect(fetch).toHaveBeenCalledTimes(4);
});

it.each(['Xem lại trước khi gửi', 'Sửa số tiền', 'Thu ngân đang giữ'])(
  'does not restore financial details when a queued press races credential rotation: %s', async label => {
    const fetch = jest.fn().mockResolvedValueOnce(ok(first)).mockResolvedValueOnce(ok({ ...first, collectionIds: [id(7)] }))
      .mockResolvedValueOnce(readReview()).mockResolvedValueOnce(readReview())
      .mockResolvedValueOnce(response('', { requestId: pending.requestId })).mockResolvedValueOnce(response('/receipt', pending));
    const { session, service } = await signedIn(fetch, false, true);
    const { ui, tap: press } = await openReview(service);
    await fireEvent.changeText(await ui.findByLabelText('Số tiền khai nộp ' + id(7)), '120000');
    if (label !== 'Xem lại trước khi gửi') await press('Xem lại trước khi gửi');
    if (label === 'Thu ngân đang giữ') await press('Xác nhận gửi đề nghị nộp quỹ');
    const control = await ui.findByLabelText(label);
    const requests = fetch.mock.calls.length;
    await act(async () => {
      await session.refresh();
      await fireEvent.press(control);
    });
    expect(ui.queryAllByText(/Phải nộp|Mã lần nộp/)).toHaveLength(0);
    expect(ui.getByText('Trạm Bắc · ST1')).toBeTruthy();
    expect(fetch).toHaveBeenCalledTimes(requests);
  },
);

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
