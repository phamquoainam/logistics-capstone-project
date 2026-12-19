import { render, waitFor } from '@testing-library/react-native';
import React from 'react';

import App from '../App';
import { expo } from '../app.json';
import type { CourierNativeApiClient } from '../src/platform/api/courierNativeApi';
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
    getCourierHandovers: async () => ({ items: [], total: 0, nextAfter: null }),
    getCourierHandover: async () => {
      throw new Error('not called');
    },
    scanCourierHandover: async () => {
      throw new Error('not called');
    },
    confirmCourierHandover: async () => {
      throw new Error('not called');
    },
    getCourierLinehaulCommand: async () => {
      throw new Error('not called');
    },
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
  };
}

test('courier app renders Login screen after mount and remount when unauthenticated', async () => {
  const first = await render(
    <App api={createNoopApi()} tokenStore={createEmptyStore()} />,
  );
  await waitFor(() => {
    expect(first.getByText(expo.name)).toBeOnTheScreen();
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
