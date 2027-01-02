import React from 'react';
import { AppState, ScrollView } from 'react-native';
import { act, fireEvent, render } from '@testing-library/react-native';
import { HomeScreen } from '../src/features/tasks/HomeScreen';
import { CourierPickupPanel } from '../src/features/pickup/CourierPickupPanel';
import * as SecureStore from 'expo-secure-store';
import { createCourierNativeApiClient, CourierApiError } from '../src/platform/api/courierNativeApi';
import { CourierAuthSessionManager, type CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { parsePickupDetail, validPickupSelection, type PickupDetail, type PickupSelection } from '../src/features/pickup/courierPickup';
import { CourierPickupService } from '../src/features/pickup/courierPickupService';
import { PickupScanQueue, type ScanEntry, type ScanJournal } from '../src/features/pickup/pickupScanQueue';

function journal() {
  const data = new Map<string, string>();
  const store: ScanJournal = { async change(owner, work) {
    const key = JSON.stringify(owner);
    const rows: ScanEntry[] = JSON.parse(data.get(key) ?? '[]');
    const result = work(rows);
    data.set(key, JSON.stringify(rows));
    return result;
  } };
  return { data, store };
}

const mockStorage = new Map<string, string>();
const mockLabels = jest.fn<Promise<string[]>, []>();
const mockRemove = jest.fn();
const mockKey = jest.fn(() => id(11));
const mockPermission = { granted: true };
const mockRequestCamera = jest.fn<Promise<{ granted: boolean }>, []>();
jest.mock('expo-camera', () => {
  const native = jest.requireActual('react-native') as typeof import('react-native');
  const react = jest.requireActual('react') as typeof import('react');
  const CameraView = react.forwardRef((props: import('react-native').ViewProps, ref) => {
    react.useImperativeHandle(ref, () => ({}), []);
    return react.createElement(native.View, props);
  });
  return { CameraView, useCameraPermissions: () => [mockPermission, mockRequestCamera] };
});
jest.mock('../src/platform/evidence/expoPodPhotoCapture', () => ({
  adoptExpoCameraCachePhoto: (uri: string) => ({ uri, remove: mockRemove }),
  captureExpoCameraPicture: async () => ({ uri: 'file:///cache/Camera/test.jpg' }),
  decodeExpoCameraBookingLabel: () => mockLabels(),
}));
jest.mock('expo-secure-store', () => ({
  isAvailableAsync: jest.fn(async () => true),
  getItemAsync: jest.fn(async (key: string) => mockStorage.get(key) ?? null),
  setItemAsync: jest.fn(async (key: string, raw: string) => { mockStorage.set(key, raw); }),
  deleteItemAsync: jest.fn(async (key: string) => { mockStorage.delete(key); }),
  WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'device',
}));
jest.mock('expo-crypto', () => ({
  randomUUID: () => mockKey(),
  CryptoDigestAlgorithm: { SHA256: 'sha256' },
  digestStringAsync: async (algorithm: string, input: string) =>
    jest.requireActual('node:crypto').createHash(algorithm).update(input).digest('hex'),
}));
const initialAppState = AppState.currentState;
beforeEach(() => { AppState.currentState = 'active'; });
afterEach(() => { AppState.currentState = initialAppState; });
beforeEach(() => { mockStorage.clear(); jest.clearAllMocks(); });

const id = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const selected: PickupSelection = {
  assignmentId: id(1), assignmentVersion: 1, stationId: id(2), parcelCount: 2, state: 'OPEN',
  slot: { start: '2026-12-16T01:00:00Z', end: '2026-12-16T02:00:00Z', zone: 'Asia/Ho_Chi_Minh' },
};
function response(): PickupDetail {
  return { ...selected, shipmentId: id(3), parcels: [{ parcelId: id(4), scanId: id(6) }, { parcelId: id(5), scanId: null }],
    pickupAddress: { addressLine: 'Synthetic', locality: 'Ward', administrativeArea: 'Province' } };
}
const rejected = (code: string) => ({ code, message: 'Request rejected.', requestId: id(24) });
function client(body: unknown, cache = 'no-store', tag = '"1"', status = 200, requestId: string | null = id(24)) {
  const json = jest.fn(async () => body);
  const fetchImpl = jest.fn(async () => ({ status, json,
    headers: { get: (key: string) => ({ 'Cache-Control': cache, ETag: tag, 'X-Request-Id': requestId }[key] ?? null) },
  } as unknown as Response));
  const transport: typeof fetch = fetchImpl;
  const api = createCourierNativeApiClient({ baseUrl: 'https://native.example.test',
    fetchImpl: async (url, init) => {
      const result = await transport(url, init);
      return { ...result, url: result.url ?? String(url) };
    },
  });
  return { api, json, fetchImpl };
}

function session() {
  let snapshot: CourierAuthSnapshot = { status: 'AUTHENTICATED', accountId: id(7), notice: null,
    sites: [{ id: id(2), type: 'STATION', name: 'Station', code: 'A', version: 1 }],
    subject: { accountId: id(7), securityVersion: 1, displayName: 'Test' } };
  const listeners = new Set<(s: CourierAuthSnapshot) => void>();
  return { getSnapshot: () => snapshot, listeners,
    subscribe: (listener: (s: CourierAuthSnapshot) => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; },
    runAuthenticated: <T,>(request: (token: string) => Promise<T>) => request('test-access'),
    replace: (next: CourierAuthSnapshot) => { snapshot = next; listeners.forEach(listener => listener(snapshot)); } };
}

async function rotatingSession(api: ReturnType<typeof client>['api']) {
  const { sites, subject } = session().getSnapshot();
  if (!subject) throw new Error('test requires Courier');
  const tokens = (accessToken: string) => ({ accountId: subject.accountId, accessToken, refreshToken: 'test-rotation',
    expiresAt: '2027-02-01T00:00:00Z', absoluteExpiresAt: '2027-02-01T08:00:00Z' });
  const refresh = jest.fn(async () => tokens('renewed'));
  let saved: string | null = null;
  const manager = new CourierAuthSessionManager({
    api: { ...api, login: async () => tokens('first'), refresh,
      getMe: async () => subject, getSites: async () => ({ items: [...sites] }) },
    tokenStore: { origin: api.origin, getRefreshToken: async () => saved, setRefreshToken: async next => { saved = next; },
      clearRefreshToken: async () => { saved = null; } },
  });
  await manager.login('courier@example.test', 'synthetic');
  return { manager, refresh };
}

function refreshOnce(auth: ReturnType<typeof session>, after401: () => void | Promise<void> = () => {}) {
  auth.runAuthenticated = async <T,>(request: (token: string) => Promise<T>) => {
    try { return await request('expired'); }
    catch (error) {
      if (!(error instanceof CourierApiError) || error.status !== 401) throw error;
      await after401();
      return request('refreshed');
    }
  };
}

// React Native loads ScrollView lazily. Resolve the framework module during suite setup
// so the first Home test times the real render, presses and session change even with a cold Jest cache.
void ScrollView;

describe('CUR-05 Home and private task detail', () => {
  const first = { items: [selected], nextAfter: null };
  const location = 'Synthetic, Ward, Province';

  it('opens only on demand and removes detail when the authenticated account changes', async () => {
    const auth = session();
    const { api, fetchImpl } = client(first);
    const service = new CourierPickupService(api, auth);
    const snapshot = auth.getSnapshot();
    const home = (accountId: string) => <HomeScreen sessionManager={auth as unknown as CourierAuthSessionManager}
      sites={snapshot.sites} subject={{ ...snapshot.subject!, accountId }} pickup={service} />;
    const screen = await render(home(id(7)));
    expect(fetchImpl).not.toHaveBeenCalled();
    await fireEvent.press(screen.getByRole('tab', { name: 'Lấy hàng' }));
    expect(await screen.findByText('Station · 2 kiện')).toBeOnTheScreen();
    expect(screen.queryByText(location)).toBeNull();
    fetchImpl.mockImplementationOnce(client(response()).fetchImpl);
    await fireEvent.press(screen.getByText('Xem nhiệm vụ'));
    expect(await screen.findByText(location)).toBeOnTheScreen();
    expect(screen.getByText('Đã quét 1/2 kiện')).toBeOnTheScreen();
    expect(screen.getByText('Kiện 2 · Chưa quét')).toBeOnTheScreen();
    await screen.rerender(home(id(90)));
    expect(screen.queryByText(location)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('uses server cursors in both directions and reads detail again after returning', async () => {
    const page = { items: Array.from({ length: 10 }, (_, i) => ({ ...selected, assignmentId: id(i + 1) })), nextAfter: id(10) };
    const { api, fetchImpl } = client(page);
    const auth = session();
    const screen = await render(<CourierPickupPanel service={new CourierPickupService(api, auth)} sites={auth.getSnapshot().sites} />);
    fetchImpl.mockImplementationOnce(client({ items: [], nextAfter: null }).fetchImpl);
    await fireEvent.press(await screen.findByText('Trang sau'));
    expect(await screen.findByText('Không còn nhiệm vụ ở trang này.')).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenLastCalledWith(expect.stringContaining('limit=10&after=' + id(10)), expect.anything());
    await fireEvent.press(screen.getByText('Trang trước'));
    fetchImpl.mockImplementationOnce(client(response()).fetchImpl);
    await fireEvent.press((await screen.findAllByText('Xem nhiệm vụ'))[0]);
    await fireEvent.press(await screen.findByText('Quay lại danh sách lấy hàng'));
    expect(screen.queryByText(location)).toBeNull();
    fetchImpl.mockImplementationOnce(client({}, 'no-store', '"1"', 403).fetchImpl);
    await fireEvent.press((await screen.findAllByText('Xem nhiệm vụ'))[0]);
    expect(await screen.findByText(/chưa có quyền xem/)).toBeOnTheScreen();
    expect(screen.queryByText(location)).toBeNull();
    expect(screen.queryByText(/chưa có nhiệm vụ/)).toBeNull();
  });

  it('discards a delayed address on background and requires an explicit refresh', async () => {
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    try {
      const auth = session();
      const { api, fetchImpl } = client(first);
      const screen = await render(<CourierPickupPanel service={new CourierPickupService(api, auth)} sites={auth.getSnapshot().sites} />);
      let resolve!: (value: Response) => void;
      const pending = new Promise<Response>(done => { resolve = done; });
      fetchImpl.mockImplementationOnce(() => pending);
      await fireEvent.press(await screen.findByText('Xem nhiệm vụ'));
      const changed = listeners.mock.calls.find(([name]) => name === 'change')![1];
      await act(async () => { changed('background'); resolve(await client(response()).fetchImpl()); });
      expect(screen.queryByText(location)).toBeNull();
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await act(async () => { changed('active'); });
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
      expect(await screen.findByText('Xem nhiệm vụ')).toBeOnTheScreen();
      expect(fetchImpl).toHaveBeenCalledTimes(3);
    } finally { if (!existingMock) listeners.mockRestore(); }
  });
});

describe('CUR-05 actions on the selected assignment', () => {
  const page = { items: [selected], nextAfter: null };
  const base = { assignmentId: id(1), assignmentVersion: 1, operationKey: id(11), recordedAt: '2026-12-16T01:05:00Z' };
  const scanned = { ...base, kind: 'SCAN', scanId: id(9), parcelId: id(5) };
  const label = (n: number) => 'AP-P-' + id(n).replace(/-/g, '');
  const full = { ...response(), parcels: [{ parcelId: id(4), scanId: id(6) }, { parcelId: id(5), scanId: id(9) }] };
  async function mount(detail = response(), queue?: PickupScanQueue) {
    const auth = session();
    const { api, fetchImpl } = client(page);
    const service = new CourierPickupService(api, auth, true, queue);
    const screen = await render(<CourierPickupPanel service={service} sites={auth.getSnapshot().sites} />);
    await screen.findByText('Xem nhiệm vụ');
    fetchImpl.mockImplementationOnce(client(detail).fetchImpl);
    await fireEvent.press(screen.getByText('Xem nhiệm vụ'));
    await screen.findByText('Địa chỉ lấy hàng');
    return { auth, service, screen, fetchImpl };
  }

  it.each([true, false])('drops the address during the camera prompt and rechecks access before capture (allowed=%s)', async allowed => {
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    const fresh = { ...response(), parcels: [4, 5].map(n => ({ parcelId: id(n), scanId: null })) };
    mockPermission.granted = false;
    try {
      const { screen, fetchImpl } = await mount(fresh);
      const blur = listeners.mock.calls.find(([name]) => name === 'blur')![1];
      let resolve!: (result: { granted: boolean }) => void;
      mockRequestCamera.mockReturnValueOnce(new Promise(done => { resolve = done; }));
      await fireEvent.press(screen.getByText('Quét nhãn lấy hàng'));
      expect(mockRequestCamera).toHaveBeenCalledTimes(1);
      await act(async () => { blur('active'); });
      expect(screen.queryByText('Synthetic, Ward, Province')).toBeNull();
      mockPermission.granted = true;
      await act(async () => { resolve({ granted: true }); });
      expect(screen.queryByTestId('pickup-camera')).toBeNull();
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      const focus = listeners.mock.calls.find(([name]) => name === 'focus')![1];
      await act(async () => { focus('active'); });
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
      fetchImpl.mockImplementationOnce(allowed ? client(fresh).fetchImpl
        : client(rejected('AUTHORITY_REQUIRED'), 'no-store', '"1"', 403).fetchImpl);
      await fireEvent.press(await screen.findByText('Xem nhiệm vụ'));
      if (allowed) {
        expect(await screen.findByText('Đã quét 0/2 kiện')).toBeOnTheScreen();
        await fireEvent.press(screen.getByText('Quét nhãn lấy hàng'));
        expect(await screen.findByTestId('pickup-camera')).toBeOnTheScreen();
      } else {
        expect(await screen.findByText(/Bạn chưa có quyền/)).toBeOnTheScreen();
        expect(screen.queryByText('Synthetic, Ward, Province')).toBeNull();
        expect(screen.queryByTestId('pickup-camera')).toBeNull();
      }
      expect(fetchImpl).toHaveBeenCalledTimes(4);
      expect(mockRequestCamera).toHaveBeenCalledTimes(1);
      expect(mockLabels).not.toHaveBeenCalled();
    } finally {
      mockPermission.granted = true;
      mockRequestCamera.mockReset();
      if (!existingMock) listeners.mockRestore();
    }
  });

  it('hides a loaded address and closes the camera on transient station revocation', async () => {
    const { store, data } = journal();
    const { screen, auth, service, fetchImpl } = await mount(response(), new PickupScanQueue(store));
    await fireEvent.press(screen.getByText('Quét để gửi sau'));
    await screen.findByTestId('pickup-camera');
    const current = auth.getSnapshot();
    await act(async () => { auth.replace({ ...current, sites: [...current.sites] }); });
    expect(screen.getByTestId('pickup-camera')).toBeOnTheScreen();
    await act(async () => {
      auth.replace({ ...current, sites: [] });
      auth.replace(current);
    });
    expect(screen.queryByText('Synthetic, Ward, Province')).toBeNull();
    expect(screen.queryByTestId('pickup-camera')).toBeNull();
    expect(screen.getByText('Tải lại danh sách lấy hàng')).toBeOnTheScreen();
    await expect(service.queueScan(selected, { kind: 'SCAN', body: {
      shipmentId: id(3), parcelId: id(5), barcode: label(5),
    } })).rejects.toThrow();
    expect([...data.values()]).toEqual(['[]']);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    await screen.unmount();
    expect(auth.listeners.size).toBe(0);
  });

  it.each(['COLLECT', 'FAIL', 'sync'])('ignores a delayed %s press after blur and immediate refocus', async kind => {
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    try {
      const { screen, fetchImpl, service } = await mount(kind === 'COLLECT' ? full : response(), new PickupScanQueue(journal().store));
      if (kind === 'COLLECT') await fireEvent.press(screen.getByRole('checkbox'));
      if (kind === 'FAIL') {
        await fireEvent.press(screen.getByText('Báo không lấy được'));
        await fireEvent.press(screen.getByText('Người gửi vắng mặt'));
      }
      if (kind === 'sync') {
        await fireEvent.press(screen.getByText('Quét để gửi sau'));
        await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
        mockLabels.mockResolvedValueOnce([label(5)]);
        await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
        await fireEvent.press(await screen.findByText('Hàng đợi quét nhãn'));
      }
      const action = await screen.findByText(kind === 'COLLECT' ? 'Xác nhận đã lấy'
        : kind === 'FAIL' ? 'Xác nhận không lấy được hàng' : 'Kiểm tra và đồng bộ');
      const blur = listeners.mock.calls.find(([name]) => name === 'blur')![1];
      const focus = listeners.mock.calls.find(([name]) => name === 'focus')![1];
      await act(async () => {
        blur('active');
        focus('active');
        await fireEvent.press(action);
      });
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      expect(mockStorage.size).toBe(0);
      if (kind === 'sync') await expect(service.queued()).resolves.toMatchObject([{ attempts: 0, outcome: { state: 'PENDING_SYNC' } }]);
      expect(screen.getByText('Tải lại danh sách lấy hàng')).toBeOnTheScreen();
      expect(screen.queryByText(/Địa chỉ lấy hàng|Đã xác nhận lấy hàng|Chờ đồng bộ/)).toBeNull();
    } finally { if (!existingMock) listeners.mockRestore(); }
  });

  it('blocks private reads and the local scan list until both active and focused', async () => {
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    try {
      const { screen, service, fetchImpl } = await mount(response(), new PickupScanQueue(journal().store));
      const queued = jest.spyOn(service, 'queued');
      const event = (type: 'blur' | 'focus' | 'change') => listeners.mock.calls.find(([name]) => name === type)![1];
      await act(async () => { event('blur')('active'); event('change')('active'); });
      await fireEvent.press(screen.getByText('Hàng đợi quét nhãn'));
      expect(queued).not.toHaveBeenCalled();
      await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await act(async () => { event('change')('background'); event('focus')('active'); });
      await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await act(async () => { event('change')('active'); });
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
      await screen.findByText('Xem nhiệm vụ');
      expect(fetchImpl).toHaveBeenCalledTimes(3);
    } finally { if (!existingMock) listeners.mockRestore(); }
  });

  it('does not infer connectivity from local capture or submit a queued label when checking the service', async () => {
    const { screen, fetchImpl } = await mount(response(), new PickupScanQueue(journal().store));
    await fireEvent.press(screen.getByText('Quét để gửi sau'));
    expect(screen.queryByText(/Ngoại tuyến/)).toBeNull();
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    mockLabels.mockResolvedValueOnce([label(5)]);
    await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
    await fireEvent.press(await screen.findByText('Hàng đợi quét nhãn'));
    await screen.findByText(/Chưa kiểm tra kết nối/);
    const probe = () => fireEvent.press(screen.getByText('Kiểm tra kết nối'));
    fetchImpl.mockRejectedValueOnce(new TypeError('offline'));
    await probe();
    await screen.findByText(/Không kết nối được với máy chủ/);
    fetchImpl.mockImplementationOnce(client(rejected('SERVICE_UNAVAILABLE'), 'no-store', '"1"', 503).fetchImpl);
    await probe();
    await screen.findByText(/Dịch vụ lấy hàng tạm thời chưa sẵn sàng/);
    await probe();
    await screen.findByText(/Máy chủ đã phản hồi lúc/);
    expect(screen.getByText(/Chờ đồng bộ/)).toBeOnTheScreen();
    expect(screen.getByText('Số lần đối soát 0')).toBeOnTheScreen();
    expect(screen.queryByText(/Máy chủ đã ghi nhận quét/)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(5);
    for (let i = 3; i <= 5; i++) {
      expect(fetchImpl).toHaveBeenNthCalledWith(i, 'https://native.example.test/api/v1/courier/pickup-assignments?limit=1',
        expect.objectContaining({ method: 'GET', credentials: 'omit' }));
    }
  });

  it('clears the queue on a denied probe and keeps local entries private when reopened', async () => {
    const { screen, fetchImpl } = await mount(response(), new PickupScanQueue(journal().store));
    await fireEvent.press(screen.getByText('Quét để gửi sau'));
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    mockLabels.mockResolvedValueOnce([label(5)]);
    await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
    await fireEvent.press(await screen.findByText('Hàng đợi quét nhãn'));
    fetchImpl.mockImplementationOnce(client(rejected('AUTHORITY_REQUIRED'), 'no-store', '"1"', 403).fetchImpl);
    await fireEvent.press(await screen.findByText('Kiểm tra kết nối'));
    await screen.findByText(/chưa có quyền xem/);
    expect(screen.queryByText(/Chờ đồng bộ/)).toBeNull();
    await fireEvent.press(screen.getByText('Hàng đợi quét nhãn'));
    await screen.findByText(/Chờ đồng bộ/);
    expect(screen.queryAllByText(/Kiện …|Mã thao tác|Station ·|Địa chỉ lấy hàng/)).toHaveLength(0);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
  });

  it('counts even off-screen scans and never marks one of two as a single sync target', async () => {
    const fresh = { ...response(), parcels: [4, 5].map(n => ({ parcelId: id(n), scanId: null })) };
    const { screen, fetchImpl } = await mount(fresh, new PickupScanQueue(journal().store));
    for (const n of [4, 5]) {
      await fireEvent.press(await screen.findByText('Quét để gửi sau'));
      await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
      mockKey.mockReturnValueOnce(id(10 + n));
      mockLabels.mockResolvedValueOnce([label(n)]);
      await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
    }
    await fireEvent.press(await screen.findByText('Hàng đợi quét nhãn'));
    expect(await screen.findByText('Lượt quét 1/2')).toBeOnTheScreen();
    expect(screen.getByText('Lượt quét 2/2')).toBeOnTheScreen();
    expect(screen.getAllByText('Kiểm tra và đồng bộ')).toHaveLength(2);
    expect(screen.queryByTestId('pickup-sync-single')).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    jest.useFakeTimers();
    try {
      fetchImpl.mockRejectedValueOnce(new TypeError('Network request failed'));
      await fireEvent.press(screen.getByRole('button', { name: 'Kiểm tra và đồng bộ, lượt quét 2' }));
      expect(screen.getByRole('button', { name: 'Kiểm tra và đồng bộ, lượt quét 1' })).toBeEnabled();
      expect(screen.getByRole('button', { name: 'Kiểm tra và đồng bộ, lượt quét 2' })).toBeDisabled();
      await fireEvent.press(screen.getByText('Tải lại lịch lấy hàng'));
      const sent = fetchImpl.mock.calls.length;
      await act(async () => { jest.advanceTimersByTime(60_000); });
      expect(fetchImpl).toHaveBeenCalledTimes(sent);
      expect(screen.queryByText(/Có thể thử lại lúc/)).toBeNull();
    } finally {
      jest.useRealTimers();
    }
  });

  it('separates earlier acknowledgements from the current pending scan, lost reply and exact receipt', async () => {
    const { store } = journal();
    const owner = { accountId: id(7), origin: 'https://native.example.test' };
    await store.change(owner, rows => {
      for (let n = 1; n <= 11; n++) rows.push({
        stationId: selected.stationId, created: 1700000000000 + n, attempts: 1, lastAttempt: 1700000001000 + n,
        lookup: { kind: 'SCAN', assignmentId: id(100 + n), assignmentVersion: 1, operationKey: id(200 + n), parcelId: id(300 + n) },
        outcome: { state: 'ACK', scanId: id(400 + n), recordedAt: '2026-12-15T12:05:00Z' }, payload: null,
      });
    });
    const { screen, fetchImpl, service } = await mount(response(), new PickupScanQueue(store));
    await fireEvent.press(screen.getByText('Quét để gửi sau'));
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    mockLabels.mockResolvedValueOnce([label(5)]);
    await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
    await fireEvent.press(await screen.findByText('Hàng đợi quét nhãn'));
    await screen.findByText('Lượt quét 12/12');
    expect(screen.getByText('11 đã xác nhận · 12 lượt đã lưu')).toBeOnTheScreen();
    expect(screen.queryByText('Lượt quét 1/12')).toBeNull();
    expect(screen.queryByText(/Máy chủ đã ghi nhận quét/)).toBeNull();
    expect(screen.getByText('1 chờ đồng bộ · 0 cần đối soát')).toBeOnTheScreen();
    expect(screen.queryByTestId('pickup-sync-single')).toBeNull();
    await fireEvent.press(screen.getByText('Xem 11 lượt đã xác nhận'));
    expect(screen.getByText('Lượt quét 11/12')).toBeOnTheScreen();
    expect(screen.queryByText('Lượt quét 1/12')).toBeNull();
    await fireEvent.press(screen.getByText('Xem thêm lượt đã xác nhận'));
    expect(screen.getByText('Lượt quét 1/12')).toBeOnTheScreen();
    expect(screen.getAllByText('Kiểm tra và đồng bộ')).toHaveLength(1);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    jest.useFakeTimers();
    try {
      fetchImpl.mockRejectedValueOnce(new TypeError('offline'));
      await fireEvent.press(screen.getByRole('button', { name: 'Kiểm tra và đồng bộ, lượt quét 12' }));
      expect(screen.queryByText(/Máy chủ đã ghi nhận quét/)).toBeNull();
      expect(screen.queryByText('Lượt quét 1/12')).toBeNull();
      await act(async () => { jest.advanceTimersByTime(1001); });
      fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
      await fireEvent.press(screen.getByText('Kiểm tra và đồng bộ'));
      expect(screen.getByText('Lượt quét 12/12')).toBeOnTheScreen();
      expect(screen.getAllByText(/Máy chủ đã ghi nhận quét/)).toHaveLength(1);
      expect(screen.queryByText('Kiểm tra và đồng bộ')).toBeNull();
      expect(screen.queryAllByText(/AP-P-|Synthetic|Mã thao tác/)).toHaveLength(0);
      expect(fetchImpl).toHaveBeenCalledTimes(4);
      expect((await service.queued()).filter(row => row.outcome.state === 'ACK')).toHaveLength(12);
    } finally { jest.useRealTimers(); }
  });

  it('keeps an offline label pending until explicit sync returns its exact receipt', async () => {
    const { screen, fetchImpl } = await mount(response(), new PickupScanQueue(journal().store));
    await fireEvent.press(screen.getByText('Quét để gửi sau'));
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    mockLabels.mockResolvedValueOnce([label(5)]);
    await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
    expect(await screen.findByText(/Cần đối soát 1 nhãn/)).toBeOnTheScreen();
    expect(screen.queryByText('Báo không lấy được')).toBeNull();
    expect(screen.queryByText('Xác nhận đã lấy')).toBeNull();
    await fireEvent.press(screen.getByText('Hàng đợi quét nhãn'));
    await screen.findByText(/Chờ đồng bộ/);
    expect(screen.getByText('Lượt quét 1/1')).toBeOnTheScreen();
    expect(screen.getByTestId('pickup-sync-single')).toBeOnTheScreen();
    expect(screen.queryByText('Địa chỉ lấy hàng')).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    fetchImpl.mockImplementationOnce(client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404).fetchImpl)
      .mockImplementationOnce(client(response()).fetchImpl).mockImplementationOnce(client(scanned).fetchImpl);
    await fireEvent.press(screen.getByText('Kiểm tra và đồng bộ'));
    expect(await screen.findByText(/Máy chủ đã ghi nhận quét/)).toBeOnTheScreen();
    expect(screen.queryByTestId('pickup-sync-single')).toBeNull();
    expect(screen.queryByText('Kiểm tra và đồng bộ')).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(5);
  });

  it('shows the retry wait on the affected scan without sending on a timer', async () => {
    const { screen, fetchImpl } = await mount(response(), new PickupScanQueue(journal().store));
    await fireEvent.press(screen.getByText('Quét để gửi sau'));
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    mockLabels.mockResolvedValueOnce([label(5)]);
    await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
    await fireEvent.press(await screen.findByText('Hàng đợi quét nhãn'));
    await screen.findByText('Kiểm tra và đồng bộ');
    jest.useFakeTimers();
    try {
      fetchImpl.mockRejectedValueOnce(new TypeError('Network request failed'));
      await fireEvent.press(screen.getByText('Kiểm tra và đồng bộ'));
      const button = () => screen.getByRole('button', { name: /Kiểm tra và đồng bộ.*lượt quét 1/i });
      expect(button()).toBeDisabled();
      expect(screen.getByText(/Có thể thử lại lúc/)).toBeOnTheScreen();
      await fireEvent.press(button());
      await act(async () => { jest.advanceTimersByTime(999); });
      expect(button()).toBeDisabled();
      await act(async () => { jest.advanceTimersByTime(1); });
      expect(button()).toBeEnabled();
      expect(screen.queryByText(/Có thể thử lại lúc/)).toBeNull();
      expect(fetchImpl).toHaveBeenCalledTimes(3);
      fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
      await fireEvent.press(button());
      expect(screen.getByText(/Máy chủ đã ghi nhận quét lúc/)).toBeOnTheScreen();
      expect(fetchImpl).toHaveBeenCalledTimes(4);
    } finally {
      jest.useRealTimers();
    }
  });

  it('keeps the conflict but hides parcel and operation references when sync loses access', async () => {
    const { screen, fetchImpl } = await mount(response(), new PickupScanQueue(journal().store));
    await fireEvent.press(screen.getByText('Quét để gửi sau'));
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    mockLabels.mockResolvedValueOnce([label(5)]);
    await fireEvent.press(screen.getByText('Đọc mã và lưu chờ gửi'));
    await fireEvent.press(await screen.findByText('Hàng đợi quét nhãn'));
    await screen.findByText(/Chờ đồng bộ/);
    fetchImpl.mockImplementationOnce(client(rejected('AUTHORITY_REQUIRED'), 'no-store', '"1"', 403).fetchImpl);
    await fireEvent.press(screen.getByText('Kiểm tra và đồng bộ'));
    await screen.findByText(/chưa có quyền xem/);
    await fireEvent.press(screen.getByText('Hàng đợi quét nhãn'));
    expect(await screen.findByText(/Quyền truy cập đã thay đổi/)).toBeOnTheScreen();
    expect(screen.queryAllByText(/Kiện …|Mã thao tác|Station ·|Địa chỉ lấy hàng/)).toHaveLength(0);
    expect(screen.queryByText('Kiểm tra và đồng bộ')).toBeNull();
    expect(screen.getByText('Tra biên nhận gốc')).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenCalledTimes(3);
  });

  it('requires one unscanned label from the assignment and cleanup before posting', async () => {
    const { screen, fetchImpl } = await mount();
    expect(screen.queryByText('Xác nhận đã lấy')).toBeNull();
    await fireEvent.press(screen.getByText('Quét nhãn lấy hàng'));
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    const capture = () => fireEvent.press(screen.getByText('Chụp để đọc mã'));
    mockLabels.mockResolvedValueOnce([label(4), label(5)]).mockResolvedValueOnce([label(30)])
      .mockResolvedValueOnce([label(4)]).mockResolvedValueOnce([label(5)]).mockResolvedValueOnce([label(5)]);
    await capture();
    expect(await screen.findByText(/Chỉ đưa một nhãn/)).toBeOnTheScreen();
    await capture();
    expect(await screen.findByText(/không thuộc nhiệm vụ/)).toBeOnTheScreen();
    await capture();
    expect(await screen.findByText(/Kiện này đã được quét/)).toBeOnTheScreen();
    mockRemove.mockImplementationOnce(() => { throw new Error('cleanup'); });
    await capture();
    expect(await screen.findByText(/Không xử lý được ảnh/)).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
    await capture();
    expect(await screen.findByText('Đã ghi nhận quét kiện')).toBeOnTheScreen();
    expect(mockRemove).toHaveBeenCalledTimes(5);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    expect(fetchImpl).toHaveBeenLastCalledWith(expect.stringMatching(/\/scans$/),
      expect.objectContaining({ method: 'POST', body: expect.stringContaining(label(5)) }));
    expect(screen.queryByText('Địa chỉ lấy hàng')).toBeNull();
    fetchImpl.mockImplementationOnce(client(full).fetchImpl);
    await fireEvent.press(screen.getByText('Tiếp tục đối chiếu kiện'));
    expect(await screen.findByText('Đã quét 2/2 kiện')).toBeOnTheScreen();
  });

  it.each(['uncheck', 'report', 'reason', 'cancel'])(
    'retires a queued Pickup confirmation immediately on %s before the screen redraws', async change => {
      const collecting = change === 'uncheck' || change === 'report';
      const { screen, fetchImpl } = await mount(collecting ? full : response());
      if (collecting) await fireEvent.press(screen.getByRole('checkbox'));
      else {
        await fireEvent.press(screen.getByText('Báo không lấy được'));
        await fireEvent.press(screen.getByText('Người gửi vắng mặt'));
      }
      const confirm = screen.getByText(collecting ? 'Xác nhận đã lấy' : 'Xác nhận không lấy được hàng');
      const edit = change === 'uncheck' ? screen.getByRole('checkbox')
        : screen.getByText(change === 'report' ? 'Báo không lấy được'
          : change === 'reason' ? 'Người gửi từ chối giao hàng' : 'Hủy báo cáo');
      await act(async () => {
        await fireEvent.press(edit);
        await fireEvent.press(confirm);
      });
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      expect(mockStorage.size).toBe(0);
      expect(mockKey).not.toHaveBeenCalled();
      if (change === 'reason') {
        fetchImpl.mockImplementationOnce(client({ ...base, kind: 'FAIL', reason: 'HANDOVER_REFUSED' }).fetchImpl);
        await fireEvent.press(screen.getByText('Xác nhận không lấy được hàng'));
        expect(await screen.findByText('Đã ghi nhận lấy hàng thất bại')).toBeOnTheScreen();
        expect(fetchImpl).toHaveBeenCalledTimes(3);
        expect(fetchImpl).toHaveBeenLastCalledWith(expect.stringMatching(/\/failures$/),
          expect.objectContaining({ body: '{"reason":"HANDOVER_REFUSED"}' }));
      }
    });

  it('keeps physical confirmation unchecked after two quick taps before redraw', async () => {
    const { screen, fetchImpl } = await mount(full);
    const checkbox = screen.getByRole('checkbox');
    await act(async () => {
      await fireEvent.press(checkbox);
      await fireEvent.press(checkbox);
    });
    expect(screen.getByRole('checkbox')).not.toBeChecked();
    expect(screen.getByText('Xác nhận đã lấy')).toBeDisabled();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('requires a physical confirmation and shows no outcome before the matching receipt', async () => {
    const { screen, fetchImpl } = await mount(full);
    await fireEvent.press(screen.getByText('Xác nhận đã lấy'));
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    await fireEvent.press(screen.getByRole('checkbox'));
    let resolve!: (value: Response) => void;
    fetchImpl.mockImplementationOnce(() => new Promise<Response>(done => { resolve = done; }));
    await fireEvent.press(screen.getByText('Xác nhận đã lấy'));
    expect(await screen.findByText('Đang chờ biên nhận…')).toBeOnTheScreen();
    expect(screen.queryByText('Đã xác nhận lấy hàng')).toBeNull();
    await act(async () => { resolve(await client({ ...base, kind: 'COLLECT' }).fetchImpl()); });
    expect(await screen.findByText('Đã xác nhận lấy hàng')).toBeOnTheScreen();
    expect(screen.queryByText(/đã nhận tại trạm/i)).toBeNull();
    expect(mockStorage.size).toBe(0);
  });

  it('offers receipt lookup when the refreshed COLLECT returns unknown, without claiming a changed assignment', async () => {
    const { screen, fetchImpl, auth } = await mount(full);
    refreshOnce(auth);
    await fireEvent.press(screen.getByRole('checkbox'));
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl)
      .mockImplementationOnce(client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404).fetchImpl);
    await fireEvent.press(screen.getByText('Xác nhận đã lấy'));
    expect(await screen.findByText(/Chưa tìm thấy biên nhận/)).toBeOnTheScreen();
    expect(screen.queryByText('Xác nhận đã lấy')).toBeNull();
    expect(screen.queryByText('Đã xác nhận lấy hàng')).toBeNull();
    expect(mockStorage.size).toBe(1);
    fetchImpl.mockImplementationOnce(client({ ...base, kind: 'COLLECT' }).fetchImpl);
    await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
    expect(await screen.findByText('Đã xác nhận lấy hàng')).toBeOnTheScreen();
    expect(mockStorage.size).toBe(0);
    expect(fetchImpl).toHaveBeenCalledTimes(5);
    for (const i of [4, 5]) expect(fetchImpl).toHaveBeenNthCalledWith(i, expect.stringContaining('/commands/' + base.operationKey),
      expect.objectContaining({ method: 'GET' }));
  });

  it('keeps the unresolved operation without a new POST or address when permission is revoked', async () => {
    const { screen, fetchImpl } = await mount(full);
    await fireEvent.press(screen.getByRole('checkbox'));
    fetchImpl.mockRejectedValueOnce(new Error('reply unavailable'));
    await fireEvent.press(screen.getByText('Xác nhận đã lấy'));
    await screen.findByText(/Chưa xác minh/);
    expect(mockStorage.size).toBe(1);
    fetchImpl.mockImplementationOnce(client({}, 'no-store', '"1"', 403).fetchImpl);
    await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
    expect(await screen.findByText(/chưa có quyền xem/)).toBeOnTheScreen();
    expect(screen.queryByText('Địa chỉ lấy hàng')).toBeNull();
    expect(screen.queryByText('Đã xác nhận lấy hàng')).toBeNull();
    expect(mockStorage.size).toBe(1);
    expect(fetchImpl).toHaveBeenCalledTimes(4);
    expect(fetchImpl).toHaveBeenLastCalledWith(expect.stringContaining('/commands/' + id(11)),
      expect.objectContaining({ method: 'GET' }));
  });

  it.each(['replaced', 'revoked'])('releases a %s assignment only after a definitive lookup and reloads without reposting', async state => {
    const { screen, fetchImpl } = await mount({ ...response(), parcels: response().parcels.map(p => ({ ...p, scanId: null })) });
    await fireEvent.press(screen.getByText('Quét nhãn lấy hàng'));
    await fireEvent(screen.getByTestId('pickup-camera'), 'cameraReady');
    mockLabels.mockResolvedValueOnce([label(4)]);
    fetchImpl.mockRejectedValueOnce(new Error('lost reply'));
    await fireEvent.press(screen.getByText('Chụp để đọc mã'));
    await screen.findByText(/Chưa xác minh/);
    expect(mockStorage.size).toBe(1);
    const closed = { code: 'STATE_CONFLICT', message: 'Request rejected.', requestId: id(24) };
    fetchImpl.mockImplementationOnce(client(closed, 'no-store', '"1"', 409).fetchImpl);
    await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
    expect(await screen.findByText(/thao tác trước chưa được ghi nhận/)).toBeOnTheScreen();
    expect(screen.queryByText('Địa chỉ lấy hàng')).toBeNull();
    expect(screen.queryByText('Đã ghi nhận quét kiện')).toBeNull();
    expect(fetchImpl).toHaveBeenLastCalledWith(expect.stringContaining('/commands/' + id(11)),
      expect.objectContaining({ method: 'GET' }));
    expect(mockStorage.size).toBe(0);
    fetchImpl.mockImplementationOnce(client({ ...page, items: state === 'revoked' ? [] : [{ ...selected, assignmentId: id(88) }] }).fetchImpl);
    await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
    if (state === 'revoked') {
      await screen.findByText('Bạn chưa có nhiệm vụ lấy hàng đang mở.');
      expect(screen.queryByText('Xem nhiệm vụ')).toBeNull();
      expect(screen.queryByText('Địa chỉ lấy hàng')).toBeNull();
    } else expect(await screen.findByText('Xem nhiệm vụ')).toBeEnabled();
    expect(fetchImpl).toHaveBeenCalledTimes(5);
    expect(mockKey).toHaveBeenCalledTimes(1);
  });

  it('preserves failure reason and key across unknown lookup with no automatic resubmission', async () => {
    const { screen, fetchImpl } = await mount();
    const reason = 'Người gửi vắng mặt';
    await fireEvent.press(screen.getByText('Báo không lấy được'));
    await fireEvent.press(screen.getByText(reason));
    fetchImpl.mockRejectedValueOnce(new Error('lost reply'));
    await fireEvent.press(screen.getByText('Xác nhận không lấy được hàng'));
    await screen.findByText(/Chưa xác minh/);
    expect(mockStorage.size).toBe(1);
    const unknown = client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404).fetchImpl;
    fetchImpl.mockImplementationOnce(unknown);
    await fireEvent.press(screen.getByText('Tải lại danh sách lấy hàng'));
    expect(await screen.findByText(/Chưa tìm thấy biên nhận cho phân công/)).toBeOnTheScreen();
    fetchImpl.mockImplementationOnce(unknown).mockImplementationOnce(client(response()).fetchImpl);
    await fireEvent.press(screen.getByText('Xem nhiệm vụ'));
    expect(await screen.findByText(reason)).toBeOnTheScreen();
    expect(screen.queryByText('Quét nhãn lấy hàng')).toBeNull();
    expect(mockKey).toHaveBeenCalledTimes(1);
    expect(fetchImpl).toHaveBeenCalledTimes(7);
    fetchImpl.mockImplementationOnce(client({ ...base, kind: 'FAIL', reason: 'SENDER_ABSENT' }).fetchImpl);
    await fireEvent.press(screen.getByText('Gửi lại báo cáo chưa lấy được hàng'));
    expect(await screen.findByText('Đã ghi nhận lấy hàng thất bại')).toBeOnTheScreen();
    expect(mockKey).toHaveBeenCalledTimes(1);
    expect(fetchImpl.mock.calls[7]).toEqual(fetchImpl.mock.calls[2]);
    expect(mockStorage.size).toBe(0);
  });
});

describe('CUR-08.a · team workload', () => {

  const task = { assignmentId: id(77), parcelCount: 2, slot: selected.slot };
  const first = { displayName: 'Lan', openCount: 1, overdueCount: 1, tasks: [task] };
  const second = { displayName: 'Mai', openCount: 0, overdueCount: 0, tasks: [] };
  const team = { teamCode: 'T-1', openCount: 1, overdueCount: 1, members: [first, second] };
  const setup = (body: unknown = team, cache = 'no-store') => {
    const { api, fetchImpl } = client(body, cache);
    const auth = session();
    const service = new CourierPickupService(api, auth, false, undefined, false, true, false);
    const home = () => <HomeScreen sessionManager={auth as unknown as CourierAuthSessionManager}
      sites={auth.getSnapshot().sites} subject={auth.getSnapshot().subject} pickup={service} />;
    return { api, auth, service, home, fetchImpl };
  };

  it('keeps team data hidden when focus returns before the app is active', async () => {
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    try {
      const { home, fetchImpl } = setup();
      const screen = await render(home());
      await fireEvent.press(screen.getByRole('tab', { name: 'Đội lấy hàng' }));
      await screen.findByText('Lan');
      const event = (type: 'blur' | 'focus' | 'change') =>
        listeners.mock.calls.find(([name]) => name === type)![1];
      await act(async () => { event('change')('background'); event('focus')('active'); });
      await fireEvent.press(screen.getByText('Station · A'));
      expect(fetchImpl).toHaveBeenCalledTimes(1);
      expect(screen.queryByText('Lan')).toBeNull();
      await act(async () => { event('change')('active'); });
      expect(fetchImpl).toHaveBeenCalledTimes(1);
      await fireEvent.press(screen.getByText('Station · A'));
      await screen.findByText('Lan');
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await screen.unmount();
    } finally { if (!existingMock) listeners.mockRestore(); }
  });

  it('blocks a queued station press while obscured and ignores the old response even after focus returns', async () => {
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    try {
      const { home, fetchImpl } = setup();
      let resolve!: (value: Response) => void;
      const pending = new Promise<Response>(done => { resolve = done; });
      fetchImpl.mockImplementationOnce(() => pending);
      const screen = await render(home());
      await fireEvent.press(screen.getByRole('tab', { name: 'Đội lấy hàng' }));
      await screen.findByText('Đang kiểm tra ca làm việc…');
      const event = (type: 'blur' | 'focus' | 'change') =>
        listeners.mock.calls.find(([name]) => name === type)![1];
      await act(async () => { event('blur')('active'); event('change')('active'); });
      await fireEvent.press(screen.getByText('Station · A'));
      expect(fetchImpl).toHaveBeenCalledTimes(1);
      await act(async () => { event('focus')('active'); resolve(await client(team).fetchImpl()); });
      expect(screen.queryAllByText(/Đội T-1|Lan|Mai|Phân công|quá hạn/)).toHaveLength(0);
      expect(fetchImpl).toHaveBeenCalledTimes(1);
      fetchImpl.mockImplementationOnce(client(rejected('AUTHORITY_REQUIRED'), 'no-store', '"1"', 403).fetchImpl);
      await fireEvent.press(screen.getByText('Station · A'));
      await screen.findByText(/không có quyền xem đội/);
      expect(screen.queryAllByText(/Đội T-1|Lan|Mai|Phân công|quá hạn/)).toHaveLength(0);
      expect(fetchImpl).toHaveBeenCalledTimes(2);
      await screen.unmount();
    } finally { if (!existingMock) listeners.mockRestore(); }
  });

  it('ignores a delayed Station choice after Android blurs and refocuses in the same turn', async () => {
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    try {
      const { home, auth, fetchImpl } = setup();
      const prior = auth.getSnapshot();
      auth.replace({ ...prior, sites: [...prior.sites, { ...prior.sites[0], id: id(9), name: 'Second', code: 'B' }] });
      const screen = await render(home());
      await fireEvent.press(screen.getByRole('tab', { name: 'Đội lấy hàng' }));
      const oldStation = screen.getByText('Station · A');
      const event = (type: 'blur' | 'focus') => listeners.mock.calls.find(([name]) => name === type)![1];
      await act(async () => {
        event('blur')('active');
        event('focus')('active');
        await fireEvent.press(oldStation);
      });
      expect(fetchImpl).not.toHaveBeenCalled();
      expect(screen.queryByText('Lan')).toBeNull();
      await fireEvent.press(screen.getByText('Second · B'));
      await screen.findByText('Đội T-1 · Second');
      expect(fetchImpl).toHaveBeenCalledTimes(1);
      expect(fetchImpl).toHaveBeenCalledWith(expect.stringContaining('stationId=' + id(9)), expect.anything());
      await screen.unmount();
    } finally { if (!existingMock) listeners.mockRestore(); }
  });

  it('removes visible team rows on transient authorization changes until explicitly reloaded', async () => {
    const { home, auth, fetchImpl } = setup();
    const screen = await render(home());
    await fireEvent.press(screen.getByRole('tab', { name: 'Đội lấy hàng' }));
    await screen.findByText('Lan');
    const current = auth.getSnapshot();
    const oldReload = screen.getByText('Tải lại công việc');
    await act(async () => {
      auth.replace({ ...current, subject: { ...current.subject!, securityVersion: 2 } });
      auth.replace(current);
      await fireEvent.press(oldReload);
    });
    expect(screen.queryByText('Lan')).toBeNull();
    expect(screen.queryByText('Mai')).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    await fireEvent.press(screen.getByText('Station · A'));
    await screen.findByText('Lan');
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    await screen.unmount();
    expect(auth.listeners.size).toBe(0);
  });

  it.each([401, 403])('clears a populated team on HTTP %i with the session manager', async status => {
    const { api, fetchImpl } = client(team);
    const { manager, refresh } = await rotatingSession(api);
    const service = new CourierPickupService(api, manager, false, undefined, false, true, false);
    const { sites, subject } = manager.getSnapshot();
    const screen = await render(<HomeScreen sessionManager={manager} sites={sites} subject={subject} pickup={service} />);
    await fireEvent.press(screen.getByRole('tab', { name: 'Đội lấy hàng' }));
    await screen.findByText('Phân công ' + task.assignmentId);
    expect(screen.getByText('Lan')).toBeOnTheScreen();
    const code = status === 401 ? 'SESSION_INVALID' : 'AUTHORITY_REQUIRED';
    fetchImpl.mockImplementationOnce(client(rejected(code), 'no-store', '"1"', status).fetchImpl);
    if (status === 401) refresh.mockRejectedValueOnce(new CourierApiError({ status, code, fromHttpResponse: true }));
    await fireEvent.press(screen.getByText('Tải lại công việc'));
    if (status === 403) await screen.findByText(/không có quyền xem đội/);
    expect(screen.queryAllByText(/Đội T-1|Lan|Mai|Phân công|quá hạn/)).toHaveLength(0);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(refresh).toHaveBeenCalledTimes(status === 401 ? 1 : 0);
    expect(manager.getSnapshot().status).toBe(status === 401 ? 'UNAUTHENTICATED' : 'AUTHENTICATED');
    await screen.unmount();
  });

  it('opens on demand, filters server totals and removes all rows on a late access denial', async () => {
    const { home, fetchImpl } = setup();
    const screen = await render(home());
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(screen.queryByRole('tab', { name: 'Lấy hàng' })).toBeNull();
    await fireEvent.press(screen.getByRole('tab', { name: 'Đội lấy hàng' }));
    await screen.findByText('Đội T-1 · Station');
    expect(fetchImpl).toHaveBeenCalledWith('https://native.example.test/api/v1/courier/pickup-team?stationId=' + id(2),
      expect.objectContaining({ method: 'GET', credentials: 'omit', headers: expect.objectContaining({ 'Cache-Control': 'no-store' }) }));
    expect(screen.getByText('Mai')).toBeOnTheScreen();
    expect(screen.getByText('Phân công ' + id(77))).toBeOnTheScreen();
    expect(screen.queryByText(/Quét nhãn|Địa chỉ|Báo không lấy|Xác nhận đã lấy|Hàng đợi/)).toBeNull();
    await fireEvent.press(screen.getByText('Chỉ xem người có việc quá hạn'));
    expect(screen.queryByText('Mai')).toBeNull();
    expect(screen.getByText('Lan')).toBeOnTheScreen();
    await fireEvent.press(screen.getByText('Xem cả đội'));
    expect(screen.getByText('Mai')).toBeOnTheScreen();
    fetchImpl.mockImplementationOnce(client(rejected('AUTHORITY_REQUIRED'), 'no-store', '"1"', 403).fetchImpl);
    await fireEvent.press(screen.getByText('Tải lại công việc'));
    await screen.findByText(/không có quyền xem đội/);
    expect(screen.queryAllByText(/Đội T-1|Lan|Mai|Phân công|quá hạn/)).toHaveLength(0);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('supports separate Stations and a real empty team workload without carrying over previous rows', async () => {
    const { home, fetchImpl, auth } = setup();
    const prior = auth.getSnapshot();
    auth.replace({ ...prior, sites: [...prior.sites, { ...prior.sites[0], id: id(9), name: 'Second', code: 'B' }] });
    const screen = await render(home());
    await fireEvent.press(screen.getByRole('tab', { name: 'Đội lấy hàng' }));
    expect(fetchImpl).not.toHaveBeenCalled();
    await fireEvent.press(screen.getByText('Station · A'));
    await screen.findByText('Lan');
    await fireEvent.press(screen.getByText('Đổi trạm'));
    expect(screen.queryByText('Lan')).toBeNull();
    fetchImpl.mockImplementationOnce(client({ teamCode: 'T-2', members: [second], openCount: 0, overdueCount: 0 }).fetchImpl);
    await fireEvent.press(screen.getByText('Second · B'));
    await screen.findByText('Đội T-2 · Second');
    expect(screen.getByText(/chưa có việc lấy hàng đang mở/)).toBeOnTheScreen();
    expect(fetchImpl).toHaveBeenLastCalledWith(expect.stringContaining('stationId=' + id(9)), expect.anything());
    expect(screen.queryByText('Lan')).toBeNull();
  });

  it('checks exact response, stable counts, duplicate assignments, time and privacy', async () => {
    for (const bad of [{ ...team, leader: id(12) }, { ...team, members: [] }, { ...team, overdueCount: 0 },
      { ...team, openCount: 2 }, { ...team, members: [{ ...first, displayName: ' ' }] },
      { ...team, members: [{ ...first, courierId: id(31) }] },
      { ...team, members: [{ ...first, tasks: [{ ...task, address: 'private' }] }] },
      { ...team, members: [{ ...first, tasks: [{ ...task, parcelCount: -1 }] }] },
      { ...team, members: [{ ...first, tasks: [{ ...task, slot: { ...task.slot, end: task.slot.start } }] }] },
      { ...team, openCount: 2, overdueCount: 2, members: [first, first] }])
      await expect(setup(bad).service.team(id(2))).rejects.toMatchObject({ status: 502 });
    await expect(setup(team, 'public,no-store').service.team(id(2))).rejects.toMatchObject({ status: 502 });
    const same = { ...team, members: [first, { ...second, displayName: 'Lan' }] };
    await expect(setup(same).service.team(id(2))).resolves.toEqual(same);
  });

  it('denies stale responses even if access is restored before the request resolves', async () => {
    const { auth, service, api, fetchImpl } = setup();
    await expect(new CourierPickupService(api, auth).team(id(2))).rejects.toMatchObject({ status: 503 });
    await expect(service.team(id(55))).rejects.toMatchObject({ status: 403 });
    expect(fetchImpl).not.toHaveBeenCalled();
    const before = auth.getSnapshot();
    const previous = service.team(id(2));
    auth.replace({ ...before, sites: [] });
    auth.replace(before);
    await expect(previous).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(auth.listeners.size).toBe(0);
  });
});

describe('CUR-05 personal handovers', () => {
  const row = { assignmentId: id(1), assignmentVersion: 2, stationId: id(2), parcelIds: [id(4), id(5)],
    collectedAt: '2026-12-16T03:01:00.000987Z', receiptId: null, receivedAt: null };
  const pending = { stationId: id(2), state: 'PENDING', items: [row], nextAfter: null };
  const received = { ...row, receiptId: id(11), receivedAt: '2026-12-16T03:05:00.112233Z' };
  const history = { ...pending, state: 'RECEIVED', items: [received] };
  const create = (body: unknown, cache = 'no-store') => {
    const { api, fetchImpl } = client(body, cache);
    const auth = session();
    return { api, auth, fetchImpl, service: new CourierPickupService(api, auth, false, undefined, true) };
  };

  it('reopens a completed assignment outside the open list and only shows a confirmed Station receipt', async () => {
    const { service, auth, fetchImpl } = create({ items: [], nextAfter: null });
    const screen = await render(<CourierPickupPanel service={service} sites={auth.getSnapshot().sites} />);
    fetchImpl.mockImplementationOnce(client(pending).fetchImpl);
    await fireEvent.press(await screen.findByText('Bàn giao tại trạm'));
    await screen.findByText('Chờ trạm tiếp nhận');
    expect(fetchImpl).toHaveBeenLastCalledWith('https://native.example.test/api/v1/courier/pickup-assignments/handovers'
      + '?stationId=' + id(2) + '&state=PENDING&limit=10', expect.objectContaining({ method: 'GET', credentials: 'omit' }));
    expect(screen.getByText('Kiện 2 · ' + id(5))).toBeOnTheScreen();
    expect(screen.queryByTestId('pickup-station')).toBeNull();
    await fireEvent.press(screen.getByTestId('pickup-reconcile-' + row.assignmentId));
    expect(screen.getByTestId('pickup-station')).toHaveTextContent('Mã trạm ' + row.stationId);
    expect(screen.getByTestId('pickup-collected')).toHaveTextContent('Lấy hàng ' + row.collectedAt);
    expect(screen.getByTestId('pickup-waiting')).toBeOnTheScreen();
    expect(screen.queryByTestId('pickup-received')).toBeNull();
    expect(screen.queryByText('Biên nhận ' + id(11))).toBeNull();
    fetchImpl.mockImplementationOnce(client(history).fetchImpl);
    await fireEvent.press(screen.getByText('Xem biên nhận của trạm'));
    await screen.findByText('Biên nhận ' + id(11));
    expect(screen.queryByTestId('pickup-waiting')).toBeNull();
    await fireEvent.press(screen.getByTestId('pickup-reconcile-' + row.assignmentId));
    expect(screen.getByTestId('pickup-received')).toHaveTextContent('Trạm nhận ' + received.receivedAt);
    expect(screen.queryByText('Địa chỉ lấy hàng')).toBeNull();
    fetchImpl.mockImplementationOnce(client({}, 'no-store', '"1"', 503).fetchImpl);
    await fireEvent.press(screen.getByText('Làm mới'));
    await screen.findByText(/Chưa xác minh được bàn giao/);
    expect(screen.queryByTestId('pickup-received')).toBeNull();
    expect(screen.queryByText('Biên nhận ' + id(11))).toBeNull();
    expect(screen.queryByText('Chưa có biên nhận tại trạm này.')).toBeNull();
  });

  it('rejects foreign, partial, extra, cached and stale projections including empty pages', async () => {
    for (const bad of [{ ...pending, stationId: id(9), items: [] }, { ...pending, nextAfter: id(1) },
      { ...pending, items: [row, row] }, { ...pending, items: [received] }, history,
      ...[{ receiptId: id(8) }, { receivedAt: received.receivedAt }, { stationId: id(9) }, { assignmentVersion: 0 },
        { parcelIds: [] }, { parcelIds: [id(4), id(4)] }, { proofId: id(6) }, { pickupAddress: 'private' }]
        .map(change => ({ ...pending, items: [{ ...row, ...change }] }))]) {
      await expect(create(bad).service.handovers(id(2), 'PENDING')).rejects.toMatchObject({ status: 502 });
    }
    await expect(create(pending).service.handovers(id(2), 'RECEIVED')).rejects.toMatchObject({ status: 502 });
    const early = { ...history, items: [{ ...received, receivedAt: '2026-12-16T03:01:00.000986Z' }] };
    await expect(create(early).service.handovers(id(2), 'RECEIVED')).rejects.toMatchObject({ status: 502 });
    await expect(create(pending).service.handovers(id(2), 'PENDING', id(1))).rejects.toMatchObject({ status: 502 });
    await expect(create(history, 'public, no-store').service.handovers(id(2), 'RECEIVED')).rejects.toMatchObject({ status: 502 });
    const { service, auth, api, fetchImpl } = create(history);
    await expect(new CourierPickupService(api, auth).handovers(id(2), 'RECEIVED')).rejects.toMatchObject({ status: 503 });
    await expect(service.handovers(id(9), 'RECEIVED')).rejects.toMatchObject({ status: 403 });
    expect(fetchImpl).not.toHaveBeenCalled();
    const read = service.handovers(id(2), 'RECEIVED');
    auth.replace({ ...auth.getSnapshot(), sites: [] });
    await expect(read).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
  });
});

describe('CUR-05 assigned tasks', () => {
  const second = { ...selected, assignmentId: id(10) };

  it('pages only open work and does not request a detail or transmit a Station filter', async () => {
    const page = { items: [second], nextAfter: id(10) };
    const { api, fetchImpl } = client(page);
    const service = new CourierPickupService(api, session());
    await expect(service.list(id(1), 1)).resolves.toEqual(page);
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(fetchImpl).toHaveBeenCalledWith('https://native.example.test/api/v1/courier/pickup-assignments?limit=1&after=' + id(1),
      expect.objectContaining({ method: 'GET', credentials: 'omit' }));
    const empty = { items: [], nextAfter: null };
    await expect(new CourierPickupService(client(empty).api, session()).list()).resolves.toEqual(empty);
  });

  it('rejects unsolicited address data, duplicates, reordering, partial cursors and stale rows', async () => {
    for (const page of [{ items: [response()], nextAfter: null }, { items: [selected, selected], nextAfter: null },
      { items: [second, selected], nextAfter: null }, { items: [selected], nextAfter: id(1) },
      { items: [selected, second], nextAfter: id(1) }, { items: [{ ...selected, state: 'FAIL' }], nextAfter: null }]) {
      await expect(new CourierPickupService(client(page).api, session()).list(undefined, 2)).rejects.toMatchObject({ status: 502 });
    }
    const { api } = client({ items: [selected], nextAfter: null });
    await expect(new CourierPickupService(api, session()).list(id(1))).rejects.toMatchObject({ status: 502 });
  });

  it('does not expose data across a Station switch and never turns denial into an empty list', async () => {
    const auth = session(), before = auth.getSnapshot();
    const { api } = client({ items: [selected], nextAfter: null });
    const service = new CourierPickupService(api, auth);
    const loading = service.list();
    auth.replace({ ...before, sites: [] });
    auth.replace(before);
    await expect(loading).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    const foreign = client({ items: [{ ...selected, stationId: id(9) }], nextAfter: null });
    await expect(new CourierPickupService(foreign.api, auth).list()).rejects.toMatchObject({ status: 403 });
    const denied = client({ code: 'AUTHORITY_REQUIRED' }, 'no-store', '"1"', 403);
    await expect(new CourierPickupService(denied.api, auth).list()).rejects.toMatchObject({ code: 'PICKUP_TASK_FORBIDDEN' });
  });

  it('refuses invalid parameters, missing source and cacheable responses', async () => {
    const { api, fetchImpl, json } = client({ items: [], nextAfter: null }, 'private');
    const service = new CourierPickupService(api, session());
    await expect(service.list('../')).rejects.toMatchObject({ status: 400 });
    await expect(service.list(undefined, 51)).rejects.toMatchObject({ status: 400 });
    expect(fetchImpl).not.toHaveBeenCalled();
    await expect(service.list()).rejects.toMatchObject({ status: 502 });
    expect(json).not.toHaveBeenCalled();
    await expect(new CourierPickupService({}, session()).list()).rejects.toMatchObject({ status: 503 });
  });
});

describe('CUR-05 private detail', () => {
  it('reads an explicit assignment without a cookie, body, local cache or address in the request', async () => {
    const { api, fetchImpl } = client(response(), 'private, no-store');
    const auth = session();
    const service = new CourierPickupService(api, auth);
    for (let i = 0; i < 2; i++) expect(await service.detail(selected)).toEqual(response());
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(fetchImpl).toHaveBeenCalledWith(`https://native.example.test/api/v1/courier/pickup-assignments/${id(1)}`,
      { method: 'GET', credentials: 'omit', redirect: 'error', headers: { Accept: 'application/json', Authorization: 'Bearer test-access', 'Cache-Control': 'no-store' } });
    expect(auth.listeners.size).toBe(0);
    expect(validPickupSelection(response())).toBe(false);
  });

  it('requires a matching strong ETag and a no-store response before reading private data', async () => {
    for (const [cache, tag] of [['no-cache', '"1"'], ['x-no-store', '"1"'], ['no-store', 'W/"1"'], ['no-store', '"2"']]) {
      const { api, json } = client(response(), cache, tag);
      await expect(api.getCourierPickupDetail!('access', selected)).rejects.toMatchObject({ status: 502 });
      expect(json).not.toHaveBeenCalled();
    }
  });

  it('binds the whole open selection and refuses extra fields and contact data', () => {
    const base = response();
    for (const changed of [{ assignmentId: id(10) }, { assignmentVersion: 2 }, { stationId: id(20) }, { state: 'COLLECT' },
      { state: 'FAIL' }, { slot: { ...selected.slot, zone: 'UTC' } }, { parcelCount: 1 }, { phone: 'private' },
      { pickupAddress: null }, { pickupAddress: { ...base.pickupAddress, name: 'private' } },
      { pickupAddress: { ...base.pickupAddress, locality: ' leading' } },
      { pickupAddress: { ...base.pickupAddress, addressLine: 'x'.repeat(501) } },
      { pickupAddress: { ...base.pickupAddress, administrativeArea: 'invalid\ntext' } }]) {
      expect(() => parsePickupDetail({ ...base, ...changed }, selected)).toThrow('INVALID_PICKUP_RESPONSE');
    }
  });

  it('rejects a partial set, repeated parcel or scan, and raw labels in the response', () => {
    const base = response(), [left, right] = base.parcels;
    for (const parcels of [[left], [left, left], [left, { ...right, scanId: left.scanId }],
      [left, { ...right, barcode: 'private' }], [left, { ...right, scanId: '' }]]) {
      expect(() => parsePickupDetail({ ...base, parcels }, selected)).toThrow('INVALID_PICKUP_RESPONSE');
    }
  });

  it('never sends an invalid selection or requests work from outside the current Station', async () => {
    const { api, fetchImpl } = client(response());
    const auth = session(), service = new CourierPickupService(api, auth);
    for (const bad of [response(), { ...selected, assignmentId: '../other' },
      { ...selected, slot: { ...selected.slot, end: selected.slot.start } }]) {
      await expect(service.detail(bad)).rejects.toMatchObject({ status: 400 });
    }
    auth.replace({ ...auth.getSnapshot(), sites: [] });
    await expect(service.detail(selected)).rejects.toMatchObject({ status: 403 });
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('drops late responses across a change and restoration of the session or scope', async () => {
    const auth = session(), initial = auth.getSnapshot();
    for (const change of [{ sites: [] }, { accountId: id(8) }, { subject: { ...initial.subject!, securityVersion: 2 } },
      { sites: [{ ...initial.sites[0], version: 2 }] }, { status: 'SIGNING_OUT' as const }]) {
      const service = new CourierPickupService(client(response()).api, auth);
      const pending = service.detail(selected);
      auth.replace({ ...initial, ...change });
      auth.replace(initial);
      await expect(pending).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
      expect(auth.listeners.size).toBe(0);
    }
  });

  it('dismissal, supersession and disposal prevent a late address from reopening detail', async () => {
    const auth = session(), service = new CourierPickupService(client(response()).api, auth);
    const old = service.detail(selected);
    const current = service.detail(selected);
    await expect(old).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    await expect(current).resolves.toEqual(response());
    const closing = service.detail(selected);
    service.dismiss();
    await expect(closing).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    const final = service.detail(selected);
    service.dispose();
    await expect(final).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(auth.listeners.size).toBe(0);
  });

  it('preserves denial, missing and unavailable outcomes without serving a previous detail', async () => {
    for (const status of [401, 403, 404, 503]) {
      const { api } = client({ code: status === 403 ? 'AUTHORITY_REQUIRED' : 'DENIED' }, 'no-store', '"1"', status);
      const auth = session();
      await expect(new CourierPickupService(api, auth).detail(selected)).rejects.toMatchObject({
        status, code: status === 403 ? 'PICKUP_TASK_FORBIDDEN' : 'DENIED' });
      expect(auth.listeners.size).toBe(0);
    }
  });
});

describe('CUR-05 command receipts', () => {
  const path = 'https://native.example.test/api/v1/courier/pickup-assignments/' + id(1);
  const base = { operationKey: id(11), assignmentId: id(1), assignmentVersion: 1 };
  const recordedAt = '2026-12-16T01:05:00Z';
  const scan = { ...base, kind: 'SCAN', parcelId: id(5) } as const;
  const scanInput = { kind: 'SCAN', body: { parcelId: id(5), shipmentId: id(3), barcode: 'AP-P-' + id(5).replace(/-/g, '') } } as const;
  const scanned = { ...scan, recordedAt, scanId: id(8) };
  const collect = { ...base, kind: 'COLLECT' } as const;
  const failure = { ...base, kind: 'FAIL', reason: 'INACCESSIBLE' } as const;

  it('checks server receipt times against the selected slot at nanosecond precision', async () => {
    const slot = { ...selected.slot, start: '2026-12-16T01:00:00.000000100Z', end: '2026-12-16T02:00:00.000000100Z' };
    const task = { ...selected, slot };
    for (const at of [slot.start, '2026-12-16T02:00:00.000000099Z']) {
      const receipt = { ...scanned, recordedAt: at };
      const service = new CourierPickupService(client(receipt).api, session());
      await expect(service.recover(task, scan)).resolves.toEqual(receipt);
    }
    for (const at of ['2026-12-16T01:00:00.000000099Z', slot.end]) {
      const service = new CourierPickupService(client({ ...scanned, recordedAt: at }).api, session());
      await expect(service.recover(task, scan)).rejects.toMatchObject({ status: 502 });
    }
  });

  it.each(['SCAN', 'COLLECT', 'FAIL'] as const)('keeps an out-of-slot %s pending until the original receipt matches', async kind => {
    const receipt = kind === 'SCAN' ? scanned : { ...(kind === 'COLLECT' ? collect : failure), recordedAt };
    const { api, fetchImpl } = client(receipt);
    const invalid = client({ ...receipt, recordedAt: selected.slot.end });
    fetchImpl.mockImplementationOnce(invalid.fetchImpl).mockImplementationOnce(invalid.fetchImpl);
    const service = new CourierPickupService(api, session(), true);
    const detail = response();
    if (kind === 'COLLECT') detail.parcels[1].scanId = id(8);
    const command = kind === 'SCAN' ? scanInput : kind === 'COLLECT'
      ? { kind, body: { received: true as const, scanIds: [id(6), id(8)] } }
      : { kind, body: { reason: failure.reason } };
    await expect(service.perform(selected, detail, command, false)).rejects.toMatchObject({ status: 502 });
    await expect(service.recoverPending()).rejects.toMatchObject({ status: 502 });
    expect(mockStorage.size).toBe(1);
    await expect(service.recoverPending()).resolves.toEqual(receipt);
    expect(mockStorage.size).toBe(0);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    expect(fetchImpl).toHaveBeenNthCalledWith(1, expect.any(String), expect.objectContaining({ method: 'POST' }));
    for (const call of [2, 3]) expect(fetchImpl).toHaveBeenNthCalledWith(call, path + '/commands/' + base.operationKey,
      expect.objectContaining({ method: 'GET' }));
  });

  it('checks the original slot on a renewed token before retiring a scan', async () => {
    const { api, fetchImpl } = client(scanned);
    const { manager, refresh } = await rotatingSession(api);
    const service = new CourierPickupService(api, manager, true);
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl)
      .mockImplementationOnce(client({ ...scanned, recordedAt: selected.slot.end }).fetchImpl);
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ status: 502 });
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(mockStorage.size).toBe(1);
    await expect(service.recoverPending()).resolves.toEqual(scanned);
    expect(mockStorage.size).toBe(0);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    for (const call of [2, 3]) expect(fetchImpl).toHaveBeenNthCalledWith(call, path + '/commands/' + scan.operationKey,
      expect.objectContaining({ method: 'GET', headers: expect.objectContaining({ Authorization: 'Bearer renewed' }) }));
  });

  it('keeps the original scan pending across a redirected POST and a misplaced lookup 404', async () => {
    const { api, fetchImpl, json } = client(scanned);
    const wrong = client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404);
    const posted = await fetchImpl();
    const missing = await wrong.fetchImpl();
    fetchImpl.mockClear().mockResolvedValueOnce({ ...posted, redirected: true, url: path + '/scans' })
      .mockResolvedValueOnce({ ...missing, url: path + '/commands/' + id(12) });
    const service = new CourierPickupService(api, session());
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ status: 502 });
    expect(json).not.toHaveBeenCalled();
    await expect(service.recoverPending()).rejects.toMatchObject({ status: 502 });
    expect(wrong.json).not.toHaveBeenCalled();
    expect(mockStorage.size).toBe(1);
    await expect(service.recoverPending()).resolves.toEqual(scanned);
    expect(mockStorage.size).toBe(0);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    expect(fetchImpl).toHaveBeenNthCalledWith(1, path + '/scans',
      expect.objectContaining({ method: 'POST', redirect: 'error' }));
    for (const call of [2, 3]) expect(fetchImpl).toHaveBeenNthCalledWith(call, path + '/commands/' + id(11),
      expect.objectContaining({ method: 'GET', redirect: 'error' }));
  });

  it.each(['', path + '?other'])('rejects an unbound task response before reading the Pickup address %#', async url => {
    const { api, fetchImpl, json } = client(response());
    fetchImpl.mockResolvedValueOnce({ ...await fetchImpl(), url });
    await expect(api.getCourierPickupDetail!('test-access', selected)).rejects.toMatchObject({ status: 502 });
    expect(json).not.toHaveBeenCalled();
  });

  it('persists before POST and resolves a lost reply after restart without loading private detail', async () => {
    const { api, fetchImpl } = client(scanned);
    fetchImpl.mockImplementationOnce(async () => {
      expect(mockStorage.size).toBe(1);
      throw new TypeError('connection lost');
    });
    const first = new CourierPickupService(api, session());
    await expect(first.submit(selected, response(), scan, scanInput)).rejects.toThrow('connection lost');
    first.dispose();
    const [raw] = [...mockStorage.values()];
    expect(JSON.parse(raw).lookup).toEqual(scan);
    expect(raw).not.toMatch(/Synthetic|address|barcode|AP-P-|test-access|token|shipmentId/i);
    expect(SecureStore.setItemAsync).toHaveBeenCalledWith(expect.any(String), raw, { keychainAccessible: 'device' });
    const restart = new CourierPickupService(api, session());
    await expect(restart.recoverPending()).resolves.toEqual(scanned);
    await expect(restart.recoverPending()).resolves.toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + id(11), expect.objectContaining({ method: 'GET' }));
    expect(mockStorage.size).toBe(0);
  });

  it('retains unknown keys and only allows an explicit retry of the exact original intent', async () => {
    const missing = client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404);
    const initial = new CourierPickupService(missing.api, session());
    await expect(initial.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ status: 404 });
    const service = new CourierPickupService(missing.api, session());
    await expect(service.retry(selected, response(), scanInput)).rejects.toThrow('PICKUP_RECOVERY_REQUIRED');
    await expect(service.submit(selected, response(), { ...scan, operationKey: id(21) }, scanInput))
      .rejects.toThrow('PICKUP_RECOVERY_REQUIRED');
    await expect(service.recoverPending()).rejects.toMatchObject({ code: 'PICKUP_OUTCOME_UNKNOWN' });
    const other = { ...response(), shipmentId: id(21) };
    await expect(service.retry(selected, other, { kind: 'SCAN', body: { ...scanInput.body, shipmentId: id(21) } }))
      .rejects.toThrow('PICKUP_PENDING_CHANGED');
    expect(missing.fetchImpl).toHaveBeenCalledTimes(2);
    await expect(service.recoverPending()).rejects.toMatchObject({ code: 'PICKUP_OUTCOME_UNKNOWN' });
    missing.fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
    await expect(service.retry(selected, response(), scanInput)).resolves.toEqual(scanned);
    expect(missing.fetchImpl).toHaveBeenLastCalledWith(path + '/scans', expect.objectContaining({
      method: 'POST', headers: expect.objectContaining({ 'Idempotency-Key': id(11) }),
    }));
    expect(mockStorage.size).toBe(0);
  });

  it('refuses another account or origin and never clears on revoked access or malformed receipt', async () => {
    const { api, fetchImpl } = client({ ...scanned, operationKey: id(80) });
    await expect(new CourierPickupService(api, session()).submit(selected, response(), scan, scanInput))
      .rejects.toMatchObject({ status: 502 });
    const auth = session(), current = auth.getSnapshot();
    auth.replace({ ...current, accountId: id(80), subject: { ...current.subject!, accountId: id(80) } });
    await expect(new CourierPickupService(api, auth).recoverPending()).resolves.toBeNull();
    await expect(new CourierPickupService({ ...api, origin: 'https://other.example.test' }, session()).recoverPending()).resolves.toBeNull();
    auth.replace({ ...current, sites: [] });
    await expect(new CourierPickupService(api, auth).recoverPending()).rejects.toMatchObject({ status: 403 });
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    const denied = client({ code: 'AUTHORITY_REQUIRED' }, 'no-store', '"1"', 403);
    await expect(new CourierPickupService(denied.api, session()).recoverPending()).rejects.toMatchObject({ status: 403 });
    await expect(new CourierPickupService(api, session()).recoverPending()).rejects.toMatchObject({ status: 502 });
    expect(mockStorage.size).toBe(1);
  });

  it('blocks missing storage, readback failure and corrupt state before any POST', async () => {
    const { api, fetchImpl } = client(scanned);
    const service = new CourierPickupService(api, session());
    jest.mocked(SecureStore.isAvailableAsync).mockResolvedValueOnce(false);
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toThrow('PICKUP_STORAGE_UNAVAILABLE');
    jest.mocked(SecureStore.setItemAsync).mockResolvedValueOnce(undefined);
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toThrow('PICKUP_STORAGE_UNAVAILABLE');
    jest.mocked(SecureStore.getItemAsync).mockResolvedValueOnce('{"address":"secret"}');
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toThrow('PICKUP_PENDING_CORRUPT');
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('preserves a request across sign-out during persistence and never POSTs with a stale session', async () => {
    const auth = session(), original = auth.getSnapshot();
    const { api, fetchImpl } = client(scanned);
    jest.mocked(SecureStore.setItemAsync).mockImplementationOnce(async (key, raw) => {
      mockStorage.set(key, raw);
      auth.replace({ ...original, status: 'SIGNING_OUT' });
      auth.replace(original);
    });
    const service = new CourierPickupService(api, auth);
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(fetchImpl).not.toHaveBeenCalled();
    expect(mockStorage.size).toBe(1);
    expect(auth.listeners.size).toBe(0);
  });

  it('retains the original scan on missing, denied, reused, cacheable or malformed recovery results', async () => {
    const { api, fetchImpl } = client({ code: 'PICKUP_UNAVAILABLE' }, 'no-store', '"1"', 503);
    await expect(new CourierPickupService(api, session()).submit(selected, response(), scan, scanInput))
      .rejects.toMatchObject({ status: 503 });
    const original = [...mockStorage.values()];
    const closed = { code: 'STATE_CONFLICT', message: 'Request rejected.', requestId: id(24) };
    for (const [status, body, cache] of [
      [404, { code: 'RESOURCE_NOT_FOUND' }, 'no-store'], [403, { code: 'AUTHORITY_REQUIRED' }, 'no-store'],
      [409, { code: 'IDEMPOTENCY_CONFLICT' }, 'no-store'], [409, closed, 'public'],
      [409, { code: 'STATE_CONFLICT' }, 'no-store'], [409, { ...closed, scanId: id(9) }, 'no-store'],
      [412, { code: 'PRECONDITION_STALE' }, 'no-store'],
    ] as const) {
      fetchImpl.mockImplementationOnce(client(body, cache, '"1"', status).fetchImpl);
      await expect(new CourierPickupService(api, session()).recoverPending()).rejects.toBeDefined();
      expect([...mockStorage.values()]).toEqual(original);
      expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + scan.operationKey, expect.objectContaining({ method: 'GET' }));
    }
  });

  it('only releases a rejected write for explicit stale version or business conflict', async () => {
    for (const [status, code] of [[412, 'PRECONDITION_STALE'], [409, 'STATE_CONFLICT'], [409, 'IDEMPOTENCY_CONFLICT']] as const) {
      const { api } = client(rejected(code), 'no-store', '"1"', status);
      await expect(new CourierPickupService(api, session()).submit(selected, response(), scan, scanInput))
        .rejects.toMatchObject({ status, code });
      expect(mockStorage.size).toBe(code === 'IDEMPOTENCY_CONFLICT' ? 1 : 0);
    }
  });

  it('keeps keys locked across malformed write and lookup responses including proxy 404', async () => {
    for (const [status, code] of [[409, 'STATE_CONFLICT'], [412, 'PRECONDITION_STALE']] as const) {
      const write = client({ code }, 'no-store', '"1"', status);
      await expect(new CourierPickupService(write.api, session()).submit(selected, response(), scan, scanInput))
        .rejects.toMatchObject({ status: 502 });
      const original = [...mockStorage.values()];
      expect(original).toHaveLength(1);
      const missing = rejected('RESOURCE_NOT_FOUND');
      for (const bad of [client({}, 'no-store', '"1"', 404), client(missing, 'no-store', '"1"', 404, null),
        client(missing, 'public, no-store', '"1"', 404), client(missing, 'no-store', '"1"', 404, id(23)),
        client(rejected('PICKUP_OUTCOME_UNKNOWN'), 'no-store', '"1"', 404),
        client(rejected('STATE_CONFLICT'), 'no-store', '"1"', 409, null)]) {
        const service = new CourierPickupService(bad.api, session());
        await expect(service.resume()).rejects.toBeDefined();
        await expect(service.retry(selected, response(), scanInput)).rejects.toThrow('PICKUP_RECOVERY_REQUIRED');
        expect(bad.fetchImpl).toHaveBeenCalledTimes(1);
        expect([...mockStorage.values()]).toEqual(original);
      }
      await expect(new CourierPickupService(client(scanned).api, session()).recoverPending()).resolves.toEqual(scanned);
    }
  });

  async function offline() {
    const { store, data } = journal();
    const { api, fetchImpl } = client(response());
    const auth = session();
    const open = () => new CourierPickupService(api, auth, true, new PickupScanQueue(store));
    const service = open();
    await service.detail(selected);
    const save = () => service.queueScan(selected, scanInput);
    const sync = (current = service) => current.syncScan(selected.stationId, scan.operationKey);
    const missing = () => fetchImpl.mockImplementationOnce(client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404).fetchImpl);
    return { open, data, fetchImpl, auth, service, save, sync, missing };
  }

  afterEach(() => jest.restoreAllMocks());

  function loseStation(auth: ReturnType<typeof session>) {
    const snapshot = auth.getSnapshot();
    auth.replace({ ...snapshot, sites: [] });
    auth.replace(snapshot);
  }

  it('requires a new detail if Station access was lost before local SCAN admission', async () => {
    const { auth, service, save, data, fetchImpl } = await offline();
    const saving = save();
    loseStation(auth);
    await expect(saving).rejects.toThrow('PICKUP_SELECTION_CHANGED');
    expect(data.size).toBe(0);
    await expect(save()).rejects.toThrow();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    await service.detail(selected);
    await expect(save()).resolves.toMatchObject({ outcome: { state: 'PENDING_SYNC' } });
    expect(auth.listeners.size).toBe(0);
  });

  it('reads local scans after restart but hides and blocks the revoked station even with another station enabled', async () => {
    const { auth, open, save, sync, data, fetchImpl } = await offline();
    await save();
    const original = [...data.values()];
    const snapshot = auth.getSnapshot();
    const station = { ...snapshot.sites[0], permissions: ['PICKUP_TASK_READ', 'PICKUP_CONFIRM'] };
    const other = { ...station, id: id(76) };
    auth.replace({ ...snapshot, sites: [station, other] });
    const restarted = open();
    const screen = await render(<CourierPickupPanel service={restarted} sites={[station, other]} openQueue />);
    await screen.findByText('1 chờ đồng bộ · 0 cần đối soát');
    for (const permissions of [['PICKUP_TASK_READ'], ['PICKUP_CONFIRM']]) {
      await act(async () => auth.replace({ ...snapshot, sites: [{ ...station, permissions }, other] }));
      expect(screen.queryByText('Lượt quét 1/1')).toBeNull();
      await expect(restarted.queued()).resolves.toEqual([]);
      await expect(sync(restarted)).rejects.toMatchObject({ status: 403 });
    }
    await act(async () => auth.replace({ ...snapshot, sites: [station, other] }));
    await expect(restarted.queued()).resolves.toMatchObject([{ outcome: { state: 'PENDING_SYNC' } }]);
    expect([...data.values()]).toEqual(original);
    expect(fetchImpl).toHaveBeenCalledTimes(1);
  });

  it.each(['revoke', 'dismiss'])('discards a queue read after %s without erasing a saved scan', async action => {
    const { auth, service, save, data, fetchImpl } = await offline();
    await save();
    const original = [...data.values()];
    const reading = service.queued();
    if (action === 'dismiss') service.dismiss();
    else loseStation(auth);
    await expect(reading).rejects.toThrow('PICKUP_SELECTION_CHANGED');
    expect([...data.values()]).toEqual(original);
    await expect(service.queued()).resolves.toMatchObject([{ outcome: { state: 'PENDING_SYNC' } }]);
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(auth.listeners.size).toBe(0);
  });

  it('does not start receipt HTTP if authority changes while reading the original key', async () => {
    const { auth, service, fetchImpl } = await offline();
    fetchImpl.mockRejectedValueOnce(new Error('lost response'));
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toThrow('lost response');
    const original = [...mockStorage.values()];
    expect(original).toHaveLength(1);
    fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
    const opening = service.recoverPending();
    loseStation(auth);
    await expect(opening).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect([...mockStorage.values()]).toEqual(original);
    await expect(service.recoverPending()).resolves.toEqual(scanned);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    expect(mockStorage.size).toBe(0);
    expect(auth.listeners.size).toBe(0);
  });

  it('requires an open online task, an exact label and an active owner before storing a SCAN only', async () => {
    const { open, data, fetchImpl, service, save, auth } = await offline();
    await expect(open().queueScan(selected, scanInput)).rejects.toThrow();
    await expect(service.queueScan(selected, { kind: 'FAIL', body: { reason: 'SENDER_ABSENT' } })).rejects.toThrow();
    await expect(service.queueScan(selected, { kind: 'COLLECT', body: { received: true, scanIds: [id(6)] } })).rejects.toThrow();
    for (const change of [{ shipmentId: id(55) }, { barcode: 'untrusted' }, { parcelId: id(4) }, { extra: 'field' }])
      await expect(service.queueScan(selected, { kind: 'SCAN', body: { ...scanInput.body, ...change } })).rejects.toThrow();
    await expect(service.queueScan({ ...selected, assignmentVersion: 2 }, scanInput)).rejects.toThrow();
    expect(data.size).toBe(0);
    const concurrent = await Promise.allSettled([save(), save()]);
    expect(concurrent.filter(result => result.status === 'fulfilled')).toHaveLength(1);
    expect([...data.values()][0]).not.toMatch(/Synthetic|address|test-access|token|photo|gps/i);
    await expect(service.perform(selected, response(), scanInput, false)).rejects.toThrow('PICKUP_RECOVERY_REQUIRED');
    service.dismiss();
    await expect(save()).rejects.toThrow();
    const other = { accountId: id(80), securityVersion: 1, displayName: 'Other' };
    auth.replace({ ...auth.getSnapshot(), accountId: other.accountId, subject: other });
    await expect(open().queued()).resolves.toEqual([]);
    auth.replace({ ...auth.getSnapshot(), sites: [] });
    await expect(open().queued()).rejects.toThrow();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
  });

  it.each(['SCAN', 'FAIL'] as const)('serializes queue admission with an online %s on another screen', async kind => {
    const { save, open, fetchImpl } = await offline();
    const online = open();
    const ref = kind === 'SCAN' ? { ...scan, operationKey: id(31) }
      : { ...base, operationKey: id(31), kind, reason: 'SENDER_ABSENT' } as const;
    const input = kind === 'SCAN' ? scanInput : { kind, body: { reason: 'SENDER_ABSENT' } } as const;
    fetchImpl.mockImplementationOnce(client(rejected('SOURCE_UNAVAILABLE'), 'no-store', '"1"', 503).fetchImpl);
    const [sent, saved] = await Promise.allSettled([online.submit(selected, response(), ref, input), save()]);
    const queued = await open().queued();
    expect(mockStorage.size + queued.length).toBe(1);
    expect([sent, saved].filter(result => result.status === 'rejected'
      && result.reason.message === 'PICKUP_RECOVERY_REQUIRED')).toHaveLength(1);
    if (queued.length) {
      expect(saved.status).toBe('fulfilled');
      expect(queued[0].lookup).toEqual(scan);
      expect(fetchImpl).toHaveBeenCalledTimes(1);
    } else {
      expect(sent).toMatchObject({ status: 'rejected', reason: { status: 503 } });
      expect(JSON.parse([...mockStorage.values()][0]).lookup).toEqual(ref);
      expect(fetchImpl).toHaveBeenCalledTimes(2);
    }
  });

  it('keeps admission available during HTTP and blocks an offline scan behind the durable online key', async () => {
    const { save, open, fetchImpl } = await offline();
    fetchImpl.mockImplementationOnce(async () => {
      expect(JSON.parse([...mockStorage.values()][0]).lookup).toEqual(scan);
      await expect(save()).rejects.toThrow('PICKUP_RECOVERY_REQUIRED');
      await expect(open().queued()).resolves.toEqual([]);
      throw new TypeError('reply lost');
    });
    await expect(open().submit(selected, response(), scan, scanInput)).rejects.toThrow('reply lost');
    fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
    await expect(open().recoverPending()).resolves.toEqual(scanned);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    expect(mockStorage.size).toBe(0);
  });

  it('aborts online admission if authority changes while reading the local queue', async () => {
    const { store } = journal();
    const auth = session();
    const { api, fetchImpl } = client(scanned);
    const queue = new PickupScanQueue(store);
    const list = queue.list.bind(queue);
    jest.spyOn(queue, 'list').mockImplementationOnce(async owner => {
      const rows = await list(owner);
      const current = auth.getSnapshot();
      auth.replace({ ...current, sites: [] });
      auth.replace(current);
      return rows;
    });
    const online = new CourierPickupService(api, auth, true, queue);
    await expect(online.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(mockStorage.size).toBe(0);
    expect(fetchImpl).not.toHaveBeenCalled();
    await expect(online.submit(selected, response(), scan, scanInput)).resolves.toEqual(scanned);
  });

  it.each(['SCAN', 'COLLECT', 'FAIL'] as const)('reconciles online %s after rotation without a second POST', async kind => {
    const receipt = kind === 'SCAN' ? scanned : { ...(kind === 'COLLECT' ? collect : failure), recordedAt };
    const { api, fetchImpl } = client(receipt);
    const { manager, refresh } = await rotatingSession(api);
    const service = new CourierPickupService(api, manager, true);
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl);
    const detail = response();
    if (kind === 'COLLECT') detail.parcels[1].scanId = id(8);
    const command = kind === 'SCAN' ? scanInput : kind === 'COLLECT'
      ? { kind, body: { received: true as const, scanIds: [id(6), id(8)] } }
      : { kind, body: { reason: failure.reason } };
    await expect(service.perform(selected, detail, command, false)).resolves.toEqual(receipt);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(fetchImpl).toHaveBeenNthCalledWith(1, expect.any(String), expect.objectContaining({
      method: 'POST', headers: expect.objectContaining({ Authorization: 'Bearer first', 'Idempotency-Key': base.operationKey }),
    }));
    expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + base.operationKey, expect.objectContaining({
      method: 'GET', headers: expect.objectContaining({ Authorization: 'Bearer renewed' }),
    }));
    expect(mockStorage.size).toBe(0);
    manager.dispose();
  });

  it('stops an online rotation if another screen already resolved the saved command', async () => {
    const { api, fetchImpl } = client(scanned);
    const auth = session();
    refreshOnce(auth, async () => {
      await expect(new CourierPickupService(api, session()).recoverPending()).resolves.toEqual(scanned);
    });
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl);
    await expect(new CourierPickupService(api, auth).submit(selected, response(), scan, scanInput))
      .rejects.toThrow('PICKUP_PENDING_CHANGED');
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(mockStorage.size).toBe(0);
  });

  it('retains the online original when the station is revoked and restored during rotation', async () => {
    const { api, fetchImpl } = client(scanned);
    const auth = session();
    const initial = auth.getSnapshot();
    refreshOnce(auth, () => {
      auth.replace({ ...initial, sites: [] });
      auth.replace(initial);
    });
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl);
    await expect(new CourierPickupService(api, auth).submit(selected, response(), scan, scanInput))
      .rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(mockStorage.size).toBe(1);
  });

  it('keeps the online key after 401 then 404 until an explicit retry of the same intent', async () => {
    const { api, fetchImpl } = client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404);
    const { manager } = await rotatingSession(api);
    const service = new CourierPickupService(api, manager, true);
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl);
    await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ code: 'PICKUP_OUTCOME_UNKNOWN' });
    expect(mockStorage.size).toBe(1);
    await expect(service.retry(selected, response(), scanInput)).rejects.toThrow('PICKUP_RECOVERY_REQUIRED');
    await expect(service.resume()).resolves.toMatchObject({ unresolved: { lookup: scan } });
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    for (const i of [2, 3]) expect(fetchImpl).toHaveBeenNthCalledWith(i, path + '/commands/' + scan.operationKey,
      expect.objectContaining({ method: 'GET' }));
    fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
    await expect(service.retry(selected, response(), scanInput)).resolves.toEqual(scanned);
    expect(fetchImpl).toHaveBeenLastCalledWith(path + '/scans', expect.objectContaining({
      method: 'POST', headers: expect.objectContaining({ 'Idempotency-Key': scan.operationKey }),
    }));
    expect(mockStorage.size).toBe(0);
    manager.dispose();
  });

  it('uses the session manager refresh once and revalidates the live task before the first POST', async () => {
    jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { api, fetchImpl } = client(response());
    const { manager, refresh } = await rotatingSession(api);
    const service = new CourierPickupService(api, manager, true, new PickupScanQueue(journal().store));
    await service.detail(selected);
    await service.queueScan(selected, scanInput);
    const missing = client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404).fetchImpl;
    fetchImpl.mockImplementationOnce(missing)
      .mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl)
      .mockImplementationOnce(missing).mockImplementationOnce(client(response()).fetchImpl)
      .mockImplementationOnce(client(scanned).fetchImpl);
    await expect(service.syncScan(selected.stationId, scan.operationKey)).resolves.toMatchObject({
      attempts: 1, outcome: { state: 'ACK', scanId: scanned.scanId },
    });
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(fetchImpl).toHaveBeenCalledTimes(6);
    for (const [index, url] of [[4, path + '/commands/' + scan.operationKey], [5, path]] as const)
      expect(fetchImpl).toHaveBeenNthCalledWith(index, url, expect.objectContaining({
        method: 'GET', headers: expect.objectContaining({ Authorization: 'Bearer renewed' }),
      }));
    expect(fetchImpl).toHaveBeenLastCalledWith(path + '/scans', expect.objectContaining({
      method: 'POST', headers: expect.objectContaining({ 'Idempotency-Key': scan.operationKey, Authorization: 'Bearer renewed' }),
    }));
  });

  it('reconciles the original key after a 401 on POST within the same explicit scan attempt', async () => {
    jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { save, sync, auth, fetchImpl, missing, service } = await offline();
    await save();
    refreshOnce(auth);
    missing().mockImplementationOnce(client(response()).fetchImpl)
      .mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl)
      .mockImplementationOnce(client(scanned).fetchImpl);
    await expect(sync()).resolves.toMatchObject({ attempts: 1, outcome: { state: 'ACK', scanId: scanned.scanId } });
    expect(fetchImpl).toHaveBeenCalledTimes(5);
    expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + scan.operationKey,
      expect.objectContaining({ method: 'GET', headers: expect.objectContaining({ Authorization: 'Bearer refreshed' }) }));
    await expect(service.queued()).resolves.toMatchObject([{ attempts: 1, outcome: { state: 'ACK' } }]);
  });

  it('retains the scan and stops before another request when the Station is lost during refresh', async () => {
    const { save, sync, auth, fetchImpl, data } = await offline();
    await save();
    refreshOnce(auth, () => auth.replace({ ...auth.getSnapshot(), sites: [] }));
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl);
    await expect(sync()).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(JSON.parse([...data.values()][0])[0]).toMatchObject({ attempts: 1, outcome: { state: 'PENDING_SYNC' } });
  });

  it('cannot resume a refreshed scan after another instance reconciled the key', async () => {
    const clock = jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { save, sync, auth, fetchImpl, open, service } = await offline();
    await save();
    refreshOnce(auth, async () => {
      clock.mockReturnValue(1800000002000);
      await expect(sync(open())).resolves.toMatchObject({ attempts: 2, outcome: { state: 'ACK' } });
    });
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl)
      .mockImplementationOnce(client(scanned).fetchImpl);
    await expect(sync()).rejects.toThrow('PICKUP_SYNC_SUPERSEDED');
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    await expect(service.queued()).resolves.toMatchObject([{ attempts: 2, outcome: { state: 'ACK' } }]);
  });

  it('does not ACK a queued scan with a receipt before its slot, even after a new service opens', async () => {
    const clock = jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { save, sync, open, fetchImpl, data } = await offline();
    await save();
    const early = client({ ...scanned, recordedAt: '2026-12-16T00:59:59.999999999Z' });
    fetchImpl.mockImplementationOnce(early.fetchImpl).mockImplementationOnce(client(scanned).fetchImpl);
    await expect(sync(open())).rejects.toThrow();
    expect([...data.values()][0]).toContain(scanInput.body.barcode);
    clock.mockReturnValue(1800000002000);
    await expect(sync(open())).resolves.toMatchObject({ outcome: { state: 'ACK', scanId: scanned.scanId } });
    expect([...data.values()][0]).not.toContain(scanInput.body.barcode);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
    for (const call of [2, 3]) expect(fetchImpl).toHaveBeenNthCalledWith(call, path + '/commands/' + scan.operationKey,
      expect.objectContaining({ method: 'GET' }));
  });

  it('keeps backoff for a new action and records denial on the authenticated second lookup', async () => {
    jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { save, sync, auth, fetchImpl, open } = await offline();
    await save();
    refreshOnce(auth);
    fetchImpl.mockImplementationOnce(client(rejected('SESSION_INVALID'), 'no-store', '"1"', 401).fetchImpl)
      .mockImplementationOnce(client(rejected('AUTHORITY_REQUIRED'), 'no-store', '"1"', 403).fetchImpl);
    await expect(sync()).rejects.toMatchObject({ status: 403 });
    await expect(sync(open())).rejects.toThrow('PICKUP_RETRY_LATER');
    await expect(open().queued()).resolves.toMatchObject([{ attempts: 1, outcome: { state: 'CONFLICT', reason: 'DENIED' } }]);
    expect(fetchImpl).toHaveBeenCalledTimes(3);
  });

  it('restarts after a lost POST, reconciles before retry and removes the label only on exact ACK', async () => {
    const clock = jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { save, sync, open, data, fetchImpl, missing } = await offline();
    await save();
    missing().mockImplementationOnce(client(response()).fetchImpl).mockRejectedValueOnce(new TypeError('lost reply'));
    await expect(sync()).rejects.toThrow('lost reply');
    expect(fetchImpl).toHaveBeenNthCalledWith(2, path + '/commands/' + scan.operationKey, expect.objectContaining({ method: 'GET' }));
    expect(fetchImpl).toHaveBeenNthCalledWith(4, path + '/scans', expect.objectContaining({
      method: 'POST', headers: expect.objectContaining({ 'Idempotency-Key': scan.operationKey, 'If-Match': '"1"' }),
    }));
    await expect(sync(open())).rejects.toThrow('PICKUP_RETRY_LATER');
    clock.mockReturnValue(1800000002000);
    fetchImpl.mockImplementationOnce(client({ ...scanned, parcelId: id(81) }).fetchImpl);
    await expect(sync(open())).rejects.toMatchObject({ status: 502 });
    expect([...data.values()][0]).toContain(scanInput.body.barcode);
    clock.mockReturnValue(1800000006000);
    fetchImpl.mockImplementationOnce(client(scanned).fetchImpl);
    await expect(sync(open())).resolves.toMatchObject({ attempts: 3, outcome: { state: 'ACK', scanId: id(8), recordedAt } });
    expect([...data.values()][0]).not.toContain(scanInput.body.barcode);
    await expect(sync(open())).rejects.toThrow();
    expect(fetchImpl).toHaveBeenCalledTimes(6);
  });

  it('preserves conflicts across restarts and only looks up the original key after a rejection', async () => {
    const clock = jest.spyOn(Date, 'now');
    for (const [status, code, reason] of [[409, 'STATE_CONFLICT', 'CHANGED'], [412, 'PRECONDITION_STALE', 'CHANGED'],
      [403, 'AUTHORITY_REQUIRED', 'DENIED'], [409, 'IDEMPOTENCY_CONFLICT', 'KEY']] as const) {
      clock.mockReturnValue(1800000000000);
      const { save, sync, open, missing, fetchImpl } = await offline();
      await save();
      missing().mockImplementationOnce(client(response()).fetchImpl)
        .mockImplementationOnce(client(rejected(code), 'no-store', '"1"', status).fetchImpl);
      if (status === 403) await expect(sync()).rejects.toMatchObject({ status });
      else await expect(sync()).resolves.toMatchObject({ outcome: { state: 'CONFLICT', reason } });
      clock.mockReturnValue(1800001000000);
      missing();
      await expect(sync(open())).resolves.toMatchObject({ attempts: 2, outcome: { state: 'CONFLICT', reason } });
      expect(fetchImpl).toHaveBeenCalledTimes(5);
    }
  });

  it('does not return an old conflict when another screen recovered the receipt during lookup', async () => {
    const clock = jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { save, sync, open, fetchImpl } = await offline();
    await save();
    fetchImpl.mockImplementationOnce(client(rejected('STATE_CONFLICT'), 'no-store', '"1"', 409).fetchImpl);
    await expect(sync()).resolves.toMatchObject({ outcome: { state: 'CONFLICT' } });
    clock.mockReturnValue(1800000002000);
    fetchImpl.mockImplementationOnce(async () => {
      clock.mockReturnValue(1800000005000);
      await expect(sync(open())).resolves.toMatchObject({ outcome: { state: 'ACK' } });
      return client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404).fetchImpl();
    }).mockImplementationOnce(client(scanned).fetchImpl);
    await expect(sync()).rejects.toThrow('PICKUP_SYNC_SUPERSEDED');
    await expect(open().queued()).resolves.toMatchObject([{ attempts: 3, outcome: { state: 'ACK', scanId: scanned.scanId } }]);
    expect(fetchImpl).toHaveBeenCalledTimes(4);
  });

  it.each(['parcel', 'created', 'lastAttempt'])('rejects a late receipt after journal replacement of %s', async field => {
    const { save, sync, open, fetchImpl, data } = await offline();
    await save();
    fetchImpl.mockImplementationOnce(async () => {
      const [[owner, stored]] = data;
      const [entry] = JSON.parse(stored) as ScanEntry[];
      if (field === 'parcel') {
        entry.lookup.parcelId = id(72);
        entry.payload = null;
        entry.outcome = { state: 'CONFLICT', reason: 'EXPIRED' };
      } else if (field === 'created') entry.created--;
      else entry.lastAttempt = entry.lastAttempt! + 1;
      data.set(owner, JSON.stringify([entry]));
      return client(scanned).fetchImpl();
    });
    await expect(sync()).rejects.toThrow('PICKUP_SYNC_SUPERSEDED');
    const [row] = await open().queued();
    expect(row.outcome.state).not.toBe('ACK');
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('stops a delayed detail from posting after a newer sync has already recorded a denial', async () => {
    const clock = jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
    const { save, sync, open, missing, fetchImpl } = await offline();
    await save();
    let entered!: () => void, release!: (result: Response) => void;
    const started = new Promise<void>(resolve => { entered = resolve; });
    missing().mockImplementationOnce(() => new Promise<Response>(resolve => { release = resolve; entered(); }));
    const slow = sync();
    await started;
    clock.mockReturnValue(1800000002000);
    fetchImpl.mockImplementationOnce(client(rejected('AUTHORITY_REQUIRED'), 'no-store', '"1"', 403).fetchImpl);
    await expect(sync(open())).rejects.toMatchObject({ status: 403 });
    release(await client(response()).fetchImpl());
    await expect(slow).rejects.toThrow();
    expect(fetchImpl).not.toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ method: 'POST' }));
    await expect(open().queued()).resolves.toMatchObject([{ attempts: 2, outcome: { state: 'CONFLICT', reason: 'DENIED' } }]);
  });

  it('never writes after a proxy miss, revoked site, competing scan or expired payload', async () => {
    const clock = jest.spyOn(Date, 'now');
    for (const condition of ['proxy', 'revoked', 'competing', 'expired']) {
      clock.mockReturnValue(1800000000000);
      const { save, sync, auth, missing, fetchImpl, data } = await offline();
      await save();
      if (condition === 'proxy') {
        fetchImpl.mockImplementationOnce(client({}, 'no-store', '"1"', 404).fetchImpl);
        await expect(sync()).rejects.toMatchObject({ status: 502 });
      } else if (condition === 'revoked') {
        missing().mockImplementationOnce(async () => {
          auth.replace({ ...auth.getSnapshot(), sites: [] });
          return client(response()).fetchImpl();
        });
        await expect(sync()).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
      } else if (condition === 'expired') {
        clock.mockReturnValue(1800086400000);
        missing();
        await expect(sync()).resolves.toMatchObject({ outcome: { state: 'CONFLICT', reason: 'EXPIRED' } });
        expect([...data.values()][0]).not.toContain(scanInput.body.barcode);
      } else {
        const current = response();
        current.parcels[1].scanId = id(78);
        missing().mockImplementationOnce(client(current).fetchImpl);
        await expect(sync()).resolves.toMatchObject({ outcome: { state: 'CONFLICT', reason: 'SCANNED' } });
      }
      expect(fetchImpl).not.toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ method: 'POST' }));
    }
  });

  it('serializes concurrent writers and keeps the original pending operation', async () => {
    const { api, fetchImpl } = client({ code: 'PICKUP_UNAVAILABLE' }, 'no-store', '"1"', 503);
    const outcomes = await Promise.allSettled([11,12].map(n => new CourierPickupService(api, session())
      .submit(selected, response(), { ...scan, operationKey: id(n) }, scanInput)));
    expect(outcomes.filter(outcome => outcome.status === 'rejected')).toHaveLength(2);
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(mockStorage.size).toBe(1);
    const original = JSON.parse([...mockStorage.values()][0]).lookup.operationKey;
    expect(fetchImpl).toHaveBeenCalledWith(path + '/scans', expect.objectContaining({
      headers: expect.objectContaining({ 'Idempotency-Key': original }),
    }));
  });

  it('uses the replacement ID and version on scan and restart, rejecting either mixed pair', async () => {
    const changed = { assignmentId: id(91), assignmentVersion: 2 };
    const task = { ...selected, ...changed };
    const detail = { ...response(), ...changed };
    const reference = { ...scan, ...changed };
    const receipt = { ...scanned, ...changed };
    const resource = 'https://native.example.test/api/v1/courier/pickup-assignments/' + changed.assignmentId;
    const { api, fetchImpl } = client(receipt, 'no-store', '"2"');
    const service = new CourierPickupService(api, session());
    fetchImpl.mockImplementationOnce(client(detail, 'no-store', '"2"').fetchImpl);
    await expect(service.detail(task)).resolves.toEqual(detail);
    fetchImpl.mockImplementationOnce(async () => { throw new TypeError('connection lost'); });
    await expect(service.submit(task, detail, reference, scanInput)).rejects.toThrow('connection lost');
    expect(fetchImpl).toHaveBeenLastCalledWith(resource + '/scans', expect.objectContaining({
      method: 'POST', headers: expect.objectContaining({ 'If-Match': '"2"', 'Idempotency-Key': scan.operationKey }),
    }));
    service.dispose();
    const restart = new CourierPickupService(api, session());
    for (const wrong of [{ assignmentId: selected.assignmentId }, { assignmentVersion: 1 }]) {
      fetchImpl.mockImplementationOnce(client({ ...receipt, ...wrong }, 'no-store', '"2"').fetchImpl);
      await expect(restart.recoverPending()).rejects.toMatchObject({ status: 502 });
      expect(mockStorage.size).toBe(1);
    }
    await expect(restart.recoverPending()).resolves.toEqual(receipt);
    expect(fetchImpl).toHaveBeenLastCalledWith(resource + '/commands/' + scan.operationKey, expect.objectContaining({ method: 'GET' }));
    expect(fetchImpl).toHaveBeenCalledTimes(5);
    expect(mockStorage.size).toBe(0);
  });

  it('sends only the exact scan with a strong version and recovers without resending a barcode', async () => {
    const { api, fetchImpl } = client(scanned);
    const service = new CourierPickupService(api, session());
    await expect(service.submit(selected, response(), scan, scanInput)).resolves.toEqual(scanned);
    expect(fetchImpl).toHaveBeenCalledWith(path + '/scans', {
      method: 'POST', credentials: 'omit', redirect: 'error', body: JSON.stringify(scanInput.body),
      headers: { Accept: 'application/json', 'Content-Type': 'application/json', Authorization: 'Bearer test-access',
        'Cache-Control': 'no-store', 'Idempotency-Key': id(11), 'If-Match': '"1"' },
    });
    await expect(service.recover(selected, scan)).resolves.toEqual(scanned);
    expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + id(11), {
      method: 'GET', credentials: 'omit', redirect: 'error', headers: { Accept: 'application/json', Authorization: 'Bearer test-access', 'Cache-Control': 'no-store' },
    });
  });

  it('blocks cross-shipment, duplicate, partial and unbound observations before writing', async () => {
    const { api, fetchImpl } = client(scanned);
    const service = new CourierPickupService(api, session());
    for (const change of [{ shipmentId: id(9) }, { barcode: 'manual' }, { parcelId: id(4) }, { actor: id(9) }]) {
      await expect(service.submit(selected, response(), scan, { kind: 'SCAN', body: { ...scanInput.body, ...change } }))
        .rejects.toMatchObject({ status: 400 });
    }
    for (const scanIds of [[], [id(6)], [id(6), id(6)], [id(6), id(8)]]) {
      await expect(service.submit(selected, response(), collect, { kind: 'COLLECT', body: { received: true, scanIds } }))
        .rejects.toMatchObject({ status: 400 });
    }
    await expect(service.submit(selected, response(), { ...scan, assignmentVersion: 2 }, scanInput)).rejects.toMatchObject({ status: 400 });
    const extra = { ...scan, pickupAddress: response().pickupAddress };
    await expect(service.recover(selected, extra)).rejects.toMatchObject({ status: 400 });
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('binds the whole scan set and keeps a failure distinct from a collection', async () => {
    const detail = response();
    detail.parcels[1].scanId = id(8);
    const body = { received: true as const, scanIds: [id(8), id(6)] };
    const ok = client({ ...collect, recordedAt });
    const service = new CourierPickupService(ok.api, session());
    await expect(service.submit(selected, detail, collect, { kind: 'COLLECT', body })).resolves.toEqual({ ...collect, recordedAt });
    expect(ok.fetchImpl).toHaveBeenCalledWith(path + '/confirm', expect.objectContaining({ body: JSON.stringify(body) }));
    const fail = client({ ...failure, recordedAt });
    const outcome = await new CourierPickupService(fail.api, session()).submit(selected, response(), failure,
      { kind: 'FAIL', body: { reason: 'INACCESSIBLE' } });
    expect(outcome).toEqual({ ...failure, recordedAt });
    expect(fail.fetchImpl).toHaveBeenCalledWith(path + '/failures', expect.objectContaining({ body: '{"reason":"INACCESSIBLE"}' }));
    await expect(service.recover(selected, failure)).rejects.toMatchObject({ status: 502 });
  });

  it('keeps a missing original key unknown and never falls back to POST', async () => {
    const { api, fetchImpl } = client(rejected('RESOURCE_NOT_FOUND'), 'no-store', '"1"', 404);
    const service = new CourierPickupService(api, session());
    for (let i = 0; i < 2; i++) {
      await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 404, code: 'PICKUP_OUTCOME_UNKNOWN' });
      expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + scan.operationKey, expect.objectContaining({ method: 'GET' }));
    }
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('rejects wrong receipt, unsolicited proof, bad headers and stale responses on both paths', async () => {
    for (const change of [{ recordedAt: 'invalid' }, { operationKey: id(3) }, { assignmentVersion: 2 }, { assignmentId: id(2) },
      { kind: 'COLLECT' }, { scanId: null }, { parcelId: id(4) }, { proofId: id(4) }, { barcode: scanInput.body.barcode }]) {
      const service = new CourierPickupService(client({ ...scanned, ...change }).api, session());
      await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 502 });
      await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ status: 502 });
      await expect(new CourierPickupService(client(scanned).api, session()).recoverPending()).resolves.toEqual(scanned);
    }
    for (const [cache, tag] of [['private', '"1"'], ['public, no-store', '"1"'], ['no-store', 'W/"1"']]) {
      const { api, json } = client(scanned, cache, tag);
      const service = new CourierPickupService(api, session());
      await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ status: 502 });
      await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 502 });
      expect(json).not.toHaveBeenCalled();
      await expect(new CourierPickupService(client(scanned).api, session()).recoverPending()).resolves.toEqual(scanned);
    }
    const auth = session();
    const service = new CourierPickupService(client(scanned).api, auth);
    const pending = service.submit(selected, response(), scan, scanInput);
    auth.replace({ ...auth.getSnapshot(), sites: [] });
    await expect(pending).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 403 });
    expect(auth.listeners.size).toBe(0);
  });
});
