import { act, fireEvent, render, userEvent, waitFor } from '@testing-library/react-native';
import React from 'react';

import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { CourierLinehaulHandoverScreen } from '../src/features/handover/CourierLinehaulHandoverScreen';
import { CourierLinehaulHandoverService } from '../src/features/handover/courierLinehaulHandoverService';
import { CourierLinehaulTransportScreen } from '../src/features/transport/CourierLinehaulTransportScreen';
import {
  CourierApiError,
  createCourierNativeApiClient,
  type CourierLinehaulResult,
  type CourierLinehaulTransportResult,
  type CourierLinehaulTransportWorkspace,
  type CourierLinehaulWorkspace,
  type CourierNativeApiClient,
  type NativeSession,
} from '../src/platform/api/courierNativeApi';
import type {
  CourierLinehaulOperationStore,
  PendingCourierLinehaulOperation,
} from '../src/platform/secure-storage/courierLinehaulOperationStorage';
import { ExpoCourierLinehaulOperationStore } from '../src/platform/secure-storage/courierLinehaulOperationStorage';

jest.mock('expo-secure-store', () => {
  let stored: string | null = null;
  return {
    isAvailableAsync: jest.fn(async () => true),
    getItemAsync: jest.fn(async () => stored),
    setItemAsync: jest.fn(async (_key: string, value: string) => {
      stored = value;
    }),
    deleteItemAsync: jest.fn(async () => {
      stored = null;
    }),
    WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'WHEN_UNLOCKED_THIS_DEVICE_ONLY',
  };
});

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
const TRANSPORT_HANDOVER_ID = 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee';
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

const TRANSPORT_WORKSPACE: CourierLinehaulTransportWorkspace = {
  schemaVersion: 'LINEHAUL_TRANSPORT_1',
  trip: {
    ...RESULT.workspace.trip,
    state: 'HANDOVER_CONFIRMED',
  },
  handoverId: TRANSPORT_HANDOVER_ID,
  departure: null,
  arrival: null,
  courierHeldParcelIds: [RESULT.workspace.trip.items[0].parcelId],
  canDepart: true,
  canArrive: false,
};

const DEPARTED_RESULT: CourierLinehaulTransportResult = {
  workspace: {
    ...TRANSPORT_WORKSPACE,
    trip: {
      ...TRANSPORT_WORKSPACE.trip,
      version: 2,
      state: 'IN_TRANSIT',
    },
    departure: {
      id: 'ffffffff-ffff-4fff-8fff-ffffffffffff',
      operation: 'DEPART',
      tripVersion: 2,
      occurredAt: '2026-12-02T09:00:00Z',
      handoverId: TRANSPORT_HANDOVER_ID,
      departureEventId: null,
    },
    canDepart: false,
    canArrive: true,
  },
  receipt: {
    operationId: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
    targetId: TRIP_ID,
    operation: 'TRANSPORT_DEPART',
    committedVersion: 2,
    outcome: 'COMMITTED',
    replayed: false,
  },
};

const ARRIVED_RESULT: CourierLinehaulTransportResult = {
  workspace: {
    ...DEPARTED_RESULT.workspace,
    trip: {
      ...DEPARTED_RESULT.workspace.trip,
      version: 3,
      state: 'ARRIVED',
    },
    arrival: {
      id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaab',
      operation: 'ARRIVE',
      tripVersion: 3,
      occurredAt: '2026-12-02T10:00:00Z',
      handoverId: TRANSPORT_HANDOVER_ID,
      departureEventId: 'ffffffff-ffff-4fff-8fff-ffffffffffff',
    },
    canArrive: false,
  },
  receipt: {
    operationId: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
    targetId: TRIP_ID,
    operation: 'TRANSPORT_ARRIVE',
    committedVersion: 3,
    outcome: 'COMMITTED',
    replayed: false,
  },
};

function handoverPage(workspaces: CourierLinehaulWorkspace[]) {
  return {
    items: workspaces.map(({ trip }) => ({
      id: trip.id, code: trip.code, version: trip.version, state: trip.state,
      manifestId: trip.manifestId, manifestVersion: trip.manifestVersion,
      route: trip.route, assignment: trip.assignment, createdAt: trip.createdAt,
      updatedAt: trip.updatedAt, sealId: trip.seal.id, itemCount: trip.items.length,
    })),
    total: workspaces.length,
    nextAfter: null,
  };
}

function denyCamera() {
  const camera = jest.requireMock('expo-camera') as {
    useCameraPermissions: () => [{ granted: boolean }, () => Promise<{ granted: boolean }>];
  };
  const requestPermission = jest.fn(async () => ({ granted: false }));
  const permissionSpy = jest.spyOn(camera, 'useCameraPermissions')
    .mockReturnValue([{ granted: false }, requestPermission]);
  return { permissionSpy, requestPermission };
}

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

describe('CUR-06 Courier handover consumer', () => {
  test.each(['DEPART', 'ARRIVE'] as const)(
    'securely persists the empty-body %s operation type',
    async (kind) => {
      const store = new ExpoCourierLinehaulOperationStore();
      const operation: PendingCourierLinehaulOperation = {
        kind,
        accountId: ACCOUNT_ID,
        tripId: TRIP_ID,
        idempotencyKey: OPERATION_KEY,
        etag: ETAG,
        body: {},
      };

      await store.setPending(operation);

      expect(await store.getPending()).toEqual(operation);
    },
  );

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

  test('a late handover 404 cannot replay the original scan after logout', async () => {
    const operations = createOperationStore();
    const scanCourierHandover = jest.fn(async () => RESULT);
    let finish!: () => void;
    const waiting = new Promise<void>(resolve => { finish = resolve; });
    let started!: () => void;
    const reading = new Promise<void>(resolve => { started = resolve; });
    const api = createApi({
      scanCourierHandover,
      getCourierLinehaulCommand: async () => {
        started();
        await waiting;
        throw new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' });
      },
    });
    const sessionManager = await createSessionManager(api);
    const service = new CourierLinehaulHandoverService({ api, sessionManager, operationStore: operations.store });
    await operations.store.setPending({
      kind: 'SCAN', accountId: ACCOUNT_ID, tripId: TRIP_ID, idempotencyKey: OPERATION_KEY,
      etag: ETAG, body: { kind: 'PARCEL', value: RESULT.workspace.trip.items[0].barcode },
    });
    const recovery = service.reconcilePending(ACCOUNT_ID);
    await reading;
    await sessionManager.logout();
    finish();
    await expect(recovery).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
    expect(scanCourierHandover).not.toHaveBeenCalled();
    expect(operations.getPending()?.idempotencyKey).toBe(OPERATION_KEY);
  });

  test.each(['SCAN', 'DEPART'] as const)('a delayed %s journal write cannot borrow a new login', async kind => {
    const scanCourierHandover = jest.fn(async () => RESULT);
    const departCourierTrip = jest.fn(async () => { throw new Error('unexpected departure'); });
    const api = createApi({ scanCourierHandover, departCourierTrip });
    const sessionManager = await createSessionManager(api);
    let finish!: () => void;
    const waiting = new Promise<void>(resolve => { finish = resolve; });
    let started!: () => void;
    const writing = new Promise<void>(resolve => { started = resolve; });
    const operations = createOperationStore();
    const service = new CourierLinehaulHandoverService({
      api, sessionManager, createOperationKey: () => OPERATION_KEY,
      operationStore: {
        ...operations.store,
        setPending: async operation => {
          await operations.store.setPending(operation);
          started();
          await waiting;
        },
      },
    });
    const result = kind === 'SCAN'
      ? service.scan(ACCOUNT_ID, TRIP_ID, ETAG, { kind: 'PARCEL', value: RESULT.workspace.trip.items[0].barcode })
      : service.depart(ACCOUNT_ID, TRIP_ID, ETAG);
    await writing;
    await sessionManager.logout();
    await sessionManager.login('courier@argopost.local', 'password');
    finish();
    await expect(result).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
    expect(scanCourierHandover).not.toHaveBeenCalled();
    expect(departCourierTrip).not.toHaveBeenCalled();
    expect(operations.getPending()?.idempotencyKey).toBe(OPERATION_KEY);
    expect(sessionManager.getSnapshot().status).toBe('AUTHENTICATED');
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

  test('journals DEPART and recovers by the original key before replaying the exact request', async () => {
    const operationStore = createOperationStore();
    const departCourierTrip = jest
      .fn()
      .mockImplementationOnce(async () => {
        expect(operationStore.getPending()).toMatchObject({
          kind: 'DEPART',
          accountId: ACCOUNT_ID,
          tripId: TRIP_ID,
          idempotencyKey: OPERATION_KEY,
          etag: ETAG,
          body: {},
        });
        throw new Error('connection lost after request');
      })
      .mockResolvedValueOnce(DEPARTED_RESULT);
    const getCourierTransportCommand = jest.fn(async () => {
      throw new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' });
    });
    const api = createApi({ departCourierTrip, getCourierTransportCommand });
    const sessionManager = await createSessionManager(api);
    const service = new CourierLinehaulHandoverService({
      api,
      sessionManager,
      operationStore: operationStore.store,
      createOperationKey: () => OPERATION_KEY,
    });

    await expect(service.depart(ACCOUNT_ID, TRIP_ID, ETAG)).rejects.toThrow(
      'connection lost after request',
    );
    await expect(service.reconcilePending(ACCOUNT_ID)).resolves.toBe(true);

    expect(getCourierTransportCommand).toHaveBeenCalledWith(
      SESSION.accessToken,
      OPERATION_KEY,
    );
    expect(departCourierTrip).toHaveBeenNthCalledWith(
      2,
      SESSION.accessToken,
      TRIP_ID,
      OPERATION_KEY,
      ETAG,
      {},
    );
    expect(await operationStore.store.getPending()).toBeNull();
  });

  test('submits ARRIVE as a separately journaled transport command', async () => {
    const operationStore = createOperationStore();
    const arriveCourierTrip = jest.fn(async () => ARRIVED_RESULT);
    const api = createApi({ arriveCourierTrip });
    const sessionManager = await createSessionManager(api);
    const service = new CourierLinehaulHandoverService({
      api,
      sessionManager,
      operationStore: operationStore.store,
      createOperationKey: () => OPERATION_KEY,
    });

    await expect(service.arrive(ACCOUNT_ID, TRIP_ID, '"i2"')).resolves.toEqual(
      ARRIVED_RESULT,
    );
    expect(arriveCourierTrip).toHaveBeenCalledWith(
      SESSION.accessToken,
      TRIP_ID,
      OPERATION_KEY,
      '"i2"',
      {},
    );
    expect(await operationStore.store.getPending()).toBeNull();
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

  describe('Courier transport consumer', () => {
    test('shows and submits only the server-authorized DEPART action', async () => {
      const trip = TRANSPORT_WORKSPACE.trip;
      const getCourierTransportWorkspace = jest.fn(async () => ({
        workspace: TRANSPORT_WORKSPACE,
        etag: ETAG,
      }));
      const departCourierTrip = jest.fn(async () => DEPARTED_RESULT);
      const api = createApi({
        getCourierTransportTrips: async () => ({
          items: [{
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
          }],
          total: 1,
          nextAfter: null,
        }),
        getCourierTransportWorkspace,
        departCourierTrip,
      });
      const sessionManager = await createSessionManager(api);
      const operationStore = createOperationStore();
      const service = new CourierLinehaulHandoverService({
        api,
        sessionManager,
        operationStore: operationStore.store,
        createOperationKey: () => OPERATION_KEY,
      });
      const screen = await render(
        <CourierLinehaulTransportScreen accountId={ACCOUNT_ID} service={service} />,
      );

      expect(await screen.findByTestId('transport-state')).toHaveTextContent(
        'Trạng thái: Đã bàn giao',
      );
      expect(screen.getByTestId('transport-depart')).toBeOnTheScreen();
      expect(screen.queryByTestId('transport-arrive')).toBeNull();
      expect(screen.getByText(/Receiving và Delivery\/POD không thuộc màn hình này/i))
        .toBeOnTheScreen();

      await fireEvent.press(screen.getByTestId('transport-depart'));
      await waitFor(() => {
        expect(departCourierTrip).toHaveBeenCalledWith(
          SESSION.accessToken,
          TRIP_ID,
          OPERATION_KEY,
          ETAG,
          {},
        );
      });
      expect(await operationStore.store.getPending()).toBeNull();
    });

    test('offers ARRIVE only when the server marks the trip eligible', async () => {
      const workspace = {
        ...DEPARTED_RESULT.workspace,
        canArrive: true,
      };
      const trip = workspace.trip;
      const arriveCourierTrip = jest.fn(async () => ARRIVED_RESULT);
      const api = createApi({
        getCourierTransportTrips: async () => ({
          items: [{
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
          }],
          total: 1,
          nextAfter: null,
        }),
        getCourierTransportWorkspace: async () => ({ workspace, etag: '"i2"' }),
        arriveCourierTrip,
      });
      const sessionManager = await createSessionManager(api);
      const operationStore = createOperationStore();
      const service = new CourierLinehaulHandoverService({
        api,
        sessionManager,
        operationStore: operationStore.store,
        createOperationKey: () => OPERATION_KEY,
      });
      const screen = await render(
        <CourierLinehaulTransportScreen accountId={ACCOUNT_ID} service={service} />,
      );

      expect(await screen.findByTestId('transport-arrive')).toBeOnTheScreen();
      expect(screen.queryByTestId('transport-depart')).toBeNull();
      await fireEvent.press(screen.getByTestId('transport-arrive'));
      await waitFor(() => {
        expect(arriveCourierTrip).toHaveBeenCalledWith(
          SESSION.accessToken,
          TRIP_ID,
          OPERATION_KEY,
          '"i2"',
          {},
        );
      });
      expect(await screen.findByText(/chưa phải xác nhận Receiving/i)).toBeOnTheScreen();
      expect(ARRIVED_RESULT.workspace.trip.state).toBe('ARRIVED');
    });
  });

  test.each([
    { state: 'ASSIGNED', handover: undefined },
    { state: 'ASSIGNED', handover: { movementId: TRANSPORT_HANDOVER_ID, tripVersion: 1, confirmedAt: SESSION.expiresAt } },
    { state: 'HANDOVER_CONFIRMED', handover: null },
    { state: 'HANDOVER_CONFIRMED', handover: { movementId: '', tripVersion: 2, confirmedAt: SESSION.expiresAt } },
  ])('rejects inconsistent handover evidence for $state ($#)', async ({ state, handover }) => {
    const body = { ...RESULT.workspace, trip: { ...RESULT.workspace.trip, state, version: 2 }, driverConfirmed: true, handover };
    const client = createCourierNativeApiClient({
      baseUrl: 'https://localhost:5443',
      fetchImpl: async () => new Response(JSON.stringify(body), {
        status: 200, headers: { 'Content-Type': 'application/json', ETag: '"i2"' },
      }),
    });
    await expect(client.getCourierHandover(SESSION.accessToken, TRIP_ID)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
  });

  test('accepts a committed handover without scans from the new login', async () => {
    const workspace = {
      ...RESULT.workspace, trip: { ...RESULT.workspace.trip, state: 'HANDOVER_CONFIRMED', version: 2 },
      driverConfirmed: true, handover: { movementId: TRANSPORT_HANDOVER_ID, tripVersion: 2, confirmedAt: SESSION.expiresAt },
    };
    const client = createCourierNativeApiClient({
      baseUrl: 'https://localhost:5443',
      fetchImpl: async () => new Response(JSON.stringify(workspace), {
        status: 200, headers: { 'Content-Type': 'application/json', ETag: '"i2"' },
      }),
    });
    await expect(client.getCourierHandover(SESSION.accessToken, TRIP_ID)).resolves.toEqual({ workspace, etag: '"i2"' });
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

  test('uses the TRANSPORT_1 native routes, matching ETag and idempotent command headers', async () => {
    const fetchMock = jest
      .fn()
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ items: [], total: 0, nextAfter: null }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify(TRANSPORT_WORKSPACE), {
          status: 200,
          headers: { 'Content-Type': 'application/json', ETag: ETAG },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify(DEPARTED_RESULT), {
          status: 201,
          headers: { 'Content-Type': 'application/json' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify(DEPARTED_RESULT), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(JSON.stringify(ARRIVED_RESULT), {
          status: 201,
          headers: { 'Content-Type': 'application/json' },
        }),
      );
    const client = createCourierNativeApiClient({
      baseUrl: 'https://localhost:5443',
      fetchImpl: fetchMock as unknown as typeof globalThis.fetch,
    });

    await client.getCourierTransportTrips(SESSION.accessToken, {
      after: 'cursor-token',
      limit: 20,
    });
    const detail = await client.getCourierTransportWorkspace(SESSION.accessToken, TRIP_ID);
    await client.departCourierTrip(
      SESSION.accessToken,
      TRIP_ID,
      OPERATION_KEY,
      detail.etag,
      {},
    );
    await client.getCourierTransportCommand(SESSION.accessToken, OPERATION_KEY);
    await client.arriveCourierTrip(
      SESSION.accessToken,
      TRIP_ID,
      OPERATION_KEY,
      '"i2"',
      {},
    );

    const [pageUrl] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(pageUrl).toBe(
      'https://localhost:5443/api/v1/courier/trips?view=TRANSPORT_1&after=cursor-token&limit=20',
    );
    const [workspaceUrl] = fetchMock.mock.calls[1] as unknown as [string, RequestInit];
    expect(workspaceUrl).toBe(
      `https://localhost:5443/api/v1/courier/trips/${TRIP_ID}/transport`,
    );
    const [departureUrl, departureInit] = fetchMock.mock.calls[2] as unknown as [
      string,
      RequestInit,
    ];
    expect(departureUrl).toBe(
      `https://localhost:5443/api/v1/courier/trips/${TRIP_ID}/departures`,
    );
    expect(departureInit.credentials).toBe('omit');
    expect(departureInit.body).toBe('{}');
    expect(departureInit.headers).toMatchObject({
      Authorization: `Bearer ${SESSION.accessToken}`,
      'Idempotency-Key': OPERATION_KEY,
      'If-Match': ETAG,
      'Cache-Control': 'no-store',
    });
    const [recoveryUrl] = fetchMock.mock.calls[3] as unknown as [string, RequestInit];
    expect(recoveryUrl).toBe(
      `https://localhost:5443/api/v1/courier/transport-commands/${OPERATION_KEY}`,
    );
    const [arrivalUrl, arrivalInit] = fetchMock.mock.calls[4] as unknown as [
      string,
      RequestInit,
    ];
    expect(arrivalUrl).toBe(
      `https://localhost:5443/api/v1/courier/trips/${TRIP_ID}/arrivals`,
    );
    expect(arrivalInit.body).toBe('{}');
    expect(arrivalInit.headers).toMatchObject({
      'Idempotency-Key': OPERATION_KEY,
      'If-Match': '"i2"',
    });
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

  test('a failed Handover preview permits retry or manual input and retires late camera events', async () => {
    const { permissionSpy, requestPermission } = denyCamera();
    permissionSpy.mockReturnValue([{ granted: true }, requestPermission]);
    try {
      let current = RESULT.workspace;
      const api = createApi({
        getCourierHandovers: async () => handoverPage([current]),
        getCourierHandover: async () => ({ workspace: current, etag: ETAG }),
        scanCourierHandover: async () => {
          current = { ...current, scans: { sealVerified: true, parcelIds: [] } };
          return { ...RESULT, workspace: current };
        },
      });
      const service = new CourierLinehaulHandoverService({
        api, sessionManager: await createSessionManager(api), operationStore: createOperationStore().store,
        createOperationKey: () => OPERATION_KEY,
      });
      const scan = jest.spyOn(service, 'scan');
      const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />);
      const camera = await screen.findByTestId('handover-camera');
      const first = camera.props;
      const seal = current.trip.seal.id;
      await fireEvent(camera, 'mountError', { message: 'private device diagnostic' });
      expect(screen.queryByTestId('handover-camera')).toBeNull();
      expect(screen.getByText(/Không mở được camera/)).toBeOnTheScreen();
      expect(screen.queryByText(/private device diagnostic|Camera chưa được cấp quyền/)).toBeNull();
      await fireEvent.changeText(screen.getByTestId('handover-manual-code'), seal);
      await fireEvent.press(screen.getByRole('button', { name: 'Thử lại camera' }));
      expect(requestPermission).not.toHaveBeenCalled();
      const retry = screen.getByTestId('handover-camera');
      await act(async () => {
        first.onMountError({ message: 'late failure' });
        await first.onBarcodeScanned({ data: seal });
      });
      expect(scan).not.toHaveBeenCalled();
      expect(retry).toBeOnTheScreen();
      await fireEvent(retry, 'mountError', { message: 'still unavailable' });
      expect(screen.getByTestId('handover-manual-code')).toHaveDisplayValue(seal);
      await fireEvent.press(screen.getByTestId('handover-manual-submit'));
      await screen.findByText('Quét lần lượt từng kiện còn thiếu');
      expect(scan).toHaveBeenCalledTimes(1);
      expect(scan).toHaveBeenCalledWith(ACCOUNT_ID, TRIP_ID, ETAG, { kind: 'SEAL', value: seal });
    } finally { permissionSpy.mockRestore(); }
  });

  test('does not turn a longer manual code into a valid Handover parcel on keyboard submit', async () => {
    const { permissionSpy } = denyCamera();
    try {
      const current: CourierLinehaulWorkspace = {
        ...RESULT.workspace, scans: { sealVerified: true, parcelIds: [] },
      };
      const scan = jest.fn(async () => RESULT);
      const api = createApi({
        getCourierHandovers: async () => handoverPage([current]),
        getCourierHandover: async () => ({ workspace: current, etag: ETAG }),
        scanCourierHandover: scan,
      });
      const operations = createOperationStore();
      const createOperationKey = jest.fn(() => OPERATION_KEY);
      const service = new CourierLinehaulHandoverService({
        api, sessionManager: await createSessionManager(api), operationStore: operations.store, createOperationKey,
      });
      const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />);
      const field = await screen.findByTestId('handover-manual-code');
      const invalid = current.trip.items[0].barcode + 'X';
      expect(invalid).toHaveLength(38);
      await userEvent.setup({ delay: 0 }).type(field, invalid, { submitEditing: true });
      expect(scan).not.toHaveBeenCalled();
      expect(createOperationKey).not.toHaveBeenCalled();
      expect(operations.getPending()).toBeNull();
      expect(screen.getByTestId('handover-manual-code')).toHaveDisplayValue(invalid);
      expect(await screen.findByText(/không thuộc đúng danh sách kiện/i)).toBeOnTheScreen();
    } finally { permissionSpy.mockRestore(); }
  });

  test('camera-denied handover accepts only explicit current Seal and Parcel input without custody or fabricated camera access', async () => {
    const { permissionSpy, requestPermission } = denyCamera();
    try {
      let current: CourierLinehaulWorkspace = {
        ...RESULT.workspace,
        trip: { ...RESULT.workspace.trip, items: [RESULT.workspace.trip.items[0], {
          ...RESULT.workspace.trip.items[0],
          parcelId: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
          barcode: `AP-P-${'d'.repeat(32)}`,
        }] },
      };
      const scan = jest.fn(async (_access: string, _trip: string, key: string, _etag: string,
        body: { kind: 'SEAL' | 'PARCEL'; value: string }) => {
        current = { ...current, scans: body.kind === 'SEAL'
          ? { sealVerified: true, parcelIds: [] }
          : { ...current.scans, parcelIds: [...current.scans.parcelIds,
            current.trip.items.find(item => item.barcode === body.value)!.parcelId] } };
        return { ...RESULT, workspace: current, receipt: { ...RESULT.receipt, operationId: key } };
      });
      const confirm = jest.fn(async () => RESULT);
      const api = createApi({
        getCourierHandovers: async () => handoverPage([current]),
        getCourierHandover: async () => ({ workspace: current, etag: ETAG }),
        scanCourierHandover: scan, confirmCourierHandover: confirm,
      });
      const operationStore = createOperationStore();
      const keys = [OPERATION_KEY, 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa', 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'];
      const createOperationKey = jest.fn().mockReturnValueOnce(keys[0]).mockReturnValueOnce(keys[1]).mockReturnValueOnce(keys[2]);
      const service = new CourierLinehaulHandoverService({ api,
        sessionManager: await createSessionManager(api), operationStore: operationStore.store, createOperationKey });
      const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />);
      await screen.findByTestId('handover-manual-code');
      expect(screen.queryByTestId('handover-camera')).toBeNull();
      await fireEvent.press(screen.getByTestId('handover-request-camera'));
      await waitFor(() => expect(requestPermission).toHaveBeenCalledTimes(1));
      expect(scan).not.toHaveBeenCalled();
      const enter = async (value: string) => {
        await fireEvent.changeText(screen.getByTestId('handover-manual-code'), value);
        await fireEvent.press(screen.getByTestId('handover-manual-submit'));
      };
      const cameraHint = /Camera chưa được cấp quyền/;
      expect(screen.getByText(cameraHint)).toBeOnTheScreen();
      await enter('not-the-current-seal');
      expect(await screen.findByText(/Quét đúng mã Seal/i)).toBeOnTheScreen();
      expect(screen.getByTestId('handover-error')).toHaveProp('accessibilityRole', 'alert');
      expect(screen.queryByText(cameraHint)).toBeNull();
      expect(screen.getByTestId('handover-manual-code')).toHaveDisplayValue('not-the-current-seal');
      expect(screen.getByTestId('handover-manual-submit')).toBeEnabled();
      expect(scan).not.toHaveBeenCalled();
      await fireEvent.changeText(screen.getByTestId('handover-manual-code'), '');
      expect(screen.queryByTestId('handover-error')).toBeNull();
      expect(screen.getByText(cameraHint)).toBeOnTheScreen();
      expect(screen.getByTestId('handover-manual-submit')).toBeDisabled();
      await enter(current.trip.seal.id + ' ');
      expect(await screen.findByText(/Quét đúng mã Seal/i)).toBeOnTheScreen();
      expect(scan).not.toHaveBeenCalled();
      await enter(current.trip.seal.id);
      await waitFor(() => expect(scan).toHaveBeenCalledTimes(1));
      await waitFor(() => expect(screen.getByTestId('handover-manual-code').props.value).toBe(''));
      await enter(`AP-P-${'e'.repeat(32)}`);
      expect(await screen.findByText(/không thuộc đúng danh sách kiện/i)).toBeOnTheScreen();
      expect(screen.queryByText(cameraHint)).toBeNull();
      expect(scan).toHaveBeenCalledTimes(1);
      await enter(current.trip.items[0].barcode);
      await waitFor(() => expect(scan).toHaveBeenCalledTimes(2));
      await enter(current.trip.items[0].barcode);
      expect(await screen.findByText(/đã được máy chủ ghi nhận cho lần giao hiện tại/i)).toBeOnTheScreen();
      expect(scan).toHaveBeenCalledTimes(2);
      await enter(current.trip.items[1].barcode);
      await screen.findByTestId('handover-vehicle-check');
      expect(scan.mock.calls.map(call => call.slice(1))).toEqual([
        [TRIP_ID, keys[0], ETAG, { kind: 'SEAL', value: current.trip.seal.id }],
        [TRIP_ID, keys[1], ETAG, { kind: 'PARCEL', value: current.trip.items[0].barcode }],
        [TRIP_ID, keys[2], ETAG, { kind: 'PARCEL', value: current.trip.items[1].barcode }],
      ]);
      expect(createOperationKey).toHaveBeenCalledTimes(3);
      expect(operationStore.getPending()).toBeNull();
      expect(confirm).not.toHaveBeenCalled();
      expect(current.trip.state).toBe('ASSIGNED');
      expect(current.handover).toBeNull();
      expect(screen.queryByTestId('handover-camera')).toBeNull();
    } finally { permissionSpy.mockRestore(); }
  });

  test('manual handover draft is cleared when a different current Trip is selected or its resource is denied', async () => {
    const { permissionSpy } = denyCamera();
    try {
      const other: CourierLinehaulWorkspace = { ...RESULT.workspace,
        trip: { ...RESULT.workspace.trip, id: '99999999-9999-4999-8999-999999999999', code: `AP-T-${'b'.repeat(32)}` } };
      const scan = jest.fn(async () => RESULT);
      const detail = jest.fn(async (_access: string, tripId: string) => ({
        workspace: tripId === TRIP_ID ? RESULT.workspace : other, etag: ETAG,
      }));
      const api = createApi({ getCourierHandovers: async () => handoverPage([RESULT.workspace, other]),
        getCourierHandover: detail, scanCourierHandover: scan });
      const service = new CourierLinehaulHandoverService({ api,
        sessionManager: await createSessionManager(api), operationStore: createOperationStore().store });
      const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />);
      await screen.findByTestId('handover-manual-code');
      await fireEvent.changeText(screen.getByTestId('handover-manual-code'), RESULT.workspace.trip.seal.id);
      await fireEvent.press(screen.getByTestId(`handover-trip-${other.trip.id}`));
      await waitFor(() => expect(screen.getByTestId('handover-manual-code').props.value).toBe(''));
      await fireEvent.changeText(screen.getByTestId('handover-manual-code'), other.trip.seal.id);
      detail.mockRejectedValueOnce(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
      await fireEvent.press(screen.getByTestId('handover-refresh'));
      await screen.findByTestId('handover-error');
      expect(screen.queryByTestId('handover-manual-code')).toBeNull();
      expect(scan).not.toHaveBeenCalled();
    } finally { permissionSpy.mockRestore(); }
  });


  test('ignores a second Courier confirmation press while the original request is pending', async () => {
    const scanned = {
      ...RESULT.workspace,
      scans: { sealVerified: true, parcelIds: RESULT.workspace.trip.items.map(item => item.parcelId) },
    };
    const confirmed = { ...scanned, driverConfirmed: true };
    let current = scanned;
    let finish!: (result: CourierLinehaulResult) => void;
    const response = new Promise<CourierLinehaulResult>(resolve => { finish = resolve; });
    const confirmation = jest.fn(async () => response);
    const api = createApi({
      getCourierHandovers: async () => handoverPage([current]),
      getCourierHandover: async () => ({ workspace: current, etag: ETAG }),
      confirmCourierHandover: confirmation,
    });
    const stored = createOperationStore();
    const createOperationKey = jest.fn()
      .mockReturnValueOnce(OPERATION_KEY)
      .mockReturnValueOnce('ffffffff-ffff-4fff-8fff-ffffffffffff');
    const service = new CourierLinehaulHandoverService({
      api, sessionManager: await createSessionManager(api),
      operationStore: stored.store, createOperationKey,
    });
    const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />);
    await fireEvent.press(await screen.findByTestId('handover-vehicle-check'));
    await fireEvent.press(screen.getByTestId('handover-load-check'));
    const click = screen.getByTestId('handover-courier-confirm').props.onClick;
    if (typeof click !== 'function') throw new Error('Courier confirmation click unavailable');
    const event = { nativeEvent: {}, target: 1, currentTarget: 1 };
    await act(async () => {
      click(event);
      click(event);
    });
    await waitFor(() => expect(confirmation).toHaveBeenCalledTimes(1));
    await act(async () => {
      current = confirmed;
      finish({
        workspace: confirmed,
        receipt: {
          ...RESULT.receipt, operationId: OPERATION_KEY,
          operation: 'HANDOVER_COURIER_CONFIRM', outcome: 'DRIVER_CONFIRMED',
        },
      });
      await response;
    });

    expect(await screen.findByText(/chờ xác nhận cuối cùng của Operations/i)).toBeOnTheScreen();
    expect(screen.queryByTestId('handover-error')).toBeNull();
    expect(createOperationKey).toHaveBeenCalledTimes(1);
    expect(stored.getPending()).toBeNull();
  });

  test('manual handover and a queued camera callback share one synchronous scan guard across the pending original request', async () => {
    const { permissionSpy, requestPermission } = denyCamera();
    permissionSpy.mockReturnValue([{ granted: true }, requestPermission]);
    let finish!: (value: CourierLinehaulResult) => void;
    const response = new Promise<CourierLinehaulResult>(resolve => { finish = resolve; });
    const scanned = { ...RESULT.workspace, scans: { sealVerified: true, parcelIds: [] } };
    let current = RESULT.workspace;
    let queuedCamera: Promise<void> | undefined;
    try {
      const api = createApi({ getCourierHandovers: async () => handoverPage([current]),
        getCourierHandover: async () => ({ workspace: current, etag: ETAG }),
        scanCourierHandover: async () => response });
      const service = new CourierLinehaulHandoverService({ api,
        sessionManager: await createSessionManager(api), operationStore: createOperationStore().store,
        createOperationKey: () => OPERATION_KEY });
      const scan = jest.spyOn(service, 'scan');
      const screen = await render(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />);
      const camera = await screen.findByTestId('handover-camera');
      const oldCameraCallback = camera.props.onBarcodeScanned as (event: { data: string }) => Promise<void>;
      permissionSpy.mockReturnValue([{ granted: false }, requestPermission]);
      await screen.rerender(<CourierLinehaulHandoverScreen accountId={ACCOUNT_ID} service={service} />);
      await fireEvent.changeText(screen.getByTestId('handover-manual-code'), current.trip.seal.id);
      await fireEvent.press(screen.getByTestId('handover-manual-submit'));
      // Explicit component fixture: a callback queued by the previous camera
      // render retains its old busy value. This is not device/camera evidence.
      await act(async () => { queuedCamera = oldCameraCallback({ data: current.trip.seal.id }); });
      expect(scan).toHaveBeenCalledTimes(1);
    } finally {
      await act(async () => { current = scanned; finish({ ...RESULT, workspace: scanned }); await queuedCamera; });
      permissionSpy.mockRestore();
    }
  });
});
