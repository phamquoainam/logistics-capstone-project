import React from 'react';
import { act, fireEvent, render, userEvent, waitFor } from '@testing-library/react-native';
import * as SecureStore from 'expo-secure-store';
import { Platform } from 'react-native';
import { CourierApiError, createCourierNativeApiClient, type CourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { parseCourierReleaseWorkspace, parseCourierReleaseResult, type CourierReleaseWorkspace, type CourierReleaseInput } from '../src/features/delivery/courierDeliveryRelease';
import { CourierDeliveryAssignmentsPanel } from '../src/features/delivery/CourierDeliveryAssignmentsPanel';
import { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import type { CourierDeliveryCompletionService } from '../src/features/delivery/courierDeliveryCompletionService';
import { CourierDeliveryReleaseService } from '../src/features/delivery/courierDeliveryReleaseService';
import { CourierDeliveryReleasePanel, CourierDeliveryReleaseRecovery } from '../src/features/delivery/CourierDeliveryReleasePanel';
import { ExpoCourierDeliveryReleaseStore, type PendingCourierDeliveryRelease } from '../src/platform/secure-storage/courierDeliveryReleaseStorage';

const mockRequestCameraPermission = jest.fn(async () => ({ granted: false }));
const mockTakeLabelPhoto = jest.fn(async () => ({ uri: 'file:///cache/Camera/label.jpg' }));
const mockScanLabelPhoto = jest.fn<Promise<string[]>, [string]>();
const mockRemoveLabelPhoto = jest.fn();

jest.mock('expo-secure-store', () => {
  let stored: string | null = null;
  return { isAvailableAsync: jest.fn(async () => true), getItemAsync: jest.fn(async () => stored), setItemAsync: jest.fn(async (_key: string, value: string) => { stored = value; }), deleteItemAsync: jest.fn(async () => { stored = null; }), WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'THIS_DEVICE' };
});
jest.mock('expo-camera', () => {
  const native = jest.requireActual('react-native') as typeof import('react-native');
  const ReactModule = jest.requireActual('react') as typeof import('react');
  const CameraView = ReactModule.forwardRef((props: import('react-native').ViewProps, ref) => {
    ReactModule.useImperativeHandle(ref, () => ({}), []);
    return ReactModule.createElement(native.View, props);
  });
  return { CameraView, useCameraPermissions: () => [{ granted: false }, mockRequestCameraPermission] };
});
jest.mock('../src/platform/evidence/expoPodPhotoCapture', () => ({
  bookingLabelBarcodeTypes: ['code128', 'qr'],
  adoptExpoCameraCachePhoto: (uri: string) => ({ uri, remove: mockRemoveLabelPhoto }),
  captureExpoCameraPicture: () => mockTakeLabelPhoto(),
  decodeExpoCameraBookingLabel: (uri: string) => mockScanLabelPhoto(uri),
}));

const ACCOUNT = '11111111-1111-4111-8111-111111111111', SITE = '22222222-2222-4222-8222-222222222222', ID = '33333333-3333-4333-8333-333333333333';
const SHIPMENT = '44444444-4444-4444-8444-444444444444', KEY = '55555555-5555-4555-8555-555555555555';
const copy = <T,>(value: T): T => JSON.parse(JSON.stringify(value)) as T;
function workspace(count = 2): CourierReleaseWorkspace {
  const items = Array.from({ length: count }, (_, index) => ({ binding: { parcelId: `00000000-0000-4000-8000-${(index+1).toString(16).padStart(12,'0')}`, shipmentId: SHIPMENT }, custodyVersion: 5 }));
  return { load: { reference: { assignmentId: ID, assignmentVersion: 1 }, siteId: SITE, courierId: ACCOUNT, items }, side: 'COURIER', scans: { parcelIds: [] }, courierConfirmed: false, opsConfirmed: false, completed: null, canConfirm: false };
}
function result(value: CourierReleaseWorkspace, input: CourierReleaseInput, key = KEY) {
  return { workspace: value, receipt: { operationId: key, assignmentId: ID, operation: input.operation, assignmentVersion: 1, replayed: false } };
}
function session() {
  let snapshot: CourierAuthSnapshot = { status: 'AUTHENTICATED', accountId: ACCOUNT, subject: { accountId: ACCOUNT, displayName: 'Synthetic Courier', securityVersion: 1 }, sites: [{ id: SITE, code: 'DEST', name: 'Destination', type: 'STATION', version: 1 }], notice: null };
  const listeners = new Set<(value: CourierAuthSnapshot) => void>();
  return { getSnapshot: () => snapshot, subscribe: (fn: (value: CourierAuthSnapshot) => void) => { listeners.add(fn); return () => { listeners.delete(fn); }; }, runAuthenticated: <T,>(fn: (token: string) => Promise<T>) => fn('native-access'),
    set: (next: CourierAuthSnapshot) => { snapshot = next; listeners.forEach(fn => fn(next)); } };
}
const ORIGIN = 'https://localhost:5443';
function selectedLoad(current: CourierReleaseWorkspace) {
  return ({ assignment: { id: ID, siteId: SITE, courierId: ACCOUNT, version: current.load.reference.assignmentVersion, state: 'ASSIGNED' as const, items: current.load.items, createdAt: '2026-12-06T08:00:00Z', updatedAt: '2026-12-06T08:00:00Z' }, labels: current.load.items.map(item => ({ ...item.binding, barcode: 'AP-P-' + item.binding.parcelId.replace(/-/g,'') })) });
}
function harness() {
  let current = workspace(), pending: PendingCourierDeliveryRelease | null = null, keyIndex = 0;
  const store = { getPending: jest.fn(async () => pending), setPending: jest.fn(async (value: PendingCourierDeliveryRelease) => { pending = copy(value); }), clearPending: jest.fn(async () => { pending = null; }) };
  const api = {
    getCourierDeliveryRelease: jest.fn(async () => copy(current)),
    getCourierDeliveryLoad: jest.fn(async () => selectedLoad(current)),
    commandCourierDeliveryRelease: jest.fn(async (_token: string, _reference: unknown, key: string, input: CourierReleaseInput) => {
      if (input.operation === 'SCAN') current.scans.parcelIds.push(input.body.parcelId); else current.courierConfirmed = true;
      current.canConfirm = current.scans.parcelIds.length === current.load.items.length && !current.courierConfirmed;
      return copy(result(current,input,key));
    }),
  };
  const manager = session(), service = new CourierDeliveryReleaseService(api as unknown as CourierNativeApiClient, manager, store, ORIGIN, () => [KEY, ID, SITE][keyIndex++]);
  return { service, api, store, manager, current: () => current, pending: () => pending, set: (next: CourierReleaseWorkspace) => { current = next; } };
}

function savedScan(): PendingCourierDeliveryRelease {
  const { load } = workspace();
  const binding = load.items[0].binding;
  return {
    accountId: ACCOUNT, origin: ORIGIN, siteId: SITE, reference: load.reference, idempotencyKey: KEY,
    input: { operation: 'SCAN', body: { ...binding, barcode: 'AP-P-' + binding.parcelId.replace(/-/g, '') } },
  };
}

describe('CUR03 recovery binding', () => {
  it('keeps assigned labels readable without borrowing load or delivery actions from another station', async () => {
    const h = harness();
    const ctx = h.manager.getSnapshot();
    const read = { ...ctx.sites[0], permissions: ['DELIVERY_ASSIGNMENT_READ'] };
    const sites = [read, { ...read, id: KEY, permissions: [...read.permissions, 'DELIVERY_LOAD_CONFIRM', 'DELIVERY_CONFIRM'] }];
    h.manager.set({ ...ctx, sites });
    const assignments = new CourierDeliveryAssignmentService({
      getCourierDeliveryAssignments: async () => ({
        items: [{ id: ID, siteId: SITE, courierId: ACCOUNT, version: 1, state: 'ASSIGNED',
          parcelCount: 2, updatedAt: '2026-12-06T08:00:00Z' }], nextAfter: null,
      }),
      getCourierDeliveryLoad: h.api.getCourierDeliveryLoad,
    } as unknown as CourierNativeApiClient, h.manager);
    const completion = { pending: async () => null } as unknown as CourierDeliveryCompletionService;
    const ui = await render(<CourierDeliveryAssignmentsPanel service={assignments} releaseService={h.service}
      completionService={completion} accountId={ACCOUNT} securityVersion={1} sites={sites} refreshSequence={0} />);
    await fireEvent.press(await ui.findByTestId(`delivery-assignment-${ID}`));
    expect(await ui.findByText(selectedLoad(workspace()).labels[0].barcode)).toBeOnTheScreen();
    expect(ui.queryByText('Nhận tải từ Station')).toBeNull();
    expect(ui.queryByText('Xem chi tiết kiện 1')).toBeNull();
  });

  it('retains the original scan without resending when only another station may confirm a load', async () => {
    const h = harness();
    const saved = savedScan();
    const ctx = h.manager.getSnapshot();
    const denied = { ...ctx.sites[0], permissions: ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_CONFIRM'] };
    const allowed = { ...denied, permissions: ['DELIVERY_ASSIGNMENT_READ', 'DELIVERY_LOAD_CONFIRM'] };
    h.manager.set({ ...ctx, sites: [denied, { ...allowed, id: ID }] });
    await expect(h.service.command(workspace(), saved.input)).rejects.toMatchObject({ status: 403 });
    expect(h.store.setPending).not.toHaveBeenCalled();
    await h.store.setPending(saved);
    await expect(h.service.retry(saved)).rejects.toThrow('DELIVERY_RELEASE_PENDING_OTHER_CONTEXT');
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    expect(h.pending()).toEqual(saved);
    h.manager.set({ ...ctx, sites: [allowed] });
    await h.service.retry(saved);
    expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
    expect(h.pending()).toBeNull();
  });

  it.each(['denied', 'changed items', 'changed version', 'release only'] as const)(
    'rechecks the displayed assignment before exposing release controls (%s)', async reason => {
      const h = harness();
      const assignments = new CourierDeliveryAssignmentService({
        getCourierDeliveryAssignments: async () => ({
          items: [{ id: ID, siteId: SITE, courierId: ACCOUNT, version: 1, state: 'ASSIGNED',
            parcelCount: 2, updatedAt: '2026-12-06T08:00:00Z' }], nextAfter: null,
        }),
        getCourierDeliveryLoad: h.api.getCourierDeliveryLoad,
      } as unknown as CourierNativeApiClient, h.manager);
      const ui = await render(<CourierDeliveryAssignmentsPanel service={assignments} releaseService={h.service}
        accountId={ACCOUNT} securityVersion={1} sites={h.manager.getSnapshot().sites} refreshSequence={0} />);
      await fireEvent.press(await ui.findByTestId(`delivery-assignment-${ID}`));
      const barcode = selectedLoad(workspace()).labels[0].barcode;
      expect(await ui.findByText(barcode)).toBeOnTheScreen();
      const denied = new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' });
      if (reason === 'denied') h.api.getCourierDeliveryLoad.mockRejectedValueOnce(denied);
      if (reason === 'release only') h.api.getCourierDeliveryRelease.mockRejectedValueOnce(denied);
      if (reason === 'changed version') h.set({ ...workspace(), load: {
        ...workspace().load, reference: { assignmentId: ID, assignmentVersion: 2 },
      } });
      if (reason === 'changed items') {
        const changed = workspace();
        changed.load.items[0].binding.parcelId = KEY;
        h.set(changed);
      }
      await fireEvent.press(ui.getByText('Nhận tải từ Station'));
      expect(ui.queryByTestId('delivery-release-workspace')).toBeNull();
      expect(ui.queryByText('Quét kiện bằng camera')).toBeNull();
      if (reason === 'release only') {
        expect(ui.getByText('Bạn chưa có quyền nhận tải tại Station này.')).toBeOnTheScreen();
        expect(ui.getByText(barcode)).toBeOnTheScreen();
      } else {
        expect(ui.queryByText(barcode)).toBeNull();
        expect(ui.queryByTestId('delivery-full-load')).toBeNull();
        expect(ui.getByText('Thử lại')).toBeOnTheScreen();
      }
      expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
      expect(h.manager.getSnapshot().status).toBe('AUTHENTICATED');
      h.service.dispose();
      assignments.dispose();
    },
  );

  it('does not clear an unresolved scan when a denial arrives after logout and same-account login', async () => {
    const h = harness(), scan = savedScan();
    await h.store.setPending(scan);
    h.api.commandCourierDeliveryRelease.mockImplementationOnce(async () => {
      const snapshot = h.manager.getSnapshot();
      h.manager.set({ ...snapshot, status: 'UNAUTHENTICATED', accountId: null, subject: null });
      h.manager.set(snapshot);
      throw new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' });
    });
    await expect(h.service.retry(scan)).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
    expect(h.pending()).toEqual(scan);
    expect(h.store.clearPending).not.toHaveBeenCalled();
    h.service.dispose();
  });

  it.each(['shipment', 'parcel'] as const)('blocks a saved scan for a different %s on the same assignment', async field => {
    const h = harness(), scan = savedScan();
    if (scan.input.operation !== 'SCAN') throw new Error('fixture');
    if (field === 'shipment') scan.input.body.shipmentId = SITE;
    else {
      scan.input.body.parcelId = SHIPMENT;
      scan.input.body.barcode = 'AP-P-' + SHIPMENT.replace(/-/g, '');
    }
    await h.store.setPending(scan);
    const ui = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
    await fireEvent.press(ui.getByText('Nhận tải từ Station'));
    expect(ui.queryByText('Khôi phục đúng yêu cầu đã lưu')).toBeNull();
    expect(await ui.findByText(/không khớp với danh sách kiện/)).toBeOnTheScreen();
    expect(h.pending()).toEqual(scan);
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    h.service.dispose();
  });

  it('keeps an unbound legacy operation untouched without guessing its server or site', async () => {
    const store = new ExpoCourierDeliveryReleaseStore();
    const { accountId, reference, idempotencyKey, input } = savedScan();
    jest.mocked(SecureStore.getItemAsync).mockResolvedValueOnce(JSON.stringify({ accountId, reference, idempotencyKey, input }));
    const writes = jest.mocked(SecureStore.setItemAsync).mock.calls.length;
    const deletes = jest.mocked(SecureStore.deleteItemAsync).mock.calls.length;
    await expect(store.setPending(savedScan())).rejects.toThrow('PENDING_UNBOUND');
    expect(SecureStore.setItemAsync).toHaveBeenCalledTimes(writes);
    expect(SecureStore.deleteItemAsync).toHaveBeenCalledTimes(deletes);
  });

  it('serializes competing writers and only clears the exact saved request across remounts', async () => {
    const first = new ExpoCourierDeliveryReleaseStore(), second = new ExpoCourierDeliveryReleaseStore();
    const one = savedScan(), two = { ...one, idempotencyKey: SITE };
    const attempts = await Promise.allSettled([first.setPending(one), second.setPending(two)]);
    expect(attempts.map(result => result.status)).toEqual(['fulfilled', 'rejected']);
    expect(await second.getPending()).toEqual(one);
    await expect(second.clearPending(two)).rejects.toThrow('PENDING_CHANGED');
    expect(await first.getPending()).toEqual(one);
    await first.clearPending(one);
    await second.setPending(two);
    await expect(first.clearPending(one)).rejects.toThrow('PENDING_CHANGED');
    expect(await first.getPending()).toEqual(two);
    await second.clearPending(two);
  });

  it('rejects a changed parcel or shipment even when the saved key is identical', async () => {
    const h = harness(), shown = savedScan();
    if (shown.input.operation !== 'SCAN') throw new Error('fixture');
    for (const binding of [workspace().load.items[1].binding, { ...workspace().load.items[0].binding, shipmentId: SITE }]) {
      const newer: PendingCourierDeliveryRelease = {
        ...shown, input: { operation: 'SCAN', body: { ...binding, barcode: 'AP-P-' + binding.parcelId.replace(/-/g, '') } },
      };
      await h.store.setPending(newer);
      await expect(h.service.retry(shown)).rejects.toThrow('PENDING_CHANGED');
      expect(h.pending()).toEqual(newer);
    }
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    h.service.dispose();
  });

  it('retries the exact scan on its own detail once and retains the partial scan state', async () => {
    const h = harness(), scan = savedScan();
    await h.store.setPending(scan);
    const ui = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
    await fireEvent.press(ui.getByText('Nhận tải từ Station'));
    expect(await ui.findByText(/Quét kiện · Phân công/)).toBeOnTheScreen();
    await fireEvent.press(ui.getByText('Khôi phục đúng yêu cầu đã lưu'));
    expect(await ui.findByText('Đã đối chiếu 1/2 kiện')).toBeOnTheScreen();
    expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
    expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledWith('native-access', scan.reference, KEY, scan.input);
    expect(h.pending()).toBeNull();
    h.service.dispose();
  });

  it.each(['new session', 'released', 'unavailable'] as const)(
    'reads current progress instead of presenting a replayed scan snapshot as live (%s)', async state => {
      const h = harness(), scan = savedScan();
      await h.store.setPending(scan);
      const previous = workspace();
      previous.scans.parcelIds = previous.load.items.map(item => item.binding.parcelId);
      previous.canConfirm = true;
      const replay = result(previous, scan.input);
      replay.receipt.replayed = true;
      h.api.commandCourierDeliveryRelease.mockResolvedValueOnce(replay);
      if (state === 'released') {
        const released = workspace();
        released.courierConfirmed = released.opsConfirmed = true;
        released.completed = { movementId: SHIPMENT, confirmedAt: '2026-12-06T09:00:00Z' };
        h.set(released);
      }
      if (state === 'unavailable') {
        h.api.getCourierDeliveryRelease.mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'RELEASE_UNAVAILABLE' }));
      }
      const ui = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
      await fireEvent.press(ui.getByText('Nhận tải từ Station'));
      await fireEvent.press(await ui.findByText('Khôi phục đúng yêu cầu đã lưu'));
      expect(h.api.getCourierDeliveryRelease).toHaveBeenCalledWith('native-access', ID);
      expect(ui.queryByText('Đã đối chiếu 2/2 kiện')).toBeNull();
      expect(ui.queryByText('Khôi phục đúng yêu cầu đã lưu')).toBeNull();
      expect(h.pending()).toBeNull();
      if (state === 'released') {
        expect(await ui.findByText(`Mã bàn giao: ${SHIPMENT}`)).toBeOnTheScreen();
      } else {
        if (state === 'unavailable') {
          expect(ui.getByText(/Đã có biên nhận cho thao tác này/)).toBeOnTheScreen();
          expect(ui.queryByTestId('delivery-release-workspace')).toBeNull();
          await fireEvent.press(ui.getByText('Làm mới nhận tải'));
        }
        expect(await ui.findByText('Đã đối chiếu 0/2 kiện')).toBeOnTheScreen();
        expect(ui.getByRole('checkbox')).toBeDisabled();
      }
      expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
      expect(h.store.clearPending).toHaveBeenCalledTimes(1);
      h.service.dispose();
    },
  );
  it('keeps a recovered confirmation final when its first live read loses the Courier acknowledgement', async () => {
    const h = harness();
    const input = { operation: 'CONFIRM', body: { loadChecked: true } } as const;
    await h.store.setPending({ ...savedScan(), input });
    const confirmed = { ...workspace(), courierConfirmed: true };
    const replay = result(confirmed, input);
    replay.receipt.replayed = true;
    h.api.commandCourierDeliveryRelease.mockResolvedValueOnce(replay);
    const ui = await render(<CourierDeliveryReleasePanel selected={selectedLoad(confirmed)} service={h.service} />);
    await fireEvent.press(ui.getByText('Nhận tải từ Station'));
    await fireEvent.press(await ui.findByText('Khôi phục đúng yêu cầu đã lưu'));
    expect(await ui.findByText(/Đã có biên nhận.*không khớp với xác nhận/)).toBeOnTheScreen();
    expect(ui.queryByTestId('delivery-release-workspace')).toBeNull();
    expect(h.pending()).toBeNull();
    h.set(confirmed);
    await fireEvent.press(ui.getByText('Làm mới nhận tải'));
    expect(await ui.findByText('Đã kiểm đủ 2 kiện')).toBeOnTheScreen();
    expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
    h.service.dispose();
  });
  it('rejects a late label response after observing a completed movement for the same load', async () => {
    const h = harness(), prior = await h.service.detail(ID);
    let resolve!: (load: ReturnType<typeof selectedLoad>) => void;
    h.api.getCourierDeliveryLoad.mockReturnValueOnce(new Promise(done => { resolve = done; }));
    const late = h.service.labels(prior, selectedLoad(prior));
    const released = workspace();
    released.courierConfirmed = released.opsConfirmed = true;
    released.completed = { movementId: KEY, confirmedAt: '2026-12-06T09:00:00Z' };
    h.set(released);
    await h.service.detail(ID);
    resolve(selectedLoad(prior));
    await expect(late).rejects.toMatchObject({ code: 'RELEASE_READBACK_MISMATCH' });
    h.service.dispose();
  });
  it('rejects a stale assignment detail before requesting labels or showing the camera', async () => {
    const h = harness();
    const stale = workspace();
    stale.load.reference.assignmentVersion = 2;
    const ui = await render(<CourierDeliveryReleasePanel selected={selectedLoad(stale)} service={h.service} />);
    await fireEvent.press(ui.getByText('Nhận tải từ Station'));
    expect(await ui.findByText(/Phân công hoặc tải đã thay đổi/)).toBeOnTheScreen();
    expect(ui.queryByText('Quét kiện bằng camera')).toBeNull();
    expect(h.api.getCourierDeliveryLoad).not.toHaveBeenCalled();
    h.service.dispose();
  });

  it.each(['assignment', 'version'] as const)('does not retry a foreign %s in the selected load', async field => {
    const h = harness();
    const operation = savedScan();
    if (field === 'assignment') operation.reference.assignmentId = SHIPMENT;
    else operation.reference.assignmentVersion++;
    await h.store.setPending(operation);
    const ui = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
    await fireEvent.press(ui.getByText('Nhận tải từ Station'));
    expect(ui.queryByText('Khôi phục đúng yêu cầu đã lưu')).toBeNull();
    expect(await ui.findByText(/Thu gọn phân công/)).toBeOnTheScreen();
    expect(h.pending()).toEqual(operation);
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    h.service.dispose();
  });

  it.each(['home', 'detail'] as const)('does not turn the displayed scan into CONFIRM on %s', async page => {
    const h = harness();
    const scan = savedScan();
    await h.store.setPending(scan);
    const ui = await render(page === 'home' ? <CourierDeliveryReleaseRecovery service={h.service} /> :
      <CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
    if (page === 'detail') await fireEvent.press(ui.getByText('Nhận tải từ Station'));
    const button = await ui.findByText(page === 'home' ? 'Khôi phục nhận tải đã lưu' : 'Khôi phục đúng yêu cầu đã lưu');
    const newer: PendingCourierDeliveryRelease = {
      ...scan, idempotencyKey: SITE, input: { operation: 'CONFIRM', body: { loadChecked: true } },
    };
    await h.store.setPending(newer);
    await fireEvent.press(button);
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    expect(h.pending()).toEqual(newer);
    expect(await ui.findByText(/Thao tác nhận tải đã thay đổi/)).toBeOnTheScreen();
    h.service.dispose();
  });

  it.each(['origin', 'siteId'] as const)('isolates a pending command with a different %s', async field => {
    const h = harness();
    const foreign = { ...savedScan(), [field]: field === 'origin' ? 'https://localhost:5444' : SHIPMENT };
    await h.store.setPending(foreign);
    await expect(h.service.pending()).rejects.toThrow('OTHER_CONTEXT');
    await expect(h.service.retry(foreign)).rejects.toThrow('OTHER_CONTEXT');
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    expect(h.pending()).toEqual(foreign);
    h.service.dispose();
  });

  it('preserves a newer journal if a delayed success arrives for the previous request', async () => {
    const h = harness(), saved = savedScan();
    const newer = { ...saved, idempotencyKey: SITE };
    await h.store.setPending(saved);
    const original = h.api.commandCourierDeliveryRelease.getMockImplementation()!;
    h.api.commandCourierDeliveryRelease.mockImplementationOnce(async (...args) => {
      const value = await original(...args);
      await h.store.setPending(newer);
      return value;
    });
    await expect(h.service.retry(saved)).rejects.toThrow('PENDING_CHANGED');
    expect(h.pending()).toEqual(newer);
    expect(h.store.clearPending).not.toHaveBeenCalled();
    h.service.dispose();
  });
});

describe('CUR03 native release consumer — explicit component fixtures', () => {
  it('retains201 whole-load bindings and rejects inferred custody incomplete confirmation and foreign progress', () => {
    const full = workspace(201); expect(parseCourierReleaseWorkspace(full,ID).load.items).toHaveLength(201);
    for (const wrong of [{ ...full, side: 'OPS' }, { ...full, courierConfirmed: true, opsConfirmed: true }, { ...full, canConfirm: true }, { ...full, scans: { parcelIds: [SITE] } }, { ...full, scans: { parcelIds: [full.load.items[0].binding.parcelId,full.load.items[0].binding.parcelId] } }, { ...full, holder: ACCOUNT }, { ...full, load: { ...full.load, items: [full.load.items[0],full.load.items[0]] } }]) expect(() => parseCourierReleaseWorkspace(wrong,ID)).toThrow();
    const confirmed = { ...full, courierConfirmed: true, scans: { parcelIds: full.load.items.map(item => item.binding.parcelId) } };
    expect(parseCourierReleaseWorkspace(confirmed,ID).completed).toBeNull();
  });
  it('binds receipt to original key operation version and exact submitted scan', () => {
    const value = workspace(), item = value.load.items[0], input = { operation: 'SCAN' as const, body: { ...item.binding, barcode: 'AP-P-'+item.binding.parcelId.replace(/-/g,'') } };
    value.scans.parcelIds.push(item.binding.parcelId);
    expect(parseCourierReleaseResult(result(value,input),value.load.reference,KEY,input).receipt.operationId).toBe(KEY);
    for (const wrong of [{ ...result(value,input), receipt: { ...result(value,input).receipt, operationId: ID } }, { ...result(value,input), receipt: { ...result(value,input).receipt, assignmentVersion: 2 } }, result(workspace(),input)]) expect(() => parseCourierReleaseResult(wrong,value.load.reference,KEY,input)).toThrow();
  });
  it('uses genuine native HTTPS Bearer with exact numeric IfMatch and closed request bodies', async () => {
    const value = workspace(), item = value.load.items[0], input = { operation: 'SCAN' as const, body: { ...item.binding, barcode: 'AP-P-'+item.binding.parcelId.replace(/-/g,'') } }; value.scans.parcelIds.push(item.binding.parcelId);
    const fetch = jest.fn(async (_url: unknown, init?: RequestInit) => new Response(JSON.stringify(init?.method === 'POST' ? result(value,input) : value), { status: 200 }));
    const api = createCourierNativeApiClient({ baseUrl: 'https://localhost:5443', fetchImpl: fetch as typeof globalThis.fetch });
    await api.getCourierDeliveryRelease!('native-access',ID); await api.commandCourierDeliveryRelease!('native-access',value.load.reference,KEY,input);
    expect(fetch.mock.calls[1][0]).toBe('https://localhost:5443/api/v1/courier/delivery-assignments/'+ID+'/release/scans');
    expect(fetch.mock.calls[1][1]).toMatchObject({ credentials: 'omit', method: 'POST', headers: { Authorization: 'Bearer native-access', 'Idempotency-Key': KEY, 'If-Match': '"1"', 'Cache-Control': 'no-store' }, body: JSON.stringify(input.body) });
    await expect(api.commandCourierDeliveryRelease!('native-access',value.load.reference,KEY,{ operation: 'CONFIRM', body: { loadChecked: false } } as never)).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
    await expect(api.getCourierDeliveryRelease!('native-access','../other')).rejects.toMatchObject({ code: 'VALIDATION_FAILED' }); expect(fetch).toHaveBeenCalledTimes(2);
  });
  it('persists the original command before network and restores its exact key across service remount', async () => {
    const h = harness(), input = { operation: 'CONFIRM' as const, body: { loadChecked: true as const } };
    const value = workspace(); value.scans.parcelIds = value.load.items.map(item => item.binding.parcelId); value.canConfirm = true; h.set(value);
    h.api.commandCourierDeliveryRelease.mockImplementationOnce(async () => { expect(h.pending()).not.toBeNull(); throw new TypeError('CONNECTION_LOST'); });
    await expect(h.service.command(value,input)).rejects.toThrow('CONNECTION_LOST');
    expect(h.store.clearPending).not.toHaveBeenCalled(); const original = copy(h.pending());
    await expect(h.service.command(value,input)).rejects.toThrow('MUST_BE_RECOVERED');
    h.service.dispose(); const next = new CourierDeliveryReleaseService(h.api as unknown as CourierNativeApiClient,h.manager,h.store,ORIGIN,() => ID);
    const answer = await next.retry(original!); expect(answer.workspace.courierConfirmed).toBe(true); expect(answer.workspace.completed).toBeNull();
    expect(h.api.commandCourierDeliveryRelease.mock.calls[1]).toEqual(['native-access',original!.reference,KEY,original!.input]); expect(h.pending()).toBeNull(); next.dispose();
  });
  it('blocks partial foreign duplicate and already confirmed scans without storing or writing facts', async () => {
    const h = harness(), value = workspace();
    await expect(h.service.command(value,{ operation: 'CONFIRM', body: { loadChecked: true } })).rejects.toMatchObject({ code: 'STATE_CONFLICT' });
    await expect(h.service.command(value,{ operation: 'SCAN', body: { parcelId: SITE, shipmentId: SHIPMENT, barcode: 'AP-P-'+SITE.replace(/-/g,'') } })).rejects.toMatchObject({ code: 'STATE_CONFLICT' });
    const item = value.load.items[0];value.scans.parcelIds.push(item.binding.parcelId);
    await expect(h.service.command(value,{ operation: 'SCAN', body: { ...item.binding, barcode: 'AP-P-'+item.binding.parcelId.replace(/-/g,'') } })).rejects.toMatchObject({ code: 'STATE_CONFLICT' });
    expect(h.store.setPending).not.toHaveBeenCalled(); expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled(); h.service.dispose();
  });
  it('keeps unavailable and feature denial distinct from an authoritative load or session invalidation', async () => {
    const h=harness();
    h.api.getCourierDeliveryRelease.mockRejectedValueOnce(new CourierApiError({status:503,code:'RELEASE_UNAVAILABLE'}));
    await expect(h.service.detail(ID)).rejects.toMatchObject({status:503,code:'RELEASE_UNAVAILABLE'});
    h.api.getCourierDeliveryRelease.mockRejectedValueOnce(new CourierApiError({status:403,code:'AUTHORITY_REQUIRED'}));
    await expect(h.service.detail(ID)).rejects.toMatchObject({status:403,code:'DELIVERY_RELEASE_FORBIDDEN'});
    expect(h.manager.getSnapshot().status).toBe('AUTHENTICATED');expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();h.service.dispose();
  });
  it('cannot send saved commands as another account or accept late logout scope or foreign load responses', async () => {
    const h = harness(); await h.store.setPending({ accountId: SITE,origin: ORIGIN,siteId: SITE,reference: workspace().load.reference,idempotencyKey: KEY,input: { operation:'CONFIRM',body:{ loadChecked:true } } });
    await expect(h.service.retry(h.pending()!)).rejects.toThrow('OTHER_ACCOUNT'); expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    let resolve!: (value: CourierReleaseWorkspace) => void;
    h.api.getCourierDeliveryRelease.mockImplementationOnce(() => new Promise(done => { resolve = done; }));
    const read = h.service.detail(ID), initial = h.manager.getSnapshot(); h.manager.set({ ...initial,sites: [] }); resolve(workspace());
    await expect(read).rejects.toMatchObject({ code:'SESSION_CHANGED' }); h.manager.set(initial);
    h.api.getCourierDeliveryRelease.mockResolvedValueOnce({ ...workspace(), load: { ...workspace().load,courierId:SITE } });
    await expect(h.service.detail(ID)).rejects.toMatchObject({ code:'INVALID_RESPONSE' }); h.service.dispose();
  });
  it('does not dispatch an old action when logout and login happen while the command is being persisted', async () => {
    const h=harness(), value=workspace();value.scans.parcelIds=value.load.items.map(item=>item.binding.parcelId);value.canConfirm=true;
    const save=h.store.setPending.getMockImplementation()!;
    h.store.setPending.mockImplementationOnce(async operation=>{
      await save(operation);const original=h.manager.getSnapshot();h.manager.set({...original,status:'UNAUTHENTICATED',accountId:null});h.manager.set(original);
    });
    await expect(h.service.command(value,{operation:'CONFIRM',body:{loadChecked:true}})).rejects.toMatchObject({code:'SESSION_CHANGED'});
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();expect(h.pending()?.idempotencyKey).toBe(KEY);h.service.dispose();
  });
  it('secure pending storage retains bounded exact command and fails closed for corruption or unavailable device storage', async () => {
    const store = new ExpoCourierDeliveryReleaseStore(), pending: PendingCourierDeliveryRelease = { accountId:ACCOUNT,origin:ORIGIN,siteId:SITE,reference:workspace().load.reference,idempotencyKey:KEY,input:{operation:'CONFIRM',body:{loadChecked:true}} };
    await store.setPending(pending); expect(await store.getPending()).toEqual(pending);
    expect(SecureStore.setItemAsync).toHaveBeenCalledWith('argopost.courier.delivery-release.pending.v1',JSON.stringify(pending),{keychainAccessible:'THIS_DEVICE'});
    jest.mocked(SecureStore.getItemAsync).mockResolvedValueOnce(JSON.stringify({ ...pending, actorToken:'private' })); await expect(store.getPending()).rejects.toThrow('CORRUPT');
    jest.mocked(SecureStore.isAvailableAsync).mockResolvedValueOnce(false); await expect(store.setPending(pending)).rejects.toThrow('SECURE_STORAGE_UNAVAILABLE'); await store.clearPending(pending);
  });
  it.each([false, true])('ends scanning at the exact load, respects canConfirm=%s, and resets on refresh', async canConfirm => {
    const h = harness();
    const full = workspace();
    full.scans.parcelIds = full.load.items.map(item => item.binding.parcelId);
    full.canConfirm = canConfirm;
    h.set(full);
    const screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(full)} service={h.service} />);
    await fireEvent.press(screen.getByText('Nhận tải từ Station'));
    await screen.findByText('Đã đối chiếu 2/2 kiện');

    expect(screen.queryByLabelText('Mã kiện nhận tải')).toBeNull();
    expect(screen.queryByText('Quét kiện bằng camera')).toBeNull();
    expect(screen.queryByText('Đối chiếu mã đã nhập')).toBeNull();
    const confirm = () => screen.getByRole('button', { name: 'Xác nhận đã kiểm đủ tải' });
    expect(confirm()).toBeDisabled();
    if (canConfirm) {
      await fireEvent.press(screen.getByRole('checkbox'));
      expect(confirm()).toBeEnabled();
    } else {
      expect(screen.getByRole('checkbox')).toBeDisabled();
      expect(screen.getByText(/chưa thể xác nhận.*làm mới nhận tải/i)).toBeOnTheScreen();
    }

    h.set(workspace());
    await fireEvent.press(screen.getByText('Làm mới nhận tải'));
    await screen.findByText('Đã đối chiếu 0/2 kiện');
    expect(screen.getByLabelText('Mã kiện nhận tải')).toBeOnTheScreen();
    expect(screen.getByText('Quét kiện bằng camera')).toBeOnTheScreen();
    expect(screen.getByRole('checkbox')).not.toBeChecked();
    expect(confirm()).toBeDisabled();
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    h.service.dispose();
  });

  it('rejects the entire overlong manual load label before scanning and lets the Courier correct it', async () => {
    const h = harness();
    try {
      const screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
      await fireEvent.press(screen.getByText('Nhận tải từ Station'));
      const field = await screen.findByLabelText('Mã kiện nhận tải');
      const valid = 'AP-P-' + h.current().load.items[0].binding.parcelId.replace(/-/g, '');
      const invalid = valid + 'X';
      expect(invalid).toHaveLength(38);
      await userEvent.setup({ delay: 0 }).type(field, invalid);
      await fireEvent.press(screen.getByText('Đối chiếu mã đã nhập'));
      expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
      expect(screen.getByLabelText('Mã kiện nhận tải')).toHaveDisplayValue(invalid);
      expect(await screen.findByText('Mã này không thuộc toàn bộ tải được giao. Chưa gửi quét.')).toBeOnTheScreen();
      expect(screen.getByText('Đã đối chiếu 0/2 kiện')).toBeOnTheScreen();
      await fireEvent.changeText(field, valid + ' ');
      await fireEvent.press(screen.getByText('Đối chiếu mã đã nhập'));
      expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
      await fireEvent.changeText(field, valid);
      await fireEvent.press(screen.getByText('Đối chiếu mã đã nhập'));
      expect(await screen.findByText('Đã đối chiếu 1/2 kiện')).toBeOnTheScreen();
      expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
    } finally { h.service.dispose(); }
  });

  it('UI requires exact scans plus manual load attestation and never calls Courier confirmation a completed release', async () => {
    const h = harness(), screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
    await fireEvent.press(screen.getByText('Nhận tải từ Station')); expect(await screen.findByText('Đã đối chiếu 0/2 kiện')).toBeOnTheScreen();
    expect(screen.getByRole('button',{name:'Xác nhận đã kiểm đủ tải'})).toBeDisabled();
    await fireEvent.changeText(screen.getByLabelText('Mã kiện nhận tải'),'AP-P-'+SITE.replace(/-/g,'')); await fireEvent.press(screen.getByText('Đối chiếu mã đã nhập'));
    expect(await screen.findByText('Mã này không thuộc toàn bộ tải được giao. Chưa gửi quét.')).toBeOnTheScreen(); expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    for (const [index,item] of workspace().load.items.entries()) {
      await fireEvent.changeText(screen.getByLabelText('Mã kiện nhận tải'),'AP-P-'+item.binding.parcelId.replace(/-/g,'')); await fireEvent.press(screen.getByText('Đối chiếu mã đã nhập'));
      expect(await screen.findByText(`Đã đối chiếu ${index+1}/2 kiện`)).toBeOnTheScreen();
    }
    expect(await screen.findByText('Đã đối chiếu 2/2 kiện')).toBeOnTheScreen(); expect(screen.getByRole('button',{name:'Xác nhận đã kiểm đủ tải'})).toBeDisabled();
    await fireEvent.press(screen.getByRole('checkbox')); await fireEvent.press(screen.getByRole('button',{name:'Xác nhận đã kiểm đủ tải'}));
    expect(await screen.findByText('Đã xác nhận kiểm đủ tải. Đang chờ Station hoàn tất bàn giao.')).toBeOnTheScreen();
    expect(screen.queryByText('Đã hoàn tất bàn giao tại Station.')).toBeNull(); h.service.dispose();
  });
  it.each([false, true])('reopens a confirmed load in a new session without reporting missing scans (released=%s)', async released => {
    const h = harness();
    const value = workspace();
    value.courierConfirmed = true;
    value.opsConfirmed = released;
    value.completed = released ? { movementId: KEY, confirmedAt: '2026-12-06T09:00:00Z' } : null;
    // Station reads scans for the current session, but confirmation and movement survive a new login.
    h.set(parseCourierReleaseWorkspace(value, ID));
    const screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(value)} service={h.service} />);
    await fireEvent.press(screen.getByText('Nhận tải từ Station'));
    await screen.findByTestId('delivery-release-workspace');
    expect(screen.queryByText(/Đã đối chiếu|chưa quét/i)).toBeNull();
    expect(screen.getByText(released ? 'Đã bàn giao 2 kiện' : 'Đã kiểm đủ 2 kiện')).toBeOnTheScreen();
    if (released) {
      expect(screen.getByText(`Mã bàn giao: ${KEY}`)).toBeOnTheScreen();
      expect(screen.queryByText(/chờ Station/i)).toBeNull();
    } else {
      expect(screen.getByText(/chờ Station/i)).toBeOnTheScreen();
      expect(screen.queryByText(/Mã bàn giao|Đã bàn giao/i)).toBeNull();
    }
    expect(screen.queryByText('Quét kiện bằng camera')).toBeNull();
    expect(screen.queryByRole('checkbox')).toBeNull();
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    expect(h.current().scans.parcelIds).toEqual([]);
    h.service.dispose();
  });
  it.each(['missing', 'movement', 'time'] as const)('blocks inconsistent Station readback until the original movement returns (%s)', async change => {
    const h = harness(), released = workspace();
    released.courierConfirmed = released.opsConfirmed = true;
    released.completed = { movementId: KEY, confirmedAt: '2026-12-06T09:00:00Z' };
    h.set(released);
    const ui = await render(<CourierDeliveryReleasePanel selected={selectedLoad(released)} service={h.service} />);
    await fireEvent.press(ui.getByText('Nhận tải từ Station'));
    await ui.findByText('Mã bàn giao: ' + KEY);
    const changed = copy(released);
    if (change === 'movement') changed.completed!.movementId = SHIPMENT;
    if (change === 'time') changed.completed!.confirmedAt = '2026-12-06T09:00:01Z';
    h.set(change === 'missing' ? workspace() : changed);
    await fireEvent.press(ui.getByText('Làm mới nhận tải'));
    expect(ui.queryByTestId('delivery-release-workspace')).toBeNull();
    expect(ui.queryByText('Quét kiện bằng camera')).toBeNull();
    expect(ui.getByText(/không khớp với xác nhận/)).toBeOnTheScreen();
    h.set(released);
    await fireEvent.press(ui.getByText('Làm mới nhận tải'));
    expect(await ui.findByText('Mã bàn giao: ' + KEY)).toBeOnTheScreen();
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    h.service.dispose();
  });
  it('rejects a stale scan and regressed read after Courier confirmation, allowing Station completion and a new scope', async () => {
    const h = harness(), scanned = workspace();
    scanned.scans.parcelIds = scanned.load.items.map(item => item.binding.parcelId);
    scanned.canConfirm = true;
    h.set(scanned);
    await h.service.command(scanned, { operation: 'CONFIRM', body: { loadChecked: true } });
    h.set(workspace());
    await expect(h.service.detail(ID)).rejects.toMatchObject({ code: 'RELEASE_READBACK_MISMATCH' });
    await expect(h.service.command(workspace(), savedScan().input)).rejects.toMatchObject({ code: 'RELEASE_READBACK_MISMATCH' });
    expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
    expect(h.store.setPending).toHaveBeenCalledTimes(1);
    const released = workspace();
    released.courierConfirmed = released.opsConfirmed = true;
    released.completed = { movementId: KEY, confirmedAt: '2026-12-06T09:00:00Z' };
    h.set(released);
    await expect(h.service.detail(ID)).resolves.toEqual(released);
    const original = h.manager.getSnapshot();
    h.manager.set({ ...original, sites: [] });
    h.manager.set(original);
    h.set(workspace());
    await expect(h.service.detail(ID)).resolves.toEqual(workspace());
    h.service.dispose();
  });
  it('shows the outstanding label from the current load and clears it after a scan or a failed refresh', async () => {
    const h = harness();
    const value = workspace();
    const [missing, scanned] = value.load.items.map(({ binding }) => 'AP-P-' + binding.parcelId.replace(/-/g, ''));
    value.scans.parcelIds = [value.load.items[1].binding.parcelId];
    h.set(value);
    const screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
    await fireEvent.press(screen.getByText('Nhận tải từ Station'));
    expect(await screen.findByText(missing)).toBeOnTheScreen();
    expect(screen.queryByText(scanned)).toBeNull();
    expect(screen.getByRole('button', { name: 'Xác nhận đã kiểm đủ tải' })).toBeDisabled();
    h.api.getCourierDeliveryRelease.mockRejectedValueOnce(new CourierApiError({ status: 412, code: 'PRECONDITION_STALE' }));
    await fireEvent.press(screen.getByText('Làm mới nhận tải'));
    await screen.findByText(/Phân công hoặc tải đã thay đổi/);
    expect(screen.queryByText(missing)).toBeNull();
    await fireEvent.press(screen.getByText('Làm mới nhận tải'));
    await screen.findByText(missing);
    await fireEvent.changeText(screen.getByLabelText('Mã kiện nhận tải'), missing);
    await fireEvent.press(screen.getByText('Đối chiếu mã đã nhập'));
    await screen.findByText('Đã đối chiếu 2/2 kiện');
    expect(screen.queryByText(missing)).toBeNull();
    expect(screen.queryByText(/chưa quét/i)).toBeNull();
    expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
    h.service.dispose();
  });
  it('keeps the scanner reachable for large loads and reveals only outstanding labels on demand', async () => {
    const h = harness(), value = workspace(201);
    value.scans.parcelIds = [value.load.items[0].binding.parcelId, value.load.items[3].binding.parcelId];
    h.set(value);
    const screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
    await fireEvent.press(screen.getByText('Nhận tải từ Station'));
    const show = await screen.findByRole('button', { name: 'Xem 199 mã chưa quét' });
    expect(screen.queryAllByText(/^AP-P-/)).toHaveLength(0);
    await fireEvent.press(show);
    expect(screen.getAllByText(/^AP-P-/)).toHaveLength(5);
    await fireEvent.press(screen.getByText('Xem thêm mã chưa quét'));
    expect(screen.getAllByText(/^AP-P-/)).toHaveLength(10);
    for (const id of value.scans.parcelIds) expect(screen.queryByText('AP-P-' + id.replace(/-/g, ''))).toBeNull();
    await fireEvent.press(screen.getByText('Thu gọn mã chưa quét'));
    expect(screen.queryAllByText(/^AP-P-/)).toHaveLength(0);
    expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    h.service.dispose();
  });
  it('reads one exact parcel from an Android camera photo and removes ambiguous photos without sending a scan', async () => {
    const platform = jest.replaceProperty(Platform, 'OS', 'android');
    const h = harness();
    try {
      const [first, second] = workspace().load.items.map(item => ({
        ...item.binding, barcode: 'AP-P-' + item.binding.parcelId.replace(/-/g, ''),
      }));
      mockRequestCameraPermission.mockResolvedValueOnce({ granted: true });
      mockScanLabelPhoto.mockResolvedValueOnce([first.barcode, second.barcode]);
      mockScanLabelPhoto.mockResolvedValueOnce([first.barcode]);
      const screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
      await fireEvent.press(screen.getByText('Nhận tải từ Station'));
      await fireEvent.press(await screen.findByText('Quét kiện bằng camera'));
      const capture = () => screen.getByRole('button', { name: 'Chụp để đọc mã' });
      expect(capture()).toBeDisabled();
      await fireEvent(screen.getByTestId('delivery-release-camera'), 'cameraReady');
      await fireEvent.press(capture());
      expect(await screen.findByText('Trong ảnh có nhiều mã. Hãy đưa một nhãn vào khung.')).toBeOnTheScreen();
      expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
      expect(mockRemoveLabelPhoto).toHaveBeenCalledTimes(1);

      await fireEvent.press(capture());
      expect(await screen.findByText('Đã đối chiếu 1/2 kiện')).toBeOnTheScreen();
      expect(mockScanLabelPhoto).toHaveBeenLastCalledWith('file:///cache/Camera/label.jpg');
      expect(mockRemoveLabelPhoto).toHaveBeenCalledTimes(2);
      expect(h.api.commandCourierDeliveryRelease).toHaveBeenCalledTimes(1);
      expect(h.api.commandCourierDeliveryRelease.mock.calls[0][3]).toEqual({ operation: 'SCAN', body: first });
    } finally {
      h.service.dispose();
      platform.restore();
    }
  });
  it.each(['unmount', 'decoder failure', 'decoder timeout'] as const)('removes the camera photo without sending a scan after %s', async (outcome) => {
    const platform = jest.replaceProperty(Platform, 'OS', 'android');
    const h = harness();
    try {
      const barcode = 'AP-P-' + workspace().load.items[0].binding.parcelId.replace(/-/g, '');
      let finishDecode!: () => void;
      mockRequestCameraPermission.mockResolvedValueOnce({ granted: true });
      mockScanLabelPhoto.mockClear();
      mockRemoveLabelPhoto.mockClear();
      mockScanLabelPhoto.mockImplementationOnce(() => new Promise((resolve, reject) => {
        finishDecode = () => {
          if (outcome === 'decoder failure') reject(new Error('Synthetic native decoder error'));
          else resolve([barcode]);
        };
      }));
      if (outcome === 'decoder timeout') jest.useFakeTimers();
      const screen = await render(<CourierDeliveryReleasePanel selected={selectedLoad(h.current())} service={h.service} />);
      await fireEvent.press(screen.getByText('Nhận tải từ Station'));
      await fireEvent.press(await screen.findByText('Quét kiện bằng camera'));
      await fireEvent(screen.getByTestId('delivery-release-camera'), 'cameraReady');
      await fireEvent.press(screen.getByRole('button', { name: 'Chụp để đọc mã' }));
      await waitFor(() => expect(mockScanLabelPhoto).toHaveBeenCalledTimes(1));

      if (outcome === 'unmount') await screen.unmount();
      if (outcome === 'decoder timeout') {
        await act(async () => { await jest.advanceTimersByTimeAsync(12_000); });
        expect(screen.getByRole('button', { name: 'Chụp để đọc mã' })).toBeEnabled();
        expect(mockRemoveLabelPhoto).toHaveBeenCalledTimes(1);
      }
      await act(async () => { finishDecode(); });

      if (outcome !== 'unmount')
        expect(await screen.findByText('Không đọc được ảnh từ camera. Hãy thử lại hoặc nhập mã trên kiện.')).toBeOnTheScreen();
      expect(mockRemoveLabelPhoto).toHaveBeenCalledTimes(1);
      expect(h.store.setPending).not.toHaveBeenCalled();
      expect(h.api.commandCourierDeliveryRelease).not.toHaveBeenCalled();
    } finally {
      if (outcome === 'decoder timeout') jest.useRealTimers();
      h.service.dispose();
      platform.restore();
    }
  });
  it('Home recovery remains reachable when the original assignment no longer appears', async () => {
    const h = harness(), value=workspace();value.scans.parcelIds=value.load.items.map(item=>item.binding.parcelId);value.canConfirm=true;h.set(value);
    await h.store.setPending({accountId:ACCOUNT,origin:ORIGIN,siteId:SITE,reference:value.load.reference,idempotencyKey:KEY,input:{operation:'CONFIRM',body:{loadChecked:true}}});
    const screen=await render(<CourierDeliveryReleaseRecovery service={h.service}/>);
    await fireEvent.press(await screen.findByText('Khôi phục nhận tải đã lưu'));
    expect(await screen.findByText('Đã khôi phục thao tác nhận tải. Làm mới nhiệm vụ để xem trạng thái hiện hành.')).toBeOnTheScreen();expect(h.pending()).toBeNull();h.service.dispose();
  });
});
