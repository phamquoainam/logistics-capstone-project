import { act, fireEvent, render, waitFor, within } from '@testing-library/react-native';
import React from 'react';
import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import { CourierLinehaulHandoverScreen } from '../src/features/handover/CourierLinehaulHandoverScreen';
import { CourierLinehaulHandoverService } from '../src/features/handover/courierLinehaulHandoverService';
import type { CourierRoutedHandoverWorkspace } from '../src/features/handover/courierHandoverRouting';
import { CourierLinehaulTransportScreen } from '../src/features/transport/CourierLinehaulTransportScreen';
import { parseCourierRoutedTransportWorkspace, type CourierRoutedTransportWorkspace } from '../src/features/transport/courierTransportRouting';
import { createCourierNativeApiClient, type NativeSession } from '../src/platform/api/courierNativeApi';
import type { PendingCourierLinehaulOperation } from '../src/platform/secure-storage/courierLinehaulOperationStorage';

jest.mock('expo-camera', () => ({
  CameraView: jest.requireActual('react-native').View,
  useCameraPermissions: () => [{ granted: false }, jest.fn(async () => ({ granted: false }))],
}));

const id = (n: number) => `10000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const [account, tripId, assignmentId, manifestId, sealId, originSite, oldDestination, newDestination,
  originalLink, routedLink, revision, handoverId, departureId, arrivalId, operationKey, parcelId, shipmentId]
  = Array.from({ length: 17 }, (_, index) => id(index + 1));
const origin = 'https://127.0.0.1:5543';
const date = '2026-12-10T08:00:00Z';
const originalLeg = {
  originSiteId: originSite, originSiteVersion: 1, destinationSiteId: oldDestination, destinationCode: 'OLD-HUB',
  destinationSiteVersion: 1, linkId: originalLink, linkVersion: 1, datasetVersion: 'ROUTES-1',
  serviceCode: 'ROAD_STANDARD', originAreaCode: 'A1', destinationAreaCode: 'A2', effectiveFrom: date, effectiveTo: null,
};
const currentLeg = { ...originalLeg, destinationSiteId: newDestination, destinationCode: 'NEW-HUB', linkId: routedLink };
const routeReference = { routeVersion: 1, routeRevisionId: revision };
const routeScope = {
  schemaVersion: 'LINEHAUL_EFFECTIVE_ROUTE_2' as const, tripId, assignmentId, assignmentVersion: 1,
  manifestId, manifestVersion: 2, sealId, originalDestinationSiteId: oldDestination,
};
const departureRoute = {
  ...routeScope, tripVersion: 3, routeKind: 'ORIGINAL' as const, routeVersion: 0, routeRevisionId: null,
  effectiveLeg: originalLeg, continuationStatus: 'NOT_CAPTURED' as const, continuations: [],
};
const currentRoute = {
  ...routeScope, ...routeReference, tripVersion: 4, routeKind: 'REROUTED' as const,
  effectiveLeg: currentLeg, continuationStatus: 'APPROVED' as const,
  continuations: [{ finalSiteId: newDestination, hops: [] }],
};
const current: CourierRoutedTransportWorkspace = {
  schemaVersion: 'LINEHAUL_TRANSPORT_ROUTING_2',
  trip: {
    id: tripId, code: 'TRIP-01', state: 'IN_TRANSIT', version: 4, manifestId, manifestVersion: 2,
    route: originalLeg, assignment: { id: assignmentId, version: 1, driverId: account, driverDisplayName: 'Courier' },
    seal: { id: sealId, manifestVersion: 2, sealedAt: date },
    items: [{ parcelId, shipmentId, barcode: 'AP-P-' + parcelId.replaceAll('-', '') }],
    createdAt: date, updatedAt: date, provenance: 'LOCAL_TEST',
  },
  handoverId,
  departure: { id: departureId, operation: 'DEPART', tripVersion: 3, occurredAt: date, handoverId, departureEventId: null },
  arrival: null, courierHeldParcelIds: [parcelId], canDepart: false, canArrive: true,
  effectiveRoute: currentRoute, departureRoute, arrivalRoute: null,
};
const arrived: CourierRoutedTransportWorkspace = {
  ...current, trip: { ...current.trip, state: 'ARRIVED', version: 5 }, canArrive: false,
  arrival: { id: arrivalId, operation: 'ARRIVE', tripVersion: 5, occurredAt: date, handoverId, departureEventId: departureId },
  effectiveRoute: { ...currentRoute, tripVersion: 5 },
  arrivalRoute: { ...currentRoute, tripVersion: 5 },
};

function response(value: unknown, status = 200, headers: Record<string, string> = {}) {
  return new Response(value === null ? null : JSON.stringify(value), {
    status, headers: { 'Content-Type': 'application/json', ...headers },
  });
}

async function setup(initialPending: PendingCourierLinehaulOperation | null = null, items = current.trip.items) {
  let pending = initialPending;
  let refreshToken: string | null = null;
  let detail = current;
  let dropArrival = false;
  let nextOperation = 0;
  let handover: CourierRoutedHandoverWorkspace = {
    schemaVersion: 'LINEHAUL_HANDOVER_ROUTING_2',
    trip: { ...current.trip, state: 'ASSIGNED', version: 2, items },
    scans: { sealVerified: false, parcelIds: [] }, driverConfirmed: false, handover: null, canHandover: true,
    effectiveRoute: { ...currentRoute, tripVersion: 2 },
  };
  const login: NativeSession = {
    accountId: account, accessToken: 'synthetic-access', refreshToken: 'synthetic-refresh',
    expiresAt: date, absoluteExpiresAt: date,
  };
  const fetcher = jest.fn(async (input: string | URL | Request, options?: RequestInit) => {
    const url = new URL(String(input));
    const path = url.pathname;
    if (path.endsWith('/login')) return response(login);
    if (path.endsWith('/me')) return response({ accountId: account, displayName: 'Courier', securityVersion: 1 });
    if (path.endsWith('/sites')) return response({ items: [] });
    if (path.endsWith('/logout')) return response(null, 204);
    if (path.endsWith('/transport')) return response(detail, 200, { ETag: `"i${detail.trip.version}"` });
    if (path.endsWith('/handover')) return response(handover, 200, { ETag: '"i2"' });
    if (path.endsWith('/handovers')) {
      const { seal, items, provenance, ...summary } = handover.trip;
      expect(provenance).toBe('LOCAL_TEST');
      return response({ schemaVersion: 'LINEHAUL_HANDOVER_PAGE_ROUTING_2', siteId: null, canHandover: false,
        items: [{ trip: { ...summary, sealId: seal.id, itemCount: items.length }, effectiveRoute: handover.effectiveRoute }],
        total: 1, nextAfter: null });
    }
    if (path.endsWith('/handover/scans') || path.endsWith('/handover/confirmations')) {
      const body = JSON.parse(String(options?.body));
      const confirm = path.endsWith('/confirmations');
      if (confirm) handover = { ...handover, driverConfirmed: true };
      else if (body.kind === 'SEAL') handover = { ...handover, scans: { sealVerified: true, parcelIds: [] } };
      else {
        const item = handover.trip.items.find(candidate => candidate.barcode === body.value);
        if (!item) throw new Error('Unexpected parcel');
        handover = { ...handover, scans: { ...handover.scans, parcelIds: [...handover.scans.parcelIds, item.parcelId] } };
      }
      return response({
        workspace: handover,
        receipt: { operationId: new Headers(options?.headers).get('Idempotency-Key'), targetId: tripId,
          operation: confirm ? 'HANDOVER_COURIER_CONFIRM' : 'HANDOVER_COURIER_SCAN', committedVersion: 2,
          outcome: 'COMMITTED', replayed: false },
      }, 201);
    }
    if (path.endsWith('/trips')) {
      const { seal, items, ...trip } = detail.trip;
      const { provenance, ...summary } = trip;
      expect(provenance).toBe('LOCAL_TEST');
      return response({ schemaVersion: 'LINEHAUL_TRANSPORT_PAGE_ROUTING_2',
        items: [{ trip: { ...summary, sealId: seal.id, itemCount: items.length }, effectiveRoute: detail.effectiveRoute }],
        total: 1, nextAfter: null });
    }
    if (path.includes('/transport-commands/')) return response({ code: 'RESOURCE_NOT_FOUND' }, 404);
    if (path.endsWith('/arrivals') && options?.method === 'POST') {
      if (dropArrival) {
        dropArrival = false;
        throw new TypeError('Synthetic transport disconnect');
      }
      detail = arrived;
      return response({
        workspace: arrived,
        receipt: { operationId: operationKey, targetId: tripId, operation: 'TRANSPORT_ARRIVE',
          committedVersion: 5, outcome: 'COMMITTED', replayed: false },
      }, 201);
    }
    throw new Error(`Unexpected test request: ${url.pathname}`);
  });
  const api = createCourierNativeApiClient({
    baseUrl: origin, transportRoutingV2: true, handoverRoutingV2: true, fetchImpl: fetcher as typeof fetch,
  });
  const manager = new CourierAuthSessionManager({ api, tokenStore: {
    origin, getRefreshToken: async () => refreshToken,
    setRefreshToken: async (token) => { refreshToken = token; },
    clearRefreshToken: async () => { refreshToken = null; },
  } });
  const service = new CourierLinehaulHandoverService({
    api, sessionManager: manager, createOperationKey: () => nextOperation++ === 0 ? operationKey : id(40 + nextOperation),
    operationStore: {
      getPending: async () => pending,
      setPending: async (value) => { pending = value; },
      clearPending: async () => { pending = null; },
    },
  });
  await manager.login('courier@example.invalid', 'test-only');
  return {
    api, manager, service, fetcher,
    pending: () => pending,
    setDetail: (value: CourierRoutedTransportWorkspace) => { detail = value; },
    disconnect: () => { dropArrival = true; },
    arrivals: () => fetcher.mock.calls.filter(([url]) => String(url).includes('/arrivals')),
  };
}

function originalTrip(n: number, state: 'ASSIGNED' | 'HANDOVER_CONFIRMED' | 'IN_TRANSIT' | 'ARRIVED' | 'RECEIVING' | 'RECEIVED') {
  const version = { ASSIGNED: 1, HANDOVER_CONFIRMED: 2, IN_TRANSIT: 3, ARRIVED: 4, RECEIVING: 5, RECEIVED: 6 }[state];
  const binding = { tripId: id(n), assignmentId: id(100 + n), manifestId: id(200 + n), sealId: id(300 + n) };
  const trip = {
    id: binding.tripId, code: 'TRIP-' + n, version, state, manifestId: binding.manifestId, manifestVersion: 2,
    assignment: { ...current.trip.assignment, id: binding.assignmentId }, route: originalLeg,
    createdAt: date, updatedAt: date, sealId: binding.sealId, itemCount: 2,
  };
  return { trip, effectiveRoute: { ...departureRoute, ...binding, tripVersion: version } };
}

function handoverPage(items: ReturnType<typeof originalTrip>[], total = items.length, nextAfter: string | null = null) {
  return response({ schemaVersion: 'LINEHAUL_HANDOVER_PAGE_ROUTING_2', siteId: null, canHandover: false,
    items, total, nextAfter });
}

function originalDetail(n: number) {
  const { trip: { sealId, itemCount, ...trip }, effectiveRoute } = originalTrip(n, 'ASSIGNED');
  const items = Array.from({ length: itemCount }, (_, i) => {
    const parcelId = id(400 + 2 * n + i);
    return { parcelId, shipmentId: id(700 + n), barcode: 'AP-P-' + parcelId.replaceAll('-', '') };
  });
  return response({ schemaVersion: 'LINEHAUL_HANDOVER_ROUTING_2', effectiveRoute,
    trip: { ...trip, items, seal: { id: sealId, manifestVersion: 2, sealedAt: date }, provenance: 'LOCAL_TEST' },
    scans: { sealVerified: false, parcelIds: [] }, driverConfirmed: false, handover: null, canHandover: true,
  }, 200, { ETag: '"i1"' });
}

describe('Courier ROUTING_2 handover list', () => {
  test.each([
    { state: 'ASSIGNED', driverConfirmed: false, label: 'Chưa quét' },
    { state: 'ASSIGNED', driverConfirmed: true, label: 'Chờ xác nhận cuối' },
    { state: 'HANDOVER_CONFIRMED', driverConfirmed: true, label: 'Đã bàn giao' },
  ] as const)('shows $label for both parcels on a fresh session with no scans', async ({ state, driverConfirmed, label }) => {
    const { fetcher, service } = await setup();
    const summary = originalTrip(21, state);
    const detail = await originalDetail(21).json();
    const completed = state === 'HANDOVER_CONFIRMED';
    const version = summary.trip.version;
    fetcher.mockClear();
    fetcher.mockResolvedValueOnce(handoverPage([summary])).mockResolvedValueOnce(response({
      ...detail, trip: { ...detail.trip, state, version }, effectiveRoute: summary.effectiveRoute,
      driverConfirmed, canHandover: !completed,
      handover: completed ? { movementId: handoverId, tripVersion: version, confirmedAt: date } : null,
    }, 200, { ETag: `"i${version}"` }));
    const view = await render(<CourierLinehaulHandoverScreen accountId={account} service={service} />);
    await view.findByText(detail.trip.items[0].barcode);
    expect(view.getByText(detail.trip.items[1].barcode)).toBeOnTheScreen();
    expect(view.getAllByText(label)).toHaveLength(2);
    expect(view.queryByText('Đã được máy chủ ghi nhận')).toBeNull();
    if (driverConfirmed) {
      expect(view.queryByText('Chưa quét')).toBeNull();
      expect(view.queryByTestId('handover-manual-code')).toBeNull();
    }
    if (!completed) expect(view.queryByText('Đã bàn giao')).toBeNull();
    expect(fetcher.mock.calls.map(([, options]) => options?.method ?? 'GET')).toEqual(['GET', 'GET']);
  });


  test('keeps both assigned trips selectable amid history without opening a historical detail', async () => {
    const { fetcher, service } = await setup();
    fetcher.mockResolvedValueOnce(handoverPage([
      originalTrip(20, 'RECEIVED'), originalTrip(21, 'ASSIGNED'), originalTrip(22, 'IN_TRANSIT'),
      originalTrip(23, 'ARRIVED'), originalTrip(24, 'RECEIVING'), originalTrip(25, 'ASSIGNED'),
    ])).mockResolvedValueOnce(originalDetail(21)).mockResolvedValueOnce(originalDetail(25));
    const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={service} />);
    await screen.findByTestId('handover-manual-code');
    expect(screen.getByTestId('handover-trip-' + id(21))).toBeOnTheScreen();
    expect(screen.queryByTestId('handover-trip-' + id(20))).toBeNull();
    await fireEvent.press(screen.getByTestId('handover-trip-' + id(25)));
    await screen.findByText(new RegExp(id(325)));
    expect(fetcher.mock.calls.map(([url]) => String(url)).filter(url => url.includes('/handover'))).toEqual([
      origin + '/api/v1/courier/handovers?view=ROUTING_2&limit=50',
      origin + '/api/v1/courier/trips/' + id(21) + '/handover?view=ROUTING_2',
      origin + '/api/v1/courier/trips/' + id(25) + '/handover?view=ROUTING_2',
    ]);
  });

  test('preserves the server cursor even when the whole page is history', async () => {
    const { service, fetcher } = await setup();
    fetcher.mockResolvedValueOnce(handoverPage(Array.from({ length: 50 }, (_, i) => originalTrip(20 + i, 'RECEIVED')), 51, id(69)))
      .mockResolvedValueOnce(handoverPage([originalTrip(70, 'ASSIGNED')], 51));
    const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={service} />);
    const next = await screen.findByTestId('handover-load-more');
    expect(screen.queryByTestId('handover-empty')).toBeNull();
    await fireEvent.press(next);
    await screen.findByTestId('handover-trip-' + id(70));
    expect(fetcher.mock.calls.some(([url]) => String(url).endsWith('view=ROUTING_2&limit=50&after=' + id(69)))).toBe(true);
  });

  test.each([
    ['HTTP_502', async () => response({ code: 'INVALID_RESPONSE', message: 'private-test' }, 502)],
    ['HTTP_503', async () => response({ code: 'private-test' }, 503)],
    ['NETWORK', async () => { throw new TypeError('private-test'); }],
    ['INVALID_RESPONSE', async () => new Response('private-test', { status: 200 })],
    ['INVALID_RESPONSE', async () => handoverPage([], 2)],
    ['INVALID_RESPONSE', async () => handoverPage([originalTrip(11, 'ASSIGNED'), originalTrip(10, 'RECEIVED')])],
    ['INVALID_RESPONSE', async () => {
      const bad = originalTrip(20, 'RECEIVED');
      bad.effectiveRoute.sealId = id(99);
      return handoverPage([bad, originalTrip(21, 'ASSIGNED')]);
    }],
  ] as const)('distinguishes list %s from a successful empty read without disclosing raw errors', async (kind, fail) => {
    const { service, fetcher } = await setup();
    fetcher.mockImplementationOnce(fail).mockResolvedValueOnce(handoverPage([]));
    const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={service} />);
    await screen.findByTestId('handover-diagnostic-LIST-' + kind);
    expect(screen.getByTestId('handover-error')).toHaveProp('accessibilityRole', 'alert');
    expect(screen.queryByTestId('handover-empty')).toBeNull();
    expect(screen.queryByText(/private-test/)).toBeNull();
    await fireEvent.press(screen.getByTestId('handover-refresh'));
    await screen.findByTestId('handover-empty');
    expect(screen.queryByTestId('handover-error')).toBeNull();
  });

  test('removes stale trips and scan controls on a disconnected reload, then recovers on request', async () => {
    const { service, fetcher } = await setup();
    const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={service} />);
    await screen.findByTestId('handover-manual-code');
    fetcher.mockRejectedValueOnce(new TypeError('private-test'));
    await fireEvent.press(screen.getByTestId('handover-refresh'));
    await screen.findByTestId('handover-diagnostic-LIST-NETWORK');
    expect(screen.queryByTestId('handover-trip-' + tripId)).toBeNull();
    expect(screen.queryByTestId('handover-scan-panel')).toBeNull();
    expect(screen.queryByTestId('handover-empty')).toBeNull();
    await fireEvent.press(screen.getByTestId('handover-refresh'));
    await screen.findByTestId('handover-manual-code');
    expect(screen.queryByTestId('handover-error')).toBeNull();
  });

  test('keeps recovery separate from a successful empty list', async () => {
    const { service, fetcher } = await setup();
    jest.spyOn(service, 'reconcilePending').mockRejectedValueOnce(new Error('LINEHAUL_PENDING_OPERATION_CORRUPT'));
    fetcher.mockResolvedValueOnce(handoverPage([]));
    const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={service} />);
    await screen.findByTestId('handover-diagnostic-RECOVERY-LOCAL');
    expect(screen.queryByTestId('handover-empty')).toBeNull();
    expect(screen.queryByTestId('handover-scan-panel')).toBeNull();
  });

  test('distinguishes a rejected detail from a rejected list', async () => {
    const { service, fetcher } = await setup();
    fetcher.mockResolvedValueOnce(handoverPage([originalTrip(21, 'ASSIGNED')])).mockResolvedValueOnce(response(null, 404));
    const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={service} />);
    await screen.findByTestId('handover-diagnostic-DETAIL-HTTP_404');
    expect(screen.queryByTestId('handover-trip-' + id(21))).toBeNull();
    expect(screen.queryByTestId('handover-empty')).toBeNull();
  });
});

describe('Courier route-aware transport contract', () => {
  test('a failed transport reload clears stale actions and never claims there are no trips', async () => {
    const { service, fetcher } = await setup();
    const screen = await render(<CourierLinehaulTransportScreen accountId={account} service={service} />);
    await screen.findByTestId('transport-arrive');
    fetcher.mockRejectedValueOnce(new TypeError('offline'));
    await fireEvent.press(screen.getByTestId('transport-refresh'));
    await screen.findByTestId('transport-error');
    expect(screen.queryByTestId('transport-trip-' + tripId)).toBeNull();
    expect(screen.queryByTestId('transport-arrive')).toBeNull();
    expect(screen.queryByTestId('transport-empty')).toBeNull();
    fetcher.mockResolvedValueOnce(response({ schemaVersion: 'LINEHAUL_TRANSPORT_PAGE_ROUTING_2',
      items: [], total: 0, nextAfter: null }));
    await fireEvent.press(screen.getByTestId('transport-refresh'));
    await screen.findByTestId('transport-empty');
    expect(screen.queryByTestId('transport-error')).toBeNull();
  });

  test('does not attach a previous arrival notice to a different trip after refresh', async () => {
    const { service, arrivals } = await setup();
    const screen = await render(<CourierLinehaulTransportScreen accountId={account} service={service} />);
    const arrive = await screen.findByTestId('transport-arrive');
    const other = originalTrip(25, 'ASSIGNED');
    jest.spyOn(service, 'listTransportTrips').mockResolvedValueOnce({
      items: [other.trip], total: 1, nextAfter: null,
    });
    const { trip } = await originalDetail(25).json();
    jest.spyOn(service, 'getTransportWorkspace').mockResolvedValueOnce({
      workspace: { schemaVersion: 'LINEHAUL_TRANSPORT_ROUTING_2', trip, handoverId: null,
        departure: null, arrival: null, courierHeldParcelIds: [], canDepart: false, canArrive: false,
        effectiveRoute: other.effectiveRoute, departureRoute: null, arrivalRoute: null }, etag: '"i1"',
    });
    await fireEvent.press(arrive);
    await screen.findByTestId('transport-trip-' + other.trip.id);
    expect(screen.queryByTestId('transport-notice')).toBeNull();
    expect(arrivals()).toHaveLength(1);
  });

  test('keeps the arrival confirmation for the same trip after reloading its current state', async () => {
    const { service, arrivals } = await setup();
    const screen = await render(<CourierLinehaulTransportScreen accountId={account} service={service} />);
    await fireEvent.press(await screen.findByTestId('transport-arrive'));
    await screen.findByText(/Trạng thái: Đã đến nơi/);
    expect(screen.getByTestId('transport-notice')).toHaveTextContent(/Đã ghi nhận xe đến nơi/);
    expect(arrivals()).toHaveLength(1);
  });

  test('rejects a different Driver on either list and on detail even with matching route IDs', async () => {
    const { service, fetcher, setDetail } = await setup();
    const row = originalTrip(21, 'ASSIGNED');
    row.trip.assignment.driverId = id(77);
    fetcher.mockResolvedValueOnce(handoverPage([row]));
    await expect(service.listHandovers()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    setDetail({ ...current, trip: { ...current.trip, assignment: { ...current.trip.assignment, driverId: id(77) } } });
    await expect(service.listTransportTrips()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    await expect(service.getTransportWorkspace(tripId)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    const detail = await originalDetail(21).json();
    detail.trip.assignment.driverId = id(77);
    fetcher.mockResolvedValueOnce(response(detail, 200, { ETag: '"i1"' }));
    await expect(service.getHandover(id(21))).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
  });

  test('a foreign Driver after an unknown arrival blocks an explicit resend and keeps the journal', async () => {
    const fixture = await setup();
    fixture.disconnect();
    await expect(fixture.service.arrive(account, tripId, '"i4"', routeReference)).rejects.toThrow('disconnect');
    const prior = fixture.pending();
    fixture.setDetail({ ...current, trip: { ...current.trip, assignment: { ...current.trip.assignment, driverId: id(77) } } });
    await expect(fixture.service.reconcilePending(account, true)).rejects.toMatchObject({ status: 412 });
    expect(fixture.arrivals()).toHaveLength(1);
    expect(fixture.pending()).toEqual(prior);
  });

  test('an incomplete Driver confirmation stays pending until the original receipt proves all scans', async () => {
    const { service, fetcher, pending } = await setup();
    const workspace = await originalDetail(21).json();
    const trip = workspace.trip.id;
    const [first, second] = workspace.trip.items;
    const result = (sealVerified: boolean, parcelIds: string[], replayed: boolean) => response({
      workspace: { ...workspace, driverConfirmed: true, scans: { sealVerified, parcelIds } },
      receipt: { operationId: operationKey, targetId: trip, operation: 'HANDOVER_COURIER_CONFIRM',
        committedVersion: 1, outcome: 'COMMITTED', replayed },
    }, replayed ? 200 : 201);
    fetcher.mockClear();
    fetcher.mockResolvedValueOnce(result(true, [first.parcelId], false))
      .mockResolvedValueOnce(result(false, [], true))
      .mockResolvedValueOnce(result(true, [second.parcelId], true))
      .mockResolvedValueOnce(result(true, [second.parcelId, first.parcelId], true));

    const body = { vehicleChecked: true, loadChecked: true, routing: { routeVersion: 0, routeRevisionId: null } } as const;
    await expect(service.confirm(account, trip, '"i1"', body)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    const original = pending();
    expect(original).toMatchObject({ kind: 'CONFIRM', tripId: trip, idempotencyKey: operationKey, body });
    for (let i = 0; i < 2; i++) {
      await expect(service.reconcilePending(account)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
      expect(pending()).toEqual(original);
    }
    await expect(service.reconcilePending(account)).resolves.toBe(true);
    expect(pending()).toBeNull();
    const lookup = origin + '/api/v1/courier/linehaul-commands/' + operationKey + '?view=ROUTING_2';
    expect(fetcher.mock.calls.map(([url, opts]) => [opts?.method, String(url)])).toEqual([
      ['POST', origin + '/api/v1/courier/trips/' + trip + '/handover/confirmations?view=ROUTING_2'],
      ['GET', lookup], ['GET', lookup], ['GET', lookup],
    ]);
  });


  test('keeps a pending Seal scan on a foreign receipt or a changed Driver after a 404', async () => {
    const pending: PendingCourierLinehaulOperation = {
      kind: 'SCAN', origin, accountId: account, tripId: id(21), idempotencyKey: operationKey, etag: '"i1"',
      body: { kind: 'SEAL', value: id(321), routing: { routeVersion: 0, routeRevisionId: null } },
    };
    const fixture = await setup(pending);
    const workspace = await originalDetail(21).json();
    workspace.trip.assignment.driverId = id(77);
    fixture.fetcher.mockClear();
    fixture.fetcher.mockResolvedValueOnce(response({
      workspace: { ...workspace, scans: { sealVerified: true, parcelIds: [] } },
      receipt: { operationId: operationKey, targetId: pending.tripId, operation: 'HANDOVER_COURIER_SCAN',
        committedVersion: 1, outcome: 'COMMITTED', replayed: true },
    })).mockResolvedValueOnce(response(null, 404))
      .mockResolvedValueOnce(response(workspace, 200, { ETag: '"i1"' }));
    await expect(fixture.service.reconcilePending(account)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    expect(fixture.pending()).toEqual(pending);
    await expect(fixture.service.reconcilePending(account, true)).rejects.toMatchObject({ status: 412 });
    expect(fixture.pending()).toEqual(pending);
    expect(fixture.fetcher.mock.calls.map(([, options]) => options?.method)).toEqual(['GET', 'GET', 'GET']);
  });

  test('keeps a pending arrival if the matching operation receipt belongs to a different Driver', async () => {
    const fixture = await setup();
    fixture.fetcher.mockResolvedValueOnce(response({
      workspace: { ...arrived, trip: { ...arrived.trip, assignment: { ...arrived.trip.assignment, driverId: id(77) } } },
      receipt: { operationId: operationKey, targetId: tripId, operation: 'TRANSPORT_ARRIVE',
        committedVersion: 5, outcome: 'COMMITTED', replayed: false },
    }, 201));
    await expect(fixture.service.arrive(account, tripId, '"i4"', routeReference))
      .rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    expect(fixture.pending()).toMatchObject({ accountId: account, tripId, idempotencyKey: operationKey });
  });

  test('retains a pending arrival until the original receipt proves a distinct arrival event', async () => {
    const fixture = await setup();
    fixture.disconnect();
    await expect(fixture.service.arrive(account, tripId, '"i4"', routeReference)).rejects.toThrow('disconnect');
    const receipt = { operationId: operationKey, targetId: tripId, operation: 'TRANSPORT_ARRIVE',
      committedVersion: 5, outcome: 'COMMITTED', replayed: true };
    fixture.fetcher.mockResolvedValueOnce(response({
      workspace: { ...arrived, arrival: { ...arrived.arrival!, id: departureId } }, receipt,
    }));
    await expect(fixture.service.reconcilePending(account)).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
    expect(fixture.pending()).toMatchObject({ kind: 'ARRIVE', tripId, idempotencyKey: operationKey });
    fixture.fetcher.mockResolvedValueOnce(response({ workspace: arrived, receipt }));
    await expect(fixture.service.reconcilePending(account)).resolves.toBe(true);
    expect(fixture.pending()).toBeNull();
    expect(fixture.arrivals()).toHaveLength(1);
  });

  test('offers the active trip before received history without removing historical rows', async () => {
    const { service, fetcher } = await setup();
    const { seal, items, provenance, ...summary } = current.trip;
    expect(provenance).toBe('LOCAL_TEST');
    fetcher.mockResolvedValueOnce(response({
      schemaVersion: 'LINEHAUL_TRANSPORT_PAGE_ROUTING_2', total: 2, nextAfter: null,
      items: [originalTrip(1, 'RECEIVED'), {
        trip: { ...summary, sealId: seal.id, itemCount: items.length }, effectiveRoute: currentRoute,
      }],
    }));
    const screen = await render(<CourierLinehaulTransportScreen accountId={account} service={service} />);
    await screen.findByTestId('transport-arrive');
    expect(screen.getByTestId('transport-trip-' + id(1))).toBeOnTheScreen();
    expect(screen.getByTestId('transport-trip-' + tripId)).toHaveProp('accessibilityState', expect.objectContaining({ selected: true }));
  });

  test('keeps one routed camera through Seal and two labels, ignoring stale callbacks and repeated frames', async () => {
    const first = current.trip.items[0];
    const second = { ...first, parcelId: id(18), barcode: 'AP-P-' + id(18).replaceAll('-', '') };
    const fixture = await setup(null, [first, second]);
    const camera = jest.requireMock('expo-camera');
    const permission = jest.spyOn(camera, 'useCameraPermissions').mockReturnValue([{ granted: true }, jest.fn()]);
    try {
      const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={fixture.service} />);
      const preview = await screen.findByTestId('handover-camera');
      const callback = () => screen.getByTestId('handover-camera').props.onBarcodeScanned as
        (event: { data: string }) => Promise<void>;
      const scans = () => fixture.fetcher.mock.calls.filter(([url]) => String(url).includes('/handover/scans'));
      const sealFrame = callback();
      await act(async () => sealFrame({ data: sealId }));
      expect(screen.getByText('Đã quét 0 / 2 kiện.')).toBeOnTheScreen();
      const beforeFirst = callback();
      await act(async () => beforeFirst({ data: sealId }));
      expect(screen.queryByTestId('handover-error')).toBeNull();
      const detail = fixture.service.getHandover.bind(fixture.service);
      let resume!: () => void;
      const paused = new Promise<void>(resolve => { resume = resolve; });
      const read = jest.spyOn(fixture.service, 'getHandover').mockImplementationOnce(async trip => {
        await paused;
        return detail(trip);
      });
      let updating!: Promise<void>;
      await act(async () => { updating = beforeFirst({ data: first.barcode }); });
      await waitFor(() => expect(read).toHaveBeenCalledTimes(1));
      expect(screen.getByTestId('handover-camera') === preview).toBe(true);
      const duringReload = callback();
      await act(async () => duringReload({ data: second.barcode }));
      expect(scans()).toHaveLength(2);
      await act(async () => { resume(); await updating; });
      expect(screen.getByText('Đã quét 1 / 2 kiện.')).toBeOnTheScreen();
      expect(screen.getByTestId('handover-camera') === preview).toBe(true);
      await act(async () => {
        await sealFrame({ data: sealId });
        await beforeFirst({ data: first.barcode });
        await duringReload({ data: second.barcode });
        await callback()({ data: first.barcode });
      });
      expect(scans()).toHaveLength(2);
      expect(screen.queryByTestId('handover-error')).toBeNull();
      await act(async () => {
        const ready = callback();
        await Promise.all([ready({ data: first.barcode }), ready({ data: second.barcode })]);
      });
      expect(screen.queryByTestId('handover-camera')).toBeNull();
      expect(screen.getByTestId('handover-courier-confirm')).toBeDisabled();
      expect(scans().map(([, options]) => JSON.parse(String(options?.body)))).toEqual([
        { kind: 'SEAL', value: sealId, routing: routeReference },
        { kind: 'PARCEL', value: first.barcode, routing: routeReference },
        { kind: 'PARCEL', value: second.barcode, routing: routeReference },
      ]);
      const headers = scans().map(([, options]) => new Headers(options?.headers));
      expect(headers.every(h => h.get('If-Match') === '"i2"')).toBe(true);
      expect(new Set(headers.map(h => h.get('Idempotency-Key'))).size).toBe(3);
      expect(fixture.pending()).toBeNull();
    } finally {
      permission.mockRestore();
    }
  });


  test('uses manual Seal and Parcel inputs with routed Handover and sends the exact proof for each step', async () => {
    const fixture = await setup();
    const screen = await render(<CourierLinehaulHandoverScreen accountId={account} service={fixture.service} />);
    expect(await screen.findByText('Điểm đến hiện hành: NEW-HUB')).toBeOnTheScreen();
    expect(screen.queryByTestId('handover-camera')).toBeNull();
    const input = await screen.findByTestId('handover-manual-code');
    await fireEvent.changeText(input, id(77));
    await fireEvent(input, 'submitEditing');
    const scanPanel = within(screen.getByTestId('handover-scan-panel'));
    expect(await scanPanel.findByRole('alert')).toHaveTextContent(/Quét đúng mã Seal/);
    const scans = () => fixture.fetcher.mock.calls.filter(([url]) => String(url).includes('/handover/scans'));
    expect(scans()).toHaveLength(0);
    await fireEvent.changeText(input, sealId);
    expect(scanPanel.queryByRole('alert')).toBeNull();
    await fireEvent.press(screen.getByTestId('handover-manual-submit'));
    await screen.findByText('Quét lần lượt từng kiện còn thiếu');
    const barcode = current.trip.items[0].barcode;
    await fireEvent.changeText(screen.getByTestId('handover-manual-code'), barcode);
    await fireEvent.press(screen.getByTestId('handover-manual-submit'));
    await screen.findByTestId('handover-courier-confirm');
    await fireEvent.press(screen.getByTestId('handover-vehicle-check'));
    await fireEvent.press(screen.getByTestId('handover-load-check'));
    await fireEvent.press(screen.getByTestId('handover-courier-confirm'));
    await waitFor(() => expect(fixture.pending()).toBeNull());
    const mutations = fixture.fetcher.mock.calls.filter(([url]) => /\/handover\/(scans|confirmations)/.test(String(url)));
    expect(mutations.map(([, options]) => JSON.parse(String(options?.body)))).toEqual([
      { kind: 'SEAL', value: sealId, routing: routeReference },
      { kind: 'PARCEL', value: barcode, routing: routeReference },
      { vehicleChecked: true, loadChecked: true, routing: routeReference },
    ]);
    expect(mutations.every(([url, options]) => String(url).endsWith('?view=ROUTING_2')
      && new Headers(options?.headers).get('If-Match') === '"i2"')).toBe(true);
    expect(new Set(mutations.map(([, options]) => new Headers(options?.headers).get('Idempotency-Key'))).size).toBe(3);
  });

  test('shows the current destination and keeps the original departure destination', async () => {
    const fixture = await setup();
    const screen = await render(<CourierLinehaulTransportScreen service={fixture.service} accountId={account} />);
    expect(await screen.findByText('Điểm đến hiện hành: NEW-HUB')).toBeOnTheScreen();
    expect(screen.getByText('Điểm đến trên chứng từ gốc: OLD-HUB')).toBeOnTheScreen();
    expect(screen.getByText(/Đích khi khởi hành: OLD-HUB/)).toBeOnTheScreen();
    expect(screen.getByTestId('transport-arrive')).toBeOnTheScreen();
    expect(fixture.fetcher.mock.calls.some(([url]) => String(url).includes('/trips?view=TRANSPORT_ROUTING_2'))).toBe(true);
    expect(fixture.fetcher.mock.calls.some(([url]) => String(url).endsWith('/transport?view=ROUTING_2'))).toBe(true);
  });

  test('checks the original 404 without sending and retries the same persisted route only on request', async () => {
    const fixture = await setup();
    fixture.disconnect();
    await expect(fixture.service.arrive(account, tripId, '"i4"', routeReference)).rejects.toThrow('disconnect');
    expect(fixture.pending()).toMatchObject({ origin, kind: 'ARRIVE', tripId, accountId: account,
      etag: '"i4"', idempotencyKey: operationKey, body: { routing: routeReference } });
    await expect(fixture.service.reconcilePending(account)).rejects.toThrow('LINEHAUL_ORIGINAL_OPERATION_UNKNOWN');
    expect(fixture.arrivals()).toHaveLength(1);
    await expect(fixture.service.reconcilePending(account, true)).resolves.toBe(true);
    const [original, retry] = fixture.arrivals();
    expect(retry).toEqual(original);
    expect(String(retry[0])).toBe(`${origin}/api/v1/courier/trips/${tripId}/arrivals?view=ROUTING_2`);
    expect(retry[1]?.headers).toMatchObject({ 'If-Match': '"i4"', 'Idempotency-Key': operationKey });
    expect(JSON.parse(String(retry[1]?.body))).toEqual({ routing: routeReference });
    expect(fixture.fetcher.mock.calls.some(([url]) => String(url).endsWith(`/transport-commands/${operationKey}?view=ROUTING_2`))).toBe(true);
    expect(fixture.pending()).toBeNull();
  });

  test('rejects explicit retry after reroute and retains the original journal', async () => {
    const fixture = await setup();
    fixture.disconnect();
    await expect(fixture.service.arrive(account, tripId, '"i4"', routeReference)).rejects.toThrow('disconnect');
    const prior = fixture.pending();
    fixture.setDetail({
      ...current, trip: { ...current.trip, version: 5 },
      effectiveRoute: { ...currentRoute, tripVersion: 5, routeVersion: 2, routeRevisionId: id(99) },
    });
    await expect(fixture.service.reconcilePending(account, true)).rejects.toMatchObject({ status: 412 });
    expect(fixture.arrivals()).toHaveLength(1);
    expect(fixture.pending()).toEqual(prior);
  });

  test('does not try an original key on a different server', async () => {
    const pending: PendingCourierLinehaulOperation = {
      kind: 'ARRIVE', origin: 'https://127.0.0.1:5544', accountId: account, tripId,
      etag: '"i4"', idempotencyKey: operationKey, body: { routing: routeReference },
    };
    const fixture = await setup(pending);
    fixture.fetcher.mockClear();
    await expect(fixture.service.reconcilePending(account, true)).rejects.toThrow('LINEHAUL_PENDING_OPERATION_OTHER_ORIGIN');
    expect(fixture.fetcher).not.toHaveBeenCalled();
    expect(fixture.pending()).toEqual(pending);
  });

  test('recovers an original receipt without projecting it as current state', async () => {
    const pending: PendingCourierLinehaulOperation = {
      kind: 'DEPART', origin, accountId: account, tripId,
      etag: '"i2"', idempotencyKey: operationKey,
      body: { routing: { routeVersion: 0, routeRevisionId: null } },
    };
    const fixture = await setup(pending);
    fixture.setDetail(arrived);
    fixture.fetcher.mockImplementationOnce(async () => response({
      workspace: {
        ...current, trip: { ...current.trip, version: 3 },
        effectiveRoute: departureRoute,
      },
      receipt: { operationId: operationKey, targetId: tripId, operation: 'TRANSPORT_DEPART',
        committedVersion: 3, outcome: 'COMMITTED', replayed: true },
    }));
    await expect(fixture.service.reconcilePending(account)).resolves.toBe(true);
    const { workspace, etag } = await fixture.service.getTransportWorkspace(tripId);
    expect(workspace.trip.state).toBe('ARRIVED');
    expect(etag).toBe('"i5"');
    expect(fixture.arrivals()).toHaveLength(0);
    expect(fixture.pending()).toBeNull();
  });

  test('unavailable routed producer and mismatched ETag never fall back to legacy', async () => {
    const fixture = await setup();
    fixture.fetcher.mockClear();
    fixture.fetcher.mockImplementationOnce(async () => response({ code: 'TRANSFER_UNAVAILABLE' }, 503));
    await expect(fixture.service.listTransportTrips()).rejects.toMatchObject({ status: 503 });
    expect(fixture.fetcher).toHaveBeenCalledTimes(1);
    fixture.fetcher.mockImplementationOnce(async () => response(current, 200, { ETag: '"i3"' }));
    await expect(fixture.service.getTransportWorkspace(tripId)).rejects.toMatchObject({ status: 502 });
    expect(fixture.fetcher.mock.calls.every(([url]) => String(url).includes('ROUTING_2'))).toBe(true);
  });

  test('a routed retry cannot borrow a new login while the journal is being read', async () => {
    const fixture = await setup();
    fixture.disconnect();
    await expect(fixture.service.arrive(account, tripId, '"i4"', routeReference)).rejects.toThrow('disconnect');
    const original = fixture.pending();
    let finish!: () => void;
    const pause = new Promise<void>(resolve => { finish = resolve; });
    const clearPending = jest.fn(async () => {});
    const service = new CourierLinehaulHandoverService({
      api: fixture.api,
      sessionManager: fixture.manager,
      operationStore: {
        getPending: async () => { await pause; return original; },
        setPending: async () => { throw new Error('unexpected write'); },
        clearPending,
      },
    });
    const retry = service.reconcilePending(account, true);
    await fixture.manager.logout();
    await fixture.manager.login('courier@example.invalid', 'test-only');
    fixture.fetcher.mockClear();
    finish();
    await expect(retry).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
    expect(fixture.fetcher).not.toHaveBeenCalled();
    expect(clearPending).not.toHaveBeenCalled();
    expect(fixture.manager.getSnapshot().status).toBe('AUTHENTICATED');
  });

  test('logout while reading the original key prevents a later replay', async () => {
    const fixture = await setup();
    fixture.disconnect();
    await expect(fixture.service.arrive(account, tripId, '"i4"', routeReference)).rejects.toThrow('disconnect');
    let finishRead!: (value: Response) => void;
    let markReadStarted!: () => void;
    const readStarted = new Promise<void>(resolve => { markReadStarted = resolve; });
    fixture.fetcher.mockImplementationOnce(() => {
      const pendingRead = new Promise<Response>(resolve => { finishRead = resolve; });
      markReadStarted();
      return pendingRead;
    });
    const outcome = expect(fixture.service.reconcilePending(account, true)).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
    await readStarted;
    await fixture.manager.logout();
    finishRead(response({ code: 'RESOURCE_NOT_FOUND' }, 404));
    await outcome;
    expect(fixture.arrivals()).toHaveLength(1);
    expect(fixture.pending()).not.toBeNull();
  });

  test('rejects malformed route proof, changed event snapshot and foreign held parcel', () => {
    for (const malformed of [
      { ...current, effectiveRoute: { ...currentRoute, routeVersion: '1' } },
      { ...current, departureRoute: { ...departureRoute, tripVersion: 4 } },
      { ...current, courierHeldParcelIds: [id(100)] },
      { ...current, effectiveRoute: { ...currentRoute, assignmentId: id(101) } },
    ]) {
      expect(() => parseCourierRoutedTransportWorkspace(malformed, tripId)).toThrow('INVALID_ROUTED_TRANSPORT_RESPONSE');
    }
  });
});
