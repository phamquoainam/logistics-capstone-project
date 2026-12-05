import { act, fireEvent, render, waitFor } from '@testing-library/react-native';
import React from 'react';

import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { CourierLinehaulHandoverScreen } from '../src/features/handover/CourierLinehaulHandoverScreen';
import { CourierLinehaulHandoverService } from '../src/features/handover/courierLinehaulHandoverService';
import {
  CourierApiError,
  type CourierLinehaulResult,
  type CourierLinehaulWorkspace,
  type CourierNativeApiClient,
  type NativeSession,
} from '../src/platform/api/courierNativeApi';
import type {
  CourierLinehaulOperationStore,
  PendingCourierLinehaulOperation,
} from '../src/platform/secure-storage/courierLinehaulOperationStorage';

jest.mock('expo-camera', () => {
  const ReactModule = jest.requireActual('react') as typeof import('react');
  const ReactNative = jest.requireActual('react-native') as typeof import('react-native');
  const CameraMock = ReactNative.View as React.ComponentType<{
    testID?: string;
    onBarcodeScanned?: (event: { data: string }) => void;
  }>;
  return {
    CameraView: (props: {
      testID?: string;
      onBarcodeScanned?: (event: { data: string }) => void;
    }) => ReactModule.createElement(CameraMock, props),
    useCameraPermissions: () => [{ granted: true }, jest.fn()],
  };
});

const ACCOUNT_ID = '11111111-1111-4111-8111-111111111111';
const TRIP_ID = '22222222-2222-4222-8222-222222222222';
const OPERATION_KEY = '33333333-3333-4333-8333-333333333333';
const ETAG = '"i1"';

const SESSION: NativeSession = {
  accountId: ACCOUNT_ID,
  accessToken: 'courier-access-token',
  refreshToken: 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAw',
  expiresAt: '2026-12-02T08:15:00Z',
  absoluteExpiresAt: '2026-12-02T16:00:00Z',
};

const RESULT: CourierLinehaulResult = {
  workspace: {
    trip: {
      id: TRIP_ID,
      code: `AP-T-${'a'.repeat(32)}`,
      version: 1,
      state: 'ASSIGNED',
      manifestId: '44444444-4444-4444-8444-444444444444',
      manifestVersion: 1,
      seal: {
        id: '55555555-5555-4555-8555-555555555555',
        manifestVersion: 1,
        sealedAt: '2026-12-02T08:00:00Z',
      },
      route: {
        originSiteId: '66666666-6666-4666-8666-666666666666',
        originSiteVersion: 1,
        destinationSiteId: '77777777-7777-4777-8777-777777777777',
        destinationCode: 'HUB-HCM-01',
        destinationSiteVersion: 1,
        linkId: '88888888-8888-4888-8888-888888888888',
        linkVersion: 1,
        datasetVersion: 'ROUTES-1',
        serviceCode: 'STANDARD',
        originAreaCode: 'HCM',
        destinationAreaCode: 'HCM',
        effectiveFrom: '2026-12-01T00:00:00Z',
        effectiveTo: null,
      },
      assignment: {
        id: '99999999-9999-4999-8999-999999999999',
        version: 1,
        driverId: ACCOUNT_ID,
        driverDisplayName: 'Courier',
      },
      items: [
        {
          parcelId: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
          shipmentId: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
          barcode: `AP-P-${'c'.repeat(32)}`,
        },
      ],
      createdAt: '2026-12-02T08:00:00Z',
      updatedAt: '2026-12-02T08:00:00Z',
      provenance: 'LOCAL_TEST',
    },
    scans: { sealVerified: false, parcelIds: [] },
    driverConfirmed: false,
    handover: null,
    canHandover: false,
  },
  receipt: {
    operationId: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
    targetId: TRIP_ID,
    operation: 'HANDOVER_COURIER_SCAN',
    committedVersion: 1,
    outcome: 'SCAN_RECORDED',
    replayed: false,
  },
};

function createApi(
  overrides: Partial<CourierNativeApiClient> = {},
): CourierNativeApiClient {
  return {
    activate: async () => {},
    login: async () => SESSION,
    refresh: async () => SESSION,
    logout: async () => {},
    getMe: async () => ({
      accountId: ACCOUNT_ID,
      displayName: 'Courier',
      securityVersion: 1,
    }),
    requestRecovery: async () => {},
    confirmRecovery: async () => {},
    getSites: async () => ({ items: [] }),
    getCourierHandovers: async () => ({ items: [], total: 0, nextAfter: null }),
    getCourierHandover: async () => ({ workspace: RESULT.workspace, etag: ETAG }),
    scanCourierHandover: async () => RESULT,
    confirmCourierHandover: async () => RESULT,
    getCourierLinehaulCommand: async () => RESULT,
    getCourierTransportTrips: async () => ({ items: [], total: 0, nextAfter: null }),
    getCourierTransportWorkspace: async () => {
      throw new Error('not called');
    },
    departCourierTrip: async () => {
      throw new Error('not called');
    },
    arriveCourierTrip: async () => {
      throw new Error('not called');
    },
    getCourierTransportCommand: async () => {
      throw new Error('not called');
    },
    ...overrides,
  };
}

function createOperationStore() {
  let pending: PendingCourierLinehaulOperation | null = null;
  const store: CourierLinehaulOperationStore = {
    getPending: async () => pending,
    setPending: async (operation) => {
      pending = operation;
    },
    clearPending: async () => {
      pending = null;
    },
  };
  return {
    store,
    getPending: () => pending,
  };
}

async function createSessionManager(api: CourierNativeApiClient) {
  const manager = new CourierAuthSessionManager({
    api,
    tokenStore: {
      getRefreshToken: async () => SESSION.refreshToken,
      setRefreshToken: async () => {},
      clearRefreshToken: async () => {},
    },
  });
  await manager.login('courier@argopost.local', 'password');
  return manager;
}


function summaryOf(workspace: CourierLinehaulWorkspace) {
  const trip = workspace.trip;
  return {
    id: trip.id, code: trip.code, version: trip.version, state: trip.state,
    manifestId: trip.manifestId, manifestVersion: trip.manifestVersion,
    route: trip.route, assignment: trip.assignment, createdAt: trip.createdAt,
    updatedAt: trip.updatedAt, sealId: trip.seal.id, itemCount: trip.items.length,
  };
}

function serviceFor(api: CourierNativeApiClient, sessionManager: CourierAuthSessionManager, operationStore = createOperationStore().store) {
  return new CourierLinehaulHandoverService({
    api, sessionManager, operationStore,
    createOperationKey: () => OPERATION_KEY,
  });
}

test('resource denial on reload removes previously visible private Parcel detail and scanner', async () => {
  const getCourierHandover = jest.fn()
    .mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG })
    .mockRejectedValueOnce(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  const api = createApi({
    getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace)], total: 1, nextAfter: null }),
    getCourierHandover,
  });
  const manager = await createSessionManager(api);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceFor(api, manager)} />);
  await screen.findByTestId('handover-camera');
  expect(screen.getByText(RESULT.workspace.trip.items[0].barcode)).toBeOnTheScreen();
  await fireEvent.press(screen.getByTestId('handover-refresh'));
  await screen.findByTestId('handover-error');
  expect(screen.queryByText(RESULT.workspace.trip.items[0].barcode)).toBeNull();
  expect(screen.queryByTestId('handover-camera')).toBeNull();
});

test('late detail from an earlier Trip selection cannot replace the currently selected Trip', async () => {
  const secondId = 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee';
  const secondBarcode = `AP-P-${'f'.repeat(32)}`;
  const secondWorkspace: CourierLinehaulWorkspace = {
    ...RESULT.workspace,
    trip: { ...RESULT.workspace.trip, id: secondId, code: `AP-T-${'e'.repeat(32)}`,
      items: [{ ...RESULT.workspace.trip.items[0], barcode: secondBarcode }] },
  };
  let releaseEarlier: (value: { workspace: CourierLinehaulWorkspace; etag: string }) => void = () => {
    throw new Error('Earlier request was not started');
  };
  const earlier = new Promise<{ workspace: CourierLinehaulWorkspace; etag: string }>((resolve) => { releaseEarlier = resolve; });
  const getCourierHandover = jest.fn()
    .mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG })
    .mockImplementationOnce(() => earlier)
    .mockResolvedValueOnce({ workspace: secondWorkspace, etag: ETAG });
  const api = createApi({
    getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace), summaryOf(secondWorkspace)], total: 2, nextAfter: null }),
    getCourierHandover,
  });
  const manager = await createSessionManager(api);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceFor(api, manager)} />);
  await screen.findByTestId('handover-camera');
  await fireEvent.press(screen.getByTestId(`handover-trip-${TRIP_ID}`));
  await waitFor(() => expect(getCourierHandover).toHaveBeenCalledTimes(2));
  await fireEvent.press(screen.getByTestId(`handover-trip-${secondId}`));
  await screen.findByText(secondBarcode);
  await act(async () => releaseEarlier({ workspace: RESULT.workspace, etag: ETAG }));
  expect(screen.queryByText(RESULT.workspace.trip.items[0].barcode)).toBeNull();
  expect(screen.getByText(secondBarcode)).toBeOnTheScreen();
});


test.each([401, 403])('HTTP %i on reload clears private details and scanner', async (status) => {
  const getCourierHandover = jest.fn()
    .mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG })
    .mockRejectedValue(new CourierApiError({ status, code: 'RESOURCE_DENIED' }));
  const api = createApi({
    getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace)], total: 1, nextAfter: null }),
    getCourierHandover,
  });
  const manager = await createSessionManager(api);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceFor(api, manager)} />);
  await screen.findByTestId('handover-camera');
  await fireEvent.press(screen.getByTestId('handover-refresh'));
  await screen.findByTestId('handover-error');
  expect(screen.queryByText(RESULT.workspace.trip.items[0].barcode)).toBeNull();
  expect(screen.queryByTestId('handover-camera')).toBeNull();
});

function pendingDetail() {
  let resolve!: (value: { workspace: CourierLinehaulWorkspace; etag: string }) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<{ workspace: CourierLinehaulWorkspace; etag: string }>((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve, reject };
}

function anotherWorkspace(): CourierLinehaulWorkspace {
  return { ...RESULT.workspace, trip: { ...RESULT.workspace.trip,
    id: 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee', code: `AP-T-${'e'.repeat(32)}`,
    items: [{ parcelId: 'ffffffff-ffff-4fff-8fff-ffffffffffff', shipmentId: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc', barcode: `AP-P-${'f'.repeat(32)}` }],
  } };
}

test('a late denial from Trip A cannot clear or add an error to current Trip B', async () => {
  const second = anotherWorkspace(); const earlier = pendingDetail();
  const getCourierHandover = jest.fn()
    .mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG })
    .mockImplementationOnce(() => earlier.promise)
    .mockResolvedValueOnce({ workspace: second, etag: ETAG });
  const api = createApi({ getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace), summaryOf(second)], total: 2, nextAfter: null }), getCourierHandover });
  const manager = await createSessionManager(api);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceFor(api, manager)} />);
  await screen.findByTestId('handover-camera');
  await fireEvent.press(screen.getByTestId(`handover-trip-${TRIP_ID}`));
  await waitFor(() => expect(getCourierHandover).toHaveBeenCalledTimes(2));
  await fireEvent.press(screen.getByTestId(`handover-trip-${second.trip.id}`));
  await screen.findByText(second.trip.items[0].barcode);
  await act(async () => earlier.reject(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' })));
  expect(screen.getByText(second.trip.items[0].barcode)).toBeOnTheScreen();
  expect(screen.queryByTestId('handover-error')).toBeNull();
});

test('A to B to A ignores the older A response even when the current Trip ID matches', async () => {
  const second = anotherWorkspace(); const earlier = pendingDetail();
  const newer: CourierLinehaulWorkspace = { ...RESULT.workspace, trip: { ...RESULT.workspace.trip, version: 2 }, scans: { sealVerified: true, parcelIds: [] } };
  const getCourierHandover = jest.fn()
    .mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG })
    .mockImplementationOnce(() => earlier.promise)
    .mockResolvedValueOnce({ workspace: second, etag: ETAG })
    .mockResolvedValueOnce({ workspace: newer, etag: '"i2"' });
  const api = createApi({ getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace), summaryOf(second)], total: 2, nextAfter: null }), getCourierHandover });
  const manager = await createSessionManager(api);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceFor(api, manager)} />);
  await screen.findByTestId('handover-camera');
  await fireEvent.press(screen.getByTestId(`handover-trip-${TRIP_ID}`));
  await waitFor(() => expect(getCourierHandover).toHaveBeenCalledTimes(2));
  await fireEvent.press(screen.getByTestId(`handover-trip-${second.trip.id}`));
  await screen.findByText(second.trip.items[0].barcode);
  await fireEvent.press(screen.getByTestId(`handover-trip-${TRIP_ID}`));
  await screen.findByText('Đã quét 0 / 1 kiện.');
  await act(async () => earlier.resolve({ workspace: RESULT.workspace, etag: ETAG }));
  expect(screen.getByText('Đã quét 0 / 1 kiện.')).toBeOnTheScreen();
});

test('a denied scan hides private data but retains the original pending key and payload', async () => {
  const pending = createOperationStore();
  const scan = jest.fn().mockRejectedValue(new CourierApiError({ status: 403, code: 'PERMISSION_DENIED' }));
  const api = createApi({ getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace)], total: 1, nextAfter: null }), scanCourierHandover: scan });
  const manager = await createSessionManager(api);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceFor(api, manager, pending.store)} />);
  const camera = await screen.findByTestId('handover-camera');
  const onScan = camera.props.onBarcodeScanned as (event: { data: string }) => Promise<void>;
  await act(async () => onScan({ data: RESULT.workspace.trip.seal.id }));
  await screen.findByTestId('handover-error');
  expect(screen.queryByText(RESULT.workspace.trip.items[0].barcode)).toBeNull();
  expect(screen.queryByTestId('handover-camera')).toBeNull();
  expect(scan).toHaveBeenCalledTimes(1);
  expect(pending.getPending()).toEqual({ kind: 'SCAN', accountId: ACCOUNT_ID, tripId: TRIP_ID, etag: ETAG, idempotencyKey: OPERATION_KEY, body: { kind: 'SEAL', value: RESULT.workspace.trip.seal.id } });
});

test('acknowledged scan followed by detail404 clears the view without recreating a pending command', async () => {
  const pending = createOperationStore(); const scan = jest.fn().mockResolvedValue(RESULT);
  const getCourierHandover = jest.fn().mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG }).mockRejectedValue(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  const api = createApi({ getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace)], total: 1, nextAfter: null }), getCourierHandover, scanCourierHandover: scan });
  const manager = await createSessionManager(api);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceFor(api, manager, pending.store)} />);
  const camera = await screen.findByTestId('handover-camera');
  await act(async () => (camera.props.onBarcodeScanned as (event: { data: string }) => Promise<void>)({ data: RESULT.workspace.trip.seal.id }));
  await screen.findByTestId('handover-error');
  expect(screen.queryByText(RESULT.workspace.trip.items[0].barcode)).toBeNull();
  expect(screen.queryByTestId('handover-camera')).toBeNull();
  expect(scan).toHaveBeenCalledTimes(1); expect(pending.getPending()).toBeNull();
});


test('a new service context immediately drops private state and ignores the old context response', async () => {
  const second = anotherWorkspace(); const earlier = pendingDetail();
  const oldDetail = jest.fn().mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG }).mockImplementationOnce(() => earlier.promise);
  const apiA = createApi({ getCourierHandovers: async () => ({ items: [summaryOf(RESULT.workspace)], total: 1, nextAfter: null }), getCourierHandover: oldDetail });
  const managerA = await createSessionManager(apiA);
  const serviceA = serviceFor(apiA, managerA);
  const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceA} />);
  await screen.findByTestId('handover-camera');
  await fireEvent.press(screen.getByTestId(`handover-trip-${TRIP_ID}`));
  await waitFor(() => expect(oldDetail).toHaveBeenCalledTimes(2));
  const apiB = createApi({ getCourierHandovers: async () => ({ items: [summaryOf(second)], total: 1, nextAfter: null }), getCourierHandover: async () => ({ workspace: second, etag: ETAG }) });
  const serviceB = serviceFor(apiB, await createSessionManager(apiB));
  await screen.rerender(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={serviceB} />);
  await screen.findByText(second.trip.items[0].barcode);
  await act(async () => earlier.resolve({ workspace: RESULT.workspace, etag: ETAG }));
  expect(screen.queryByText(RESULT.workspace.trip.items[0].barcode)).toBeNull();
  expect(screen.getByText(second.trip.items[0].barcode)).toBeOnTheScreen();
});
