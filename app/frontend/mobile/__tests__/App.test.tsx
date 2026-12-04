import { act, fireEvent, render, waitFor } from '@testing-library/react-native';
import React from 'react';

import App from '../App';
import type {
  CourierNativeApiClient,
  NativeSession,
} from '../src/platform/api/courierNativeApi';
import type { CourierRefreshTokenStore } from '../src/platform/secure-storage/courierTokenStorage';

function createEmptyStore(): CourierRefreshTokenStore {
  return {
    getRefreshToken: async () => null,
    setRefreshToken: async () => {},
    clearRefreshToken: async () => {},
  };
}

function createNoopApi(): CourierNativeApiClient {
  return {
    activate: async () => {},
    login: async () => {
      throw new Error('not called');
    },
    refresh: async () => {
      throw new Error('not called');
    },
    logout: async () => {},
    getMe: async () => {
      throw new Error('not called');
    },
    requestRecovery: async () => {},
    confirmRecovery: async () => {},
    getSites: async () => ({ items: [] }),
    getAssignedTrips: async () => ({ items: [], total: 0, nextAfter: null }),
    getAssignedTrip: async () => {
      throw new Error('not called');
    },
  };
}

test('courier app renders Login screen after mount and remount when unauthenticated', async () => {
  const first = await render(
    <App api={createNoopApi()} tokenStore={createEmptyStore()} />,
  );
  await waitFor(() => {
    expect(first.getByText('ArgoPost Courier')).toBeOnTheScreen();
    expect(first.getByTestId('courier-primary-submit')).toBeOnTheScreen();
  });
  expect(first.queryByText(/uncaught|fatal|exception/i)).toBeNull();
  await first.unmount();

  const restarted = await render(
    <App api={createNoopApi()} tokenStore={createEmptyStore()} />,
  );
  await waitFor(() => {
    expect(restarted.getAllByText('ArgoPost Courier')).toHaveLength(1);
  });
});

test('authenticated app reads assigned trips and detail through the native API client', async () => {
  const session: NativeSession = {
    accountId: '11111111-1111-4111-8111-111111111111',
    accessToken: 'authenticated-access-token',
    refreshToken: 'authenticated-refresh-token',
    expiresAt: '2026-12-04T10:00:00Z',
    absoluteExpiresAt: '2026-12-04T18:00:00Z',
  };
  const originSiteId = '22222222-2222-4222-8222-222222222222';
  const destinationSiteId = '33333333-3333-4333-8333-333333333333';
  const tripId = '44444444-4444-4444-8444-444444444444';
  const route = {
    originSiteId,
    originSiteVersion: 1,
    destinationSiteId,
    destinationCode: 'HUB-HCM-01',
    destinationSiteVersion: 1,
    linkId: '55555555-5555-4555-8555-555555555555',
    linkVersion: 1,
    datasetVersion: 'NETWORK-V1',
    serviceCode: 'STANDARD',
    originAreaCode: 'HCM',
    destinationAreaCode: 'HCM',
    effectiveFrom: '2026-12-01T00:00:00Z',
    effectiveTo: null,
  };
  const assignment = {
    id: '66666666-6666-4666-8666-666666666666',
    version: 1,
    driverId: session.accountId,
    driverDisplayName: 'Courier A',
  };
  const summary = {
    id: tripId,
    code: 'AP-T-00000000000000000000000000000001',
    version: 1,
    state: 'ASSIGNED' as const,
    manifestId: '77777777-7777-4777-8777-777777777777',
    manifestVersion: 1,
    route,
    assignment,
    createdAt: '2026-12-04T08:00:00Z',
    updatedAt: '2026-12-04T08:00:00Z',
    sealId: '88888888-8888-4888-8888-888888888888',
    itemCount: 1,
  };
  const api: CourierNativeApiClient = {
    ...createNoopApi(),
    refresh: async () => session,
    getMe: async () => ({
      accountId: session.accountId,
      displayName: 'Courier A',
      securityVersion: 1,
    }),
    getSites: async () => ({
      items: [
        { id: originSiteId, code: 'STA-HCM-01', name: 'Station HCM', type: 'STATION', version: 1 },
        { id: destinationSiteId, code: 'HUB-HCM-01', name: 'Hub HCM', type: 'HUB', version: 1 },
      ],
    }),
    getAssignedTrips: jest.fn(async (accessToken: string) => {
      expect(accessToken).toBe(session.accessToken);
      return { items: [summary], total: 1, nextAfter: null };
    }),
    getAssignedTrip: jest.fn(async (accessToken: string, requestedTripId: string) => {
      expect(accessToken).toBe(session.accessToken);
      expect(requestedTripId).toBe(tripId);
      return {
        id: tripId,
        code: summary.code,
        version: 1,
        state: 'ASSIGNED' as const,
        manifestId: summary.manifestId,
        manifestVersion: 1,
        route,
        assignment,
        createdAt: summary.createdAt,
        updatedAt: summary.updatedAt,
        seal: {
          id: summary.sealId,
          manifestVersion: 1,
          sealedAt: summary.createdAt,
        },
        items: [
          {
            parcelId: '99999999-9999-4999-8999-999999999999',
            shipmentId: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
            barcode: 'AP-P-00000000000000000000000000000001',
          },
        ],
        provenance: 'LOCAL_TEST' as const,
      };
    }),
  };
  const store: CourierRefreshTokenStore = {
    getRefreshToken: async () => session.refreshToken,
    setRefreshToken: async () => {},
    clearRefreshToken: async () => {},
  };

  const screen = await render(<App api={api} tokenStore={store} />);
  await act(async () => {
    fireEvent.press(await screen.findByTestId('tab-trips'));
  });

  expect(await screen.findByText(summary.code)).toBeOnTheScreen();
  expect(await screen.findByText('AP-P-00000000000000000000000000000001')).toBeOnTheScreen();
  expect(api.getAssignedTrips).toHaveBeenCalledWith(session.accessToken, undefined);
  expect(api.getAssignedTrip).toHaveBeenCalledWith(session.accessToken, tripId);
  expect(screen.queryByTestId('linehaul-handover-button')).toBeNull();
  expect(screen.queryByTestId('linehaul-depart-button')).toBeNull();
});
