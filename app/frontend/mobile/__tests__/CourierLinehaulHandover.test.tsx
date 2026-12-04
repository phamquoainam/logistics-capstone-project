import { act, fireEvent, render, waitFor } from '@testing-library/react-native';
import React from 'react';

import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { CourierLinehaulHandoverScreen } from '../src/features/handover/CourierLinehaulHandoverScreen';
import { CourierLinehaulHandoverService } from '../src/features/handover/courierLinehaulHandoverService';
import {
  CourierApiError,
  createCourierNativeApiClient,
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

describe('CUR-06 Courier handover consumer', () => {
  test('persists the original key/body/ETag before sending and recovers the same command after an uncertain response', async () => {
    const operationStore = createOperationStore();
    const scanCourierHandover = jest.fn(async () => {
      expect(operationStore.getPending()).toMatchObject({
        kind: 'SCAN',
        accountId: ACCOUNT_ID,
        tripId: TRIP_ID,
        idempotencyKey: OPERATION_KEY,
        etag: ETAG,
        body: { kind: 'SEAL', value: RESULT.workspace.trip.seal.id },
      });
      throw new Error('connection lost after request');
    });
    const getCourierLinehaulCommand = jest.fn(async () => RESULT);
    const api = createApi({ scanCourierHandover, getCourierLinehaulCommand });
    const sessionManager = await createSessionManager(api);
    const service = new CourierLinehaulHandoverService({
      api,
      sessionManager,
      operationStore: operationStore.store,
      createOperationKey: () => OPERATION_KEY,
    });

    await expect(
      service.scan(ACCOUNT_ID, TRIP_ID, ETAG, {
        kind: 'SEAL',
        value: RESULT.workspace.trip.seal.id,
      }),
    ).rejects.toThrow('connection lost after request');

    expect(await operationStore.store.getPending()).toMatchObject({
      idempotencyKey: OPERATION_KEY,
      etag: ETAG,
    });
    await expect(service.reconcilePending(ACCOUNT_ID)).resolves.toBe(true);
    expect(getCourierLinehaulCommand).toHaveBeenCalledWith(
      SESSION.accessToken,
      OPERATION_KEY,
    );
    expect(scanCourierHandover).toHaveBeenCalledTimes(1);
    expect(await operationStore.store.getPending()).toBeNull();
  });

  test('replays the exact persisted operation only when own-key recovery reports no receipt', async () => {
    const operationStore = createOperationStore();
    const scanCourierHandover = jest.fn(async () => RESULT);
    const getCourierLinehaulCommand = jest.fn(async () => {
      throw new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' });
    });
    const api = createApi({ scanCourierHandover, getCourierLinehaulCommand });
    const sessionManager = await createSessionManager(api);
    const service = new CourierLinehaulHandoverService({
      api,
      sessionManager,
      operationStore: operationStore.store,
      createOperationKey: () => OPERATION_KEY,
    });

    await operationStore.store.setPending({
      kind: 'SCAN',
      accountId: ACCOUNT_ID,
      tripId: TRIP_ID,
      idempotencyKey: OPERATION_KEY,
      etag: ETAG,
      body: { kind: 'PARCEL', value: RESULT.workspace.trip.items[0].barcode },
    });

    await expect(service.reconcilePending(ACCOUNT_ID)).resolves.toBe(true);
    expect(scanCourierHandover).toHaveBeenCalledWith(
      SESSION.accessToken,
      TRIP_ID,
      OPERATION_KEY,
      ETAG,
      { kind: 'PARCEL', value: RESULT.workspace.trip.items[0].barcode },
    );
    expect(await operationStore.store.getPending()).toBeNull();
  });

  test('fails closed without sending a scan when SecureStore cannot journal it', async () => {
    const scanCourierHandover = jest.fn(async () => RESULT);
    const api = createApi({ scanCourierHandover });
    const sessionManager = await createSessionManager(api);
    const operationStore: CourierLinehaulOperationStore = {
      getPending: async () => null,
      setPending: async () => {
        throw new Error('LINEHAUL_SECURE_STORAGE_UNAVAILABLE');
      },
      clearPending: async () => {},
    };
    const service = new CourierLinehaulHandoverService({
      api,
      sessionManager,
      operationStore,
      createOperationKey: () => OPERATION_KEY,
    });

    await expect(
      service.scan(ACCOUNT_ID, TRIP_ID, ETAG, {
        kind: 'SEAL',
        value: RESULT.workspace.trip.seal.id,
      }),
    ).rejects.toThrow('LINEHAUL_SECURE_STORAGE_UNAVAILABLE');
    expect(scanCourierHandover).not.toHaveBeenCalled();
  });
});

describe('Courier handover API wire', () => {
  test('rejects an HTTP API base URL', () => {
    expect(() => createCourierNativeApiClient({
      baseUrl: 'http://localhost:5443',
    })).toThrow('COURIER_HTTPS_REQUIRED');
  });

  test('accepts HTTP 201 Created for a new handover command', async () => {
    const fetchMock = jest.fn(async () =>
      new Response(JSON.stringify(RESULT), {
        status: 201,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
    const client = createCourierNativeApiClient({
      baseUrl: 'https://localhost:5443',
      fetchImpl: fetchMock as unknown as typeof globalThis.fetch,
    });

    await expect(
      client.scanCourierHandover(
        SESSION.accessToken,
        TRIP_ID,
        OPERATION_KEY,
        ETAG,
        { kind: 'SEAL', value: RESULT.workspace.trip.seal.id },
      ),
    ).resolves.toEqual(RESULT);
  });

  test('sends authenticated native scan with original idempotency key and Trip ETag', async () => {
    const fetchMock = jest
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify(RESULT.workspace), {
          status: 200,
          headers: { 'Content-Type': 'application/json', ETag: ETAG },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify(RESULT), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      );
    const client = createCourierNativeApiClient({
      baseUrl: 'https://localhost:5443/',
      fetchImpl: fetchMock as unknown as typeof globalThis.fetch,
    });

    const detail = await client.getCourierHandover(SESSION.accessToken, TRIP_ID);
    expect(detail.etag).toBe(ETAG);
    await client.scanCourierHandover(
      SESSION.accessToken,
      TRIP_ID,
      OPERATION_KEY,
      detail.etag,
      { kind: 'SEAL', value: RESULT.workspace.trip.seal.id },
    );

    const [url, init] = fetchMock.mock.calls[1] as unknown as [string, RequestInit];
    expect(url).toBe(
      `https://localhost:5443/api/v1/courier/trips/${TRIP_ID}/handover/scans`,
    );
    expect(init.method).toBe('POST');
    expect(init.credentials).toBe('omit');
    expect(init.body).toBe(
      JSON.stringify({ kind: 'SEAL', value: RESULT.workspace.trip.seal.id }),
    );
    expect(init.headers).toMatchObject({
      Authorization: `Bearer ${SESSION.accessToken}`,
      'Idempotency-Key': OPERATION_KEY,
      'If-Match': ETAG,
      'Cache-Control': 'no-store',
    });
  });

  test('rejects a workspace response whose ETag does not match the Trip version', async () => {
    const fetchMock = jest.fn(async () =>
      new Response(JSON.stringify(RESULT.workspace), {
        status: 200,
        headers: { 'Content-Type': 'application/json', ETag: '"i2"' },
      }),
    );
    const client = createCourierNativeApiClient({
      baseUrl: 'https://localhost:5443',
      fetchImpl: fetchMock as unknown as typeof globalThis.fetch,
    });

    await expect(
      client.getCourierHandover(SESSION.accessToken, TRIP_ID),
    ).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
  });

  test('camera scans and Courier checklist do not perform the Operations custody transition', async () => {
    const sealScannedWorkspace: CourierLinehaulWorkspace = {
      ...RESULT.workspace,
      scans: { sealVerified: true, parcelIds: [] },
    };
    const parcelsScannedWorkspace: CourierLinehaulWorkspace = {
      ...RESULT.workspace,
      scans: {
        sealVerified: true,
        parcelIds: [RESULT.workspace.trip.items[0].parcelId],
      },
    };
    const driverConfirmedWorkspace: CourierLinehaulWorkspace = {
      ...parcelsScannedWorkspace,
      driverConfirmed: true,
    };
    const confirmResult: CourierLinehaulResult = {
      workspace: driverConfirmedWorkspace,
      receipt: {
        ...RESULT.receipt,
        operation: 'HANDOVER_COURIER_CONFIRM',
        outcome: 'DRIVER_CONFIRMED',
      },
    };
    const getCourierHandover = jest
      .fn()
      .mockResolvedValueOnce({ workspace: RESULT.workspace, etag: ETAG })
      .mockResolvedValueOnce({ workspace: sealScannedWorkspace, etag: ETAG })
      .mockResolvedValueOnce({ workspace: parcelsScannedWorkspace, etag: ETAG })
      .mockResolvedValueOnce({ workspace: driverConfirmedWorkspace, etag: ETAG });
    const scanCourierHandover = jest
      .fn()
      .mockResolvedValueOnce({ ...RESULT, workspace: sealScannedWorkspace })
      .mockResolvedValueOnce({ ...RESULT, workspace: parcelsScannedWorkspace });
    const confirmCourierHandover = jest.fn(async () => confirmResult);
    const trip = RESULT.workspace.trip;
    const api = createApi({
      getCourierHandovers: async () => ({
        items: [
          {
            id: trip.id,
            code: trip.code,
            version: trip.version,
            state: trip.state,
            manifestId: trip.manifestId,
            manifestVersion: trip.manifestVersion,
            route: trip.route,
            assignment: trip.assignment,
            createdAt: trip.createdAt,
            updatedAt: trip.updatedAt,
            sealId: trip.seal.id,
            itemCount: trip.items.length,
          },
        ],
        total: 1,
        nextAfter: null,
      }),
      getCourierHandover,
      scanCourierHandover,
      confirmCourierHandover,
    });
    const sessionManager = await createSessionManager(api);
    const operationStore = createOperationStore();
    const service = new CourierLinehaulHandoverService({
      api,
      sessionManager,
      operationStore: operationStore.store,
      createOperationKey: jest
        .fn()
        .mockReturnValueOnce(OPERATION_KEY)
        .mockReturnValueOnce('eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee')
        .mockReturnValueOnce('ffffffff-ffff-4fff-8fff-ffffffffffff'),
    });
    const scanSpy = jest.spyOn(service, 'scan');
    const screen = await render(
      <CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />,
    );

    await screen.findByTestId('handover-camera');
    const sealScanHandler = screen.getByTestId('handover-camera').props
      .onBarcodeScanned as ((event: { data: string }) => Promise<void>) | undefined;
    if (!sealScanHandler) throw new Error('Camera scan handler was not attached.');
    await act(async () => sealScanHandler({ data: RESULT.workspace.trip.seal.id }));
    expect(scanSpy).toHaveBeenCalled();
    await waitFor(() => {
      expect(scanCourierHandover).toHaveBeenCalledWith(
        SESSION.accessToken,
        TRIP_ID,
        OPERATION_KEY,
        ETAG,
        { kind: 'SEAL', value: RESULT.workspace.trip.seal.id },
      );
    });

    const parcelScanHandler = screen.getByTestId('handover-camera').props
      .onBarcodeScanned as ((event: { data: string }) => Promise<void>) | undefined;
    if (!parcelScanHandler) throw new Error('Camera scan handler was not attached.');
    await act(async () => parcelScanHandler({
      data: RESULT.workspace.trip.items[0].barcode,
    }));
    await waitFor(() => expect(scanCourierHandover).toHaveBeenCalledTimes(2));
    expect(await screen.findByTestId('handover-vehicle-check')).toBeOnTheScreen();
    expect(confirmCourierHandover).not.toHaveBeenCalled();

    await fireEvent.press(screen.getByTestId('handover-vehicle-check'));
    await fireEvent.press(screen.getByTestId('handover-load-check'));
    await fireEvent.press(screen.getByTestId('handover-courier-confirm'));

    await waitFor(() => expect(confirmCourierHandover).toHaveBeenCalledWith(
      SESSION.accessToken,
      TRIP_ID,
      'ffffffff-ffff-4fff-8fff-ffffffffffff',
      ETAG,
      { vehicleChecked: true, loadChecked: true },
    ));
    expect(await screen.findByText(/chờ xác nhận cuối cùng của Operations/i)).toBeOnTheScreen();
    expect(confirmResult.workspace.trip.state).toBe('ASSIGNED');
    expect(confirmResult.workspace.handover).toBeNull();
  });
});
