import React from 'react';
import { AppState } from 'react-native';
import { act, fireEvent, render } from '@testing-library/react-native';
import { CourierApiError, createCourierNativeApiClient, type CourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { CourierDeliveryAssignmentsPanel } from '../src/features/delivery/CourierDeliveryAssignmentsPanel';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import { CourierDeliveryCompletionService } from '../src/features/delivery/courierDeliveryCompletionService';
import { HomeScreen } from '../src/features/tasks/HomeScreen';
import { parseCourierDeliveryLoad, parseCourierDeliveryPage } from '../src/features/delivery/courierDeliveryAssignments';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';

const ACCOUNT = '11111111-1111-4111-8111-111111111111';
const SITE = '22222222-2222-4222-8222-222222222222';
const ID = '33333333-3333-4333-8333-333333333333';
const SHIPMENT = '44444444-4444-4444-8444-444444444444';
const WHEN = '2026-12-06T07:00:00Z';
function summary(count = 1) {
  return { id: ID, siteId: SITE, courierId: ACCOUNT, version: 1, state: 'ASSIGNED' as const, parcelCount: count, updatedAt: WHEN };
}
function load(count = 1) {
  const items = Array.from({ length: count }, (_, index) => ({
    binding: { parcelId: `00000000-0000-4000-8000-${(index + 1).toString(16).padStart(12, '0')}`, shipmentId: SHIPMENT }, custodyVersion: 5,
  }));
  return {
    assignment: { id: ID, siteId: SITE, courierId: ACCOUNT, version: 1, state: 'ASSIGNED' as const, items, createdAt: WHEN, updatedAt: WHEN },
    labels: items.map(item => ({ ...item.binding, barcode: `AP-P-${item.binding.parcelId.replace(/-/g, '')}` })),
  };
}
function session() {
  let snapshot: CourierAuthSnapshot = {
    status: 'AUTHENTICATED', accountId: ACCOUNT, subject: { accountId: ACCOUNT, displayName: 'Synthetic Courier', securityVersion: 1 },
    sites: [{ id: SITE, code: 'DEST-A2', name: 'Destination', type: 'STATION', version: 1 }], notice: null,
  };
  const listeners = new Set<(value: CourierAuthSnapshot) => void>();
  return {
    getSnapshot: () => snapshot,
    runAuthenticated: <T,>(request: (token: string) => Promise<T>) => request('native-access'),
    subscribe: (listener: (value: CourierAuthSnapshot) => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; },
    set: (value: CourierAuthSnapshot) => { snapshot = value; listeners.forEach(listener => listener(value)); },
  };
}

describe('read back a parcel after the pending collection workflow closes', () => {
  const before = AppState.currentState;
  beforeEach(() => { AppState.currentState = 'active'; });
  afterEach(() => { AppState.currentState = before; });

  async function open() {
    const full = load(2);
    const fetchImpl = jest.fn();
    const mode = jest.fn();
    const api = {
      ...createCourierNativeApiClient({ baseUrl: 'https://localhost:5443', fetchImpl }),
      getCourierDeliveryAssignments: jest.fn().mockResolvedValue({ items: [summary(2)], nextAfter: null }),
      getCourierDeliveryLoad: jest.fn().mockResolvedValue(full),
      getCourierCollectionMode: mode,
    };
    const manager = session();
    const service = new CourierDeliveryAssignmentService(api, manager);
    const completion = new CourierDeliveryCompletionService(api, manager);
    jest.spyOn(completion, 'pending').mockResolvedValue(null);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} completionService={completion}
      accountId={ACCOUNT} securityVersion={1} sites={manager.getSnapshot().sites} refreshSequence={0} />);
    await fireEvent.press(await screen.findByText('Xem danh sách kiện'));
    await screen.findByText(full.labels[1].barcode);
    const delivered = { ...full.assignment.items[1].binding, assignmentId: ID, assignmentVersion: 1,
      completionVersion: 2, state: 'DELIVERED', acceptedPodId: '55555555-5555-4555-8555-555555555555', deliveredAt: WHEN };
    const read = () => fireEvent.press(screen.getByText('Xem kết quả giao kiện 2'));
    return { screen, mode, fetchImpl, delivered, read, manager, full };
  }

  it('reads just the selected parcel and its accepted proof without starting delivery or a collection', async () => {
    const { screen, mode, fetchImpl, delivered, read } = await open();
    expect(fetchImpl).not.toHaveBeenCalled();
    fetchImpl.mockResolvedValueOnce(new Response(JSON.stringify(delivered), { status: 200 }));
    await read();
    expect(await screen.findByText(/Máy chủ đã ghi nhận giao kiện/)).toBeOnTheScreen();
    expect(screen.getByText('Đã xác nhận ảnh POD.')).toBeOnTheScreen();
    expect(screen.queryByText(delivered.acceptedPodId)).toBeNull();
    expect(mode).not.toHaveBeenCalled();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(fetchImpl).toHaveBeenCalledWith(
      `https://localhost:5443/api/v1/courier/delivery-assignments/${ID}/parcels/${delivered.parcelId}/delivery?shipmentId=${SHIPMENT}&assignmentVersion=1`,
      expect.objectContaining({ method: 'GET' }));
    await act(() => { jest.mocked(AppState.addEventListener).mock.calls.filter(([name]) => name === 'blur')
      .slice(-1).forEach(([, callback]) => callback('active')); });
    expect(screen.queryByText(/Máy chủ đã ghi nhận giao kiện/)).toBeNull();
  });

  it('rejects a prior assignment for the same parcel without falling through to an operation', async () => {
    const { screen, mode, fetchImpl, delivered, read } = await open();
    fetchImpl.mockResolvedValueOnce(new Response(JSON.stringify({ ...delivered, assignmentId: ACCOUNT }), { status: 200 }));
    await read();
    expect(await screen.findByText(/Chưa thể xác minh kết quả giao/)).toBeOnTheScreen();
    expect(screen.queryByText(/Máy chủ đã ghi nhận giao kiện/)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
    expect(mode).not.toHaveBeenCalled();
  });

  it('reads both labels independently and never equates a POD alone with a delivery', async () => {
    const { screen, mode, fetchImpl, delivered, read, full } = await open();
    const first = { ...delivered, ...full.assignment.items[0].binding, acceptedPodId: '66666666-6666-4666-8666-666666666666',
      completionVersion: 1, state: 'NONE', deliveredAt: null };
    fetchImpl.mockResolvedValueOnce(new Response(JSON.stringify(first), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(delivered), { status: 200 }));
    await fireEvent.press(screen.getByText('Xem kết quả giao kiện 1'));
    expect(await screen.findByText(/Kiện chưa được xác nhận đã giao/)).toBeOnTheScreen();
    expect(screen.queryByText(/Máy chủ đã ghi nhận giao kiện/)).toBeNull();
    await fireEvent.press(screen.getByText('Quay lại danh sách kiện'));
    await read();
    expect(await screen.findByText(/Máy chủ đã ghi nhận giao kiện/)).toBeOnTheScreen();
    expect(screen.queryByText(/Kiện chưa được xác nhận đã giao/)).toBeNull();
    expect(fetchImpl.mock.calls.map(([url, init]) => [init.method, url.split('/parcels/')[1].split('/')[0]]))
      .toEqual([['GET', first.parcelId], ['GET', delivered.parcelId]]);
    expect(mode).not.toHaveBeenCalled();
  });

  it('discards the outstanding result across Station revocation and restoration', async () => {
    const { screen, fetchImpl, delivered, read, manager } = await open();
    let resolve!: (response: Response) => void;
    fetchImpl.mockReturnValueOnce(new Promise<Response>(done => { resolve = done; }));
    await read();
    expect(screen.getByLabelText('Đang kiểm tra kết quả giao')).toBeOnTheScreen();
    const original = manager.getSnapshot();
    await act(() => {
      manager.set({ ...original, sites: [] });
      manager.set(original);
      resolve(new Response(JSON.stringify(delivered), { status: 200 }));
    });
    expect(await screen.findByText(/Quyền truy cập đã thay đổi/)).toBeOnTheScreen();
    expect(screen.queryByText(/Máy chủ đã ghi nhận giao kiện/)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(1);
  });

  it('does not display a previous result after the server denies a new read', async () => {
    const { screen, mode, fetchImpl, delivered, read } = await open();
    fetchImpl.mockResolvedValueOnce(new Response(JSON.stringify(delivered), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({ code: 'AUTHORITY_REQUIRED' }), { status: 403 }));
    await read();
    await screen.findByText(/Máy chủ đã ghi nhận giao kiện/);
    await fireEvent.press(screen.getByText('Quay lại danh sách kiện'));
    await read();
    expect(await screen.findByText(/không còn quyền xem kết quả giao/)).toBeOnTheScreen();
    expect(screen.queryByText(/Máy chủ đã ghi nhận giao kiện/)).toBeNull();
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(mode).not.toHaveBeenCalled();
  });
});

describe('own Courier assignment source', () => {
  it('keeps feature permission denial local while actual session revocation clears credentials', async () => {
    let stored: string | null = null;
    const snapshot = session().getSnapshot();
    const api = {
      login: jest.fn(async () => ({ accountId: ACCOUNT, accessToken: 'native-access', refreshToken: 'synthetic-refresh', expiresAt: '2027-01-01T00:00:00Z', absoluteExpiresAt: '2027-01-01T08:00:00Z' })),
      getMe: jest.fn(async () => snapshot.subject), getSites: jest.fn(async () => ({ items: snapshot.sites })),
      refresh: jest.fn(async () => { throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' }); }),
      getCourierDeliveryAssignments: jest.fn(async () => { throw new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' }); }),
    } as unknown as CourierNativeApiClient;
    const manager = new CourierAuthSessionManager({ api, tokenStore: {
      getRefreshToken: async () => stored, setRefreshToken: async value => { stored = value; }, clearRefreshToken: async () => { stored = null; },
    } });
    await manager.login('courier@example.test', 'synthetic-password');
    const service = new CourierDeliveryAssignmentService(api, manager);
    await expect(service.list()).rejects.toMatchObject({ status: 403, code: 'DELIVERY_ASSIGNMENT_FORBIDDEN' });
    expect(manager.getSnapshot().status).toBe('AUTHENTICATED'); expect(stored).toBe('synthetic-refresh');
    expect(api.refresh).not.toHaveBeenCalled();
    jest.mocked(api.getCourierDeliveryAssignments!).mockRejectedValueOnce(new CourierApiError({ status: 401, code: 'SESSION_INVALID' }));
    await expect(service.list()).rejects.toMatchObject({ status: 401 });
    expect(manager.getSnapshot().status).not.toBe('AUTHENTICATED'); expect(stored).toBeNull();
    expect(api.refresh).toHaveBeenCalledTimes(1); service.dispose();
  });
  it('shows unavailable separately from empty and retries the actual reader', async () => {
    const api = { getCourierDeliveryAssignments: jest.fn()
      .mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'ASSIGNMENT_UNAVAILABLE' }))
      .mockResolvedValueOnce({ items: [], nextAfter: null }) } as unknown as CourierNativeApiClient;
    const manager = session(), service = new CourierDeliveryAssignmentService(api, manager);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} accountId={ACCOUNT} securityVersion={1} sites={manager.getSnapshot().sites} refreshSequence={0} />);
    expect(await screen.findByText('Chưa thể tải nhiệm vụ giao hàng. Hãy thử lại sau.')).toBeOnTheScreen();
    expect(screen.queryByTestId('home-tasks-empty')).toBeNull();
    await fireEvent.press(screen.getByText('Thử lại'));
    expect(await screen.findByTestId('home-tasks-empty')).toBeOnTheScreen();
    expect(api.getCourierDeliveryAssignments).toHaveBeenCalledTimes(2); service.dispose();
  });
  it('hides stale loads until refresh succeeds and reads page one even with unchanged sites', async () => {
    const next = '55555555-5555-4555-8555-5555a1b2c3d4';
    const list = jest.fn()
      .mockResolvedValueOnce({ items: [summary()], nextAfter: null })
      .mockResolvedValueOnce({ items: [{ ...summary(), id: next }], nextAfter: null });
    const api = { getCourierDeliveryAssignments: list } as unknown as CourierNativeApiClient;
    const current = session(), { subject, sites } = current.getSnapshot();
    const service = new CourierDeliveryAssignmentService(api, current);
    let reject!: (error: Error) => void;
    const reloadContext = jest.fn().mockImplementationOnce(() => new Promise<void>((_, fail) => { reject = fail; }))
      .mockResolvedValueOnce(undefined);
    const manager = { reloadContext } as unknown as CourierAuthSessionManager;
    const screen = await render(<HomeScreen sessionManager={manager} subject={subject} sites={sites} deliveryAssignments={service} />);
    expect(await screen.findByTestId('delivery-assignment-' + ID)).toBeOnTheScreen();
    await fireEvent.press(screen.getByTestId('home-refresh-button'));
    expect(screen.queryByTestId('delivery-assignment-' + ID)).toBeNull();
    await act(async () => { reject(new Error('network unavailable')); });
    expect(screen.queryByTestId('delivery-assignment-' + ID)).toBeNull();
    expect(list).toHaveBeenCalledTimes(1);
    await fireEvent.press(screen.getByTestId('home-refresh-button'));
    expect(await screen.findByTestId('delivery-assignment-' + next)).toBeOnTheScreen();
    expect(screen.queryByTestId('delivery-assignment-' + ID)).toBeNull();
    expect(list).toHaveBeenCalledTimes(2);
    service.dispose();
  });

  it('shows assigned work before expanding the current sites', async () => {
    const api = { getCourierDeliveryAssignments: jest.fn(async () => ({ items: [summary()], nextAfter: null })) } as unknown as CourierNativeApiClient;
    const current = session();
    const snapshot = current.getSnapshot();
    const service = new CourierDeliveryAssignmentService(api, current);
    const manager = new CourierAuthSessionManager({ api, tokenStore: {
      getRefreshToken: async () => null, setRefreshToken: async () => {}, clearRefreshToken: async () => {},
    } });
    const screen = await render(<HomeScreen sessionManager={manager} subject={snapshot.subject} sites={snapshot.sites} deliveryAssignments={service} />);
    expect(await screen.findByTestId(`delivery-assignment-${ID}`)).toBeOnTheScreen();
    expect(screen.queryByText('DEST-A2 · STATION')).toBeNull();
    const sites = screen.getByRole('button', { name: 'Địa điểm được cấp quyền (1) Xem', expanded: false });
    await fireEvent.press(sites);
    expect(screen.getByRole('button', { name: 'Địa điểm được cấp quyền (1) Thu gọn', expanded: true })).toBeOnTheScreen();
    expect(screen.getByText('DEST-A2 · STATION')).toBeOnTheScreen();
    expect(api.getCourierDeliveryAssignments).toHaveBeenCalledTimes(1);
    service.dispose();
  });
  it('distinguishes two loads at the same Station by the visible assignment code and current action', async () => {
    const secondId = '55555555-5555-4555-8555-5555a1b2c3d4';
    const second = load(2);
    second.assignment.id = secondId;
    const api = {
      getCourierDeliveryAssignments: jest.fn().mockResolvedValue({
        items: [summary(2), { ...summary(2), id: secondId }], nextAfter: null,
      }),
      getCourierDeliveryLoad: jest.fn().mockResolvedValue(second),
    } as unknown as CourierNativeApiClient;
    const manager = session(), service = new CourierDeliveryAssignmentService(api, manager);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} accountId={ACCOUNT}
      securityVersion={1} sites={manager.getSnapshot().sites} refreshSequence={0} />);
    const first = await screen.findByRole('button', { name: /Xem .*2 kiện.*Destination.*33333333/, expanded: false });
    const target = screen.getByRole('button', { name: /Xem .*2 kiện.*Destination.*a1b2c3d4/, expanded: false });
    expect(first).toHaveProp('testID', `delivery-assignment-${ID}`);
    expect(target).toHaveProp('testID', `delivery-assignment-${secondId}`);
    await fireEvent.press(target);
    expect(await screen.findByText('2 kiện trong phân công')).toBeOnTheScreen();
    expect(screen.getByTestId(`delivery-expanded-${secondId}`)).toContainElement(screen.getByTestId('delivery-full-load'));
    expect(screen.queryByTestId(`delivery-expanded-${ID}`)).toBeNull();
    await fireEvent.press(screen.getByRole('button', { name: /Thu gọn .*a1b2c3d4/, expanded: true }));
    expect(screen.queryByTestId(`delivery-expanded-${secondId}`)).toBeNull();
    expect(screen.queryByText('2 kiện trong phân công')).toBeNull();
    expect(api.getCourierDeliveryLoad).toHaveBeenCalledTimes(1);
    expect(api.getCourierDeliveryLoad).toHaveBeenCalledWith('native-access', secondId);
    service.dispose();
  });

  it('retains a search across pages but clears it when retrying a stale assignment from scratch', async () => {
    const rows = Array.from({ length: 25 }, (_, index) => ({
      ...summary(), id: `22222222-2222-4222-8222-${String(index).padStart(12, '0')}`,
    }));
    const api = {
      getCourierDeliveryAssignments: jest.fn()
        .mockResolvedValueOnce(parseCourierDeliveryPage({ items: rows, nextAfter: rows[24].id }, 25))
        .mockResolvedValueOnce({ items: [summary()], nextAfter: null })
        .mockResolvedValueOnce({ items: [rows[0]], nextAfter: null }),
      getCourierDeliveryLoad: jest.fn().mockRejectedValueOnce(new CourierApiError({ status: 412, code: 'PRECONDITION_STALE' })),
    } as unknown as CourierNativeApiClient;
    const manager = session(), service = new CourierDeliveryAssignmentService(api, manager);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} accountId={ACCOUNT}
      securityVersion={1} sites={manager.getSnapshot().sites} refreshSequence={0} />);
    await fireEvent.changeText(await screen.findByLabelText('Tìm trong phân công đã tải'), '33333333');
    expect(screen.getByText(/Đã tải 25 phân công/)).toBeOnTheScreen();
    expect(screen.getByText(/Chưa thấy kết quả/)).toBeOnTheScreen();
    await fireEvent.press(screen.getByText('Xem thêm nhiệm vụ'));
    await fireEvent.press(await screen.findByTestId(`delivery-assignment-${ID}`));
    await fireEvent.press(await screen.findByText('Thử lại'));
    expect(await screen.findByTestId(`delivery-assignment-${rows[0].id}`)).toBeOnTheScreen();
    service.dispose();
  });

  it('clears previously visible assignments after detail access is revoked and reloads from the first page', async () => {
    const rows = Array.from({ length: 25 }, (_, index) => ({
      ...summary(), id: index === 0 ? ID : `44444444-4444-4444-8444-${String(index).padStart(12, '0')}`,
    }));
    const api = {
      getCourierDeliveryAssignments: jest.fn()
        .mockResolvedValueOnce(parseCourierDeliveryPage({ items: rows, nextAfter: rows[24].id }, 25))
        .mockResolvedValueOnce({ items: [], nextAfter: null }),
      getCourierDeliveryLoad: jest.fn().mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' })),
    } as unknown as CourierNativeApiClient;
    const manager = session(), service = new CourierDeliveryAssignmentService(api, manager);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} accountId={ACCOUNT}
      securityVersion={1} sites={manager.getSnapshot().sites} refreshSequence={0} />);
    await fireEvent.press(await screen.findByTestId(`delivery-assignment-${ID}`));
    expect(await screen.findByText('Bạn chưa được cấp quyền xem nhiệm vụ giao hàng.')).toBeOnTheScreen();
    expect(screen.queryByTestId(`delivery-assignment-${ID}`)).toBeNull();
    expect(screen.queryByText('Xem thêm nhiệm vụ')).toBeNull();
    expect(screen.queryByTestId('home-tasks-empty')).toBeNull();
    expect(manager.getSnapshot().status).toBe('AUTHENTICATED');
    await fireEvent.press(screen.getByText('Thử lại'));
    expect(await screen.findByTestId('home-tasks-empty')).toBeOnTheScreen();
    expect(api.getCourierDeliveryAssignments).toHaveBeenLastCalledWith('native-access', { after: undefined, limit: 25 });
    service.dispose();
  });
  it.each(['version', 'site', 'count'] as const)('requires a fresh list when the selected assignment changes %s', async change => {
    const full = load(change === 'count' ? 2 : 1);
    if (change === 'version') full.assignment.version = 2;
    if (change === 'site') full.assignment.siteId = SHIPMENT;
    const api = {
      getCourierDeliveryAssignments: jest.fn()
        .mockResolvedValueOnce({ items: [summary()], nextAfter: null })
        .mockResolvedValueOnce({ items: [{ ...summary(full.labels.length), version: full.assignment.version,
          siteId: full.assignment.siteId }], nextAfter: null }),
      getCourierDeliveryLoad: jest.fn(async () => full),
    } as unknown as CourierNativeApiClient;
    const manager = session(), initial = manager.getSnapshot();
    manager.set({ ...initial, sites: [...initial.sites, { ...initial.sites[0], id: SHIPMENT, name: 'Second Station' }] });
    const service = new CourierDeliveryAssignmentService(api, manager);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} accountId={ACCOUNT}
      securityVersion={1} sites={manager.getSnapshot().sites} refreshSequence={0} />);
    await fireEvent.press(await screen.findByTestId(`delivery-assignment-${ID}`));
    expect(screen.queryByTestId('delivery-full-load')).toBeNull();
    expect(screen.queryByText(full.labels[0].barcode)).toBeNull();
    expect(screen.queryByTestId(`delivery-assignment-${ID}`)).toBeNull();
    expect(screen.getByText('Phân công đã thay đổi. Hãy tải lại danh sách trước khi xem kiện.')).toBeOnTheScreen();
    await fireEvent.press(screen.getByText('Thử lại'));
    await fireEvent.press(await screen.findByTestId(`delivery-assignment-${ID}`));
    expect(await screen.findByText(full.labels[0].barcode)).toBeOnTheScreen();
    expect(api.getCourierDeliveryLoad).toHaveBeenCalledTimes(2);
    service.dispose();
  });

  it.each(['station', 'account', 'security'])('retires visible labels across a transient %s change', async change => {
    const full = load();
    const api = { getCourierDeliveryAssignments: jest.fn(async () => ({ items: [summary()], nextAfter: null })),
      getCourierDeliveryLoad: jest.fn(async () => full) } as unknown as CourierNativeApiClient;
    const manager = session(), original = manager.getSnapshot();
    const service = new CourierDeliveryAssignmentService(api, manager);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} accountId={ACCOUNT}
      securityVersion={1} sites={original.sites} refreshSequence={0} />);
    await fireEvent.press(await screen.findByTestId('delivery-assignment-' + ID));
    const barcode = full.labels[0].barcode;
    await screen.findByText(barcode);
    await act(() => manager.set({ ...original, notice: 'same scope' }));
    expect(screen.getByText(barcode)).toBeOnTheScreen();
    await act(() => {
      manager.set(change === 'station' ? { ...original, sites: [] } : { ...original,
        subject: { ...original.subject!, ...(change === 'account' ? { accountId: SITE } : { securityVersion: 2 }) } });
      manager.set(original);
    });
    expect(screen.queryByText(barcode)).toBeNull();
    expect(screen.queryByTestId('delivery-assignment-' + ID)).toBeNull();
    expect(api.getCourierDeliveryAssignments).toHaveBeenCalledTimes(1);
    await fireEvent.press(screen.getByText('Tải lại nhiệm vụ giao hàng'));
    expect(await screen.findByTestId('delivery-assignment-' + ID)).toBeOnTheScreen();
    expect(api.getCourierDeliveryAssignments).toHaveBeenCalledTimes(2);
    expect(api.getCourierDeliveryLoad).toHaveBeenCalledTimes(1);
    expect(screen.queryByText(barcode)).toBeNull();
  });

  it('opens the complete load and progressively renders all 201 immutable labels', async () => {
    const full = load(201);
    const api = { getCourierDeliveryAssignments: jest.fn(async () => ({ items: [summary(201)], nextAfter: null })),
      getCourierDeliveryLoad: jest.fn(async () => full) } as unknown as CourierNativeApiClient;
    const manager = session(), service = new CourierDeliveryAssignmentService(api, manager);
    const screen = await render(<CourierDeliveryAssignmentsPanel service={service} accountId={ACCOUNT} securityVersion={1} sites={manager.getSnapshot().sites} refreshSequence={0} />);
    await fireEvent.press(await screen.findByTestId(`delivery-assignment-${ID}`));
    expect(await screen.findByText('201 kiện trong phân công')).toBeOnTheScreen();
    expect(screen.queryByText(full.labels[200].barcode)).toBeNull();
    for (let visible = 25; visible < 201; visible += 25) {
      await fireEvent.press(screen.getByText(`Hiển thị thêm kiện (${visible}/201)`));
    }
    expect(screen.getByText(full.labels[200].barcode)).toBeOnTheScreen();
    expect(api.getCourierDeliveryLoad).toHaveBeenCalledWith('native-access', ID); service.dispose();
  });
  it('keeps every binding and immutable label beyond eligibility-page limits', () => {
    const full = load(201);
    expect(parseCourierDeliveryLoad(full, ID).assignment.items).toHaveLength(201);
    expect(parseCourierDeliveryLoad(full, ID).labels).toHaveLength(201);
    expect(parseCourierDeliveryPage({ items: [summary(201)], nextAfter: null }, 25).items[0].parcelCount).toBe(201);
  });
  it('rejects foreign duplicate incomplete reordered and private-field responses', () => {
    expect(() => parseCourierDeliveryLoad(load(), SITE)).toThrow();
    const duplicate = load(2); duplicate.assignment.items[1] = duplicate.assignment.items[0];
    expect(() => parseCourierDeliveryLoad(duplicate, ID)).toThrow();
    const partial = load(2); partial.labels.pop(); expect(() => parseCourierDeliveryLoad(partial, ID)).toThrow();
    const reordered = load(2); reordered.labels.reverse(); expect(() => parseCourierDeliveryLoad(reordered, ID)).toThrow();
    expect(() => parseCourierDeliveryLoad({ ...load(), courierTruth: {} }, ID)).toThrow();
    expect(() => parseCourierDeliveryPage({ items: [{ ...summary(), state: 'REVOKED' }], nextAfter: null }, 25)).toThrow();
    expect(() => parseCourierDeliveryPage({ items: [summary(), summary()], nextAfter: null }, 25)).toThrow();
    expect(() => parseCourierDeliveryPage({ items: [], nextAfter: ID }, 25)).toThrow();
  });
  it('uses exact native HTTPS Bearer GET and rejects malformed locators before fetch', async () => {
    const fetch = jest.fn(async () => new Response(JSON.stringify({ items: [], nextAfter: null }), { status: 200 }));
    const api = createCourierNativeApiClient({ baseUrl: 'https://localhost:5443', fetchImpl: fetch as typeof globalThis.fetch });
    await expect(api.getCourierDeliveryAssignments!('native-access')).resolves.toEqual({ items: [], nextAfter: null });
    const [url, init] = fetch.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('https://localhost:5443/api/v1/courier/delivery-assignments?limit=25');
    expect(init).toMatchObject({ method: 'GET', credentials: 'omit', headers: { Authorization: 'Bearer native-access', 'Cache-Control': 'no-store' } });
    await expect(api.getCourierDeliveryLoad!('native-access', '../foreign')).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
    await expect(api.getCourierDeliveryAssignments!('native-access', { limit: 51 })).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
    expect(fetch).toHaveBeenCalledTimes(1);
  });
  it('keeps unavailable and legacy providers distinct from authoritative empty', async () => {
    const fetch = jest.fn(async () => new Response(JSON.stringify({ code: 'ASSIGNMENT_UNAVAILABLE' }), { status: 503 }));
    const api = createCourierNativeApiClient({ baseUrl: 'https://localhost:5443', fetchImpl: fetch as typeof globalThis.fetch });
    await expect(api.getCourierDeliveryAssignments!('native-access')).rejects.toMatchObject({ status: 503, code: 'ASSIGNMENT_UNAVAILABLE' });
    const service = new CourierDeliveryAssignmentService({} as CourierNativeApiClient, session());
    await expect(service.list()).rejects.toMatchObject({ code: 'ASSIGNMENT_UNAVAILABLE' }); service.dispose();
  });
  it('binds actual response Courier and Site to the current native account', async () => {
    const api = { getCourierDeliveryLoad: jest.fn(async () => ({ ...load(), assignment: { ...load().assignment, courierId: SHIPMENT } })) } as unknown as CourierNativeApiClient;
    const manager = session(); const service = new CourierDeliveryAssignmentService(api, manager);
    await expect(service.detail(ID)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    api.getCourierDeliveryLoad = jest.fn(async () => ({ ...load(), assignment: { ...load().assignment, siteId: SHIPMENT } }));
    await expect(service.detail(ID)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' }); service.dispose();
  });
  it('discards late responses after logout login scope loss or disposal', async () => {
    let resolve!: (value: ReturnType<typeof load>) => void;
    const api = { getCourierDeliveryLoad: () => new Promise<ReturnType<typeof load>>(done => { resolve = done; }) } as unknown as CourierNativeApiClient;
    const manager = session(); const service = new CourierDeliveryAssignmentService(api, manager);
    const pending = service.detail(ID); const original = manager.getSnapshot();
    manager.set({ ...original, status: 'UNAUTHENTICATED', accountId: null }); manager.set(original);
    resolve(load()); await expect(pending).rejects.toBeInstanceOf(CourierApiError);
    const removed = service.detail(ID); manager.set({ ...original, sites: [] }); resolve(load());
    await expect(removed).rejects.toMatchObject({ code: 'SESSION_CHANGED' }); manager.set(original);
    const disposed = service.detail(ID); service.dispose(); resolve(load());
    await expect(disposed).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
  });
});
