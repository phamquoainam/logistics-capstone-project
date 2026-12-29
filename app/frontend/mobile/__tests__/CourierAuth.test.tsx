import { act, fireEvent, render } from '@testing-library/react-native';
import React from 'react';
import { AppState } from 'react-native';

import { syntheticLocationSession } from './fixtures/syntheticLocationSession';
import App from '../App';
import { CourierAuthSessionManager } from '../src/features/auth/courierAuthSession';
import {
  CourierApiError,
  createCourierNativeApiClient,
  type CourierNativeApiClient,
  type NativeSession,
} from '../src/platform/api/courierNativeApi';
import type { CourierRefreshTokenStore } from '../src/platform/secure-storage/courierTokenStorage';

function createMemoryTokenStore(initial: string | null = null) {
  let stored = initial;
  const store: CourierRefreshTokenStore = {
    getRefreshToken: async () => stored,
    setRefreshToken: async (token: string) => {
      stored = token;
    },
    clearRefreshToken: async () => {
      stored = null;
    },
  };
  return {
    store,
    peek: () => stored,
  };
}

const VALID_SESSION: NativeSession = {
  accountId: '11111111-1111-4111-8111-111111111111',
  accessToken: 'jwt-access-token-1',
  refreshToken: 'AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAw',
  expiresAt: '2026-12-02T08:15:00Z',
  absoluteExpiresAt: '2026-12-02T16:00:00Z',
};

function createMockApi(overrides: Partial<CourierNativeApiClient> = {}): CourierNativeApiClient {
  return {
    getCourierDeliveryAssignments: jest.fn(async () => ({ items: [], nextAfter: null })),
    activate: jest.fn(async () => {}),
    login: jest.fn(async () => VALID_SESSION),
    refresh: jest.fn(async () => ({
      ...VALID_SESSION,
      accessToken: 'jwt-access-token-2',
      refreshToken: 'BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBw',
    })),
    logout: jest.fn(async () => {}),
    getMe: jest.fn(async () => ({
      accountId: VALID_SESSION.accountId,
      displayName: 'Nguyễn Văn Courier',
      securityVersion: 1,
    })),
    requestRecovery: jest.fn(async () => {}),
    confirmRecovery: jest.fn(async () => {}),
    getSites: jest.fn(async () => ({
      items: [
        {
          id: '22222222-2222-4222-8222-222222222222',
          code: 'STA-HCM-01',
          name: 'Trạm Quận 1',
          type: 'STATION' as const,
          version: 1,
        },
      ],
    })),
    getCourierHandovers: jest.fn(async () => ({
      items: [],
      total: 0,
      nextAfter: null,
    })),
    getCourierHandover: jest.fn(async () => {
      throw new Error('not called');
    }),
    scanCourierHandover: jest.fn(async () => {
      throw new Error('not called');
    }),
    confirmCourierHandover: jest.fn(async () => {
      throw new Error('not called');
    }),
    getCourierLinehaulCommand: jest.fn(async () => {
      throw new Error('not called');
    }),
    getCourierTransportTrips: jest.fn(async () => ({ items: [], total: 0, nextAfter: null })),
    getCourierTransportWorkspace: jest.fn(async () => {
      throw new Error('not called');
    }),
    departCourierTrip: jest.fn(async () => {
      throw new Error('not called');
    }),
    arriveCourierTrip: jest.fn(async () => {
      throw new Error('not called');
    }),
    getCourierTransportCommand: jest.fn(async () => {
      throw new Error('not called');
    }),
    ...overrides,
  };
}

describe('M6-06 DEC-18 synthetic location contract', () => {
  const sample = (recordedAt: number, accuracy = 50) => ({ source: 'TEST' as const, recordedAt, accuracy });
  async function setup() {
    const auth = new CourierAuthSessionManager({ api: createMockApi(), tokenStore: createMemoryTokenStore().store });
    const login = () => auth.login('courier@example.test', 'synthetic');
    await login();
    const state = { foreground: true, version: 1, active: true, permitted: true };
    const sharing = syntheticLocationSession(auth, VALID_SESSION.accountId, () => state.foreground,
      () => state.version === 1 && state.active && state.permitted);
    return { auth, login, state, sharing };
  }

  test('ages the original observation even when it arrived late', async () => {
    const { sharing } = await setup();
    expect(sharing.freshness(0)).toBe('OFF');
    const receive = sharing.optIn()!;
    expect(sharing.freshness(0)).toBe('EMPTY');
    expect(receive(sample(1_000), 61_000)).toBe(true);
    expect(sharing.freshness(61_000)).toBe('CURRENT');
    expect(sharing.freshness(61_001)).toBe('STALE');
    expect(receive(sample(16_000), 90_000)).toBe(true);
    expect(sharing.freshness(90_000)).toBe('STALE');
  });

  test('rejects bad accuracy, reversed times, duplicates and bursts without replacing the latest observation', async () => {
    const { sharing } = await setup();
    const receive = sharing.optIn()!;
    expect(receive(sample(20_000), 30_000)).toBe(true);
    for (const accuracy of [-1, 50.001, NaN, Infinity]) expect(receive(sample(35_000, accuracy), 45_000)).toBe(false);
    for (const time of [19_000, 20_000, 34_999, 45_001, NaN]) expect(receive(sample(time), 45_000)).toBe(false);
    expect(receive(sample(35_000), 44_999)).toBe(false);
    expect(sharing.freshness(80_001)).toBe('STALE');
  });

  test('stops immediately and retires callbacks without resetting the sampling limit', async () => {
    const { sharing } = await setup();
    const first = sharing.optIn()!;
    expect(first(sample(1_000), 1_000)).toBe(true);
    sharing.stop();
    const second = sharing.optIn()!;
    expect(sharing.freshness(2_000)).toBe('EMPTY');
    expect(first(sample(16_000), 16_000)).toBe(false);
    expect(second(sample(15_999), 15_999)).toBe(false);
    expect(second(sample(16_000), 16_000)).toBe(true);
  });

  test.each([{ foreground: false }, { active: false }, { permitted: false }, { version: 2 }])(
    'requires a new opt-in after %o even with no intervening sample', async change => {
      const { sharing, state } = await setup();
      const receive = sharing.optIn()!;
      const previous = { ...state };
      Object.assign(state, change);
      expect(sharing.recheck()).toBe(false);
      Object.assign(state, previous);
      expect(receive(sample(100), 100)).toBe(false);
      expect(sharing.freshness(100)).toBe('OFF');
      Object.assign(state, change);
      expect(sharing.optIn()).toBeNull();
    },
  );

  test.each(['logout', 'revocation', 'expiry'])('invalidates the original callback across %s and same-account login', async cause => {
    const { auth, sharing, login } = await setup();
    const receive = sharing.optIn()!;
    if (cause === 'logout') await auth.logout();
    else {
      const failure = cause === 'expiry' ? { status: 401, code: 'SESSION_INVALID' } : { status: 403, code: 'AUTHORITY_REQUIRED' };
      await expect(auth.runAuthenticated(async () => { throw new CourierApiError(failure); })).rejects.toThrow();
    }
    expect(auth.getSnapshot().status).toBe('UNAUTHENTICATED');
    await login();
    expect(receive(sample(100), 100)).toBe(false);
    expect(sharing.freshness(100)).toBe('OFF');
  });
});

describe('CUR-01 Courier Native Authentication & Mobile Shell', () => {
  test.each(['login', 'activate', 'requestRecovery', 'confirmRecovery'] as const)(
    'two quick presses send only one %s request while the first is pending', async action => {
      const api = createMockApi();
      let finish!: () => void;
      const gate = new Promise<void>(resolve => { finish = resolve; });
      if (action === 'login') jest.mocked(api.login).mockImplementation(async () => { await gate; return VALID_SESSION; });
      else jest.mocked(api[action]).mockImplementation(() => gate);

      const { store } = createMemoryTokenStore();
      const screen = await render(<App api={api} tokenStore={store} />);
      const press = (id: string) => fireEvent.press(screen.getByTestId(id));
      await fireEvent.changeText(await screen.findByTestId('courier-email-input'), 'courier@example.invalid');
      if (action === 'activate') await press('courier-open-activate');
      if (action === 'requestRecovery' || action === 'confirmRecovery') await press('courier-open-recovery');
      if (action === 'confirmRecovery') await press('courier-primary-submit');
      if (action === 'activate' || action === 'confirmRecovery')
        await fireEvent.changeText(screen.getByTestId('courier-proof-input'), 'synthetic-code');
      if (action !== 'requestRecovery')
        await fireEvent.changeText(screen.getByTestId('courier-password-input'), 'synthetic-password');

      const button = screen.getByTestId('courier-primary-submit');
      try {
        await act(async () => {
          await fireEvent.press(button);
          await fireEvent.press(button);
        });
        expect(api[action]).toHaveBeenCalledTimes(1);
        expect(screen.getByTestId('courier-primary-submit')).toBeDisabled();
      } finally {
        await act(async () => { finish(); });
      }
      if (action === 'login') expect(await screen.findByTestId('tab-home')).toBeOnTheScreen();
      else expect(screen.getByTestId('courier-primary-submit')).toBeEnabled();
    },
  );

  test('after a login outage only a new explicit press can start a new session', async () => {
    const api = createMockApi();
    jest.mocked(api.login).mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' }));
    const { store, peek } = createMemoryTokenStore();
    const screen = await render(<App api={api} tokenStore={store} />);
    await fireEvent.changeText(await screen.findByTestId('courier-email-input'), 'courier@example.invalid');
    await fireEvent.changeText(screen.getByTestId('courier-password-input'), 'synthetic-password');
    await fireEvent.press(screen.getByTestId('courier-primary-submit'));
    expect(await screen.findByText(/tạm thời gián đoạn/i)).toBeOnTheScreen();
    expect(screen.getByTestId('courier-password-input').props.value).toBe('');
    expect(peek()).toBeNull();
    await fireEvent.changeText(screen.getByTestId('courier-password-input'), 'synthetic-retry');
    expect(api.login).toHaveBeenCalledTimes(1);
    await fireEvent.press(screen.getByTestId('courier-primary-submit'));
    expect(await screen.findByTestId('tab-home')).toBeOnTheScreen();
    expect(api.login).toHaveBeenCalledTimes(2);
  });

  test.each([
    [500, 'UNRECOGNIZED_TEST_DETAIL', undefined, /hệ thống tạm thời gián đoạn/i],
    [404, 'HTTP_404', undefined, /không thể xử lý yêu cầu/i],
    [429, 'RATE_LIMITED', -12, /thao tác quá nhanh.*thử lại sau\./i],
    [429, 'RATE_LIMITED', 12, /thử lại sau 12 giây/i],
  ] as const)('login handles HTTP %s without displaying server codes or invalid delay (%s, %s)', async (status, code, retryAfterSeconds, expected) => {
    const api = createMockApi();
    jest.mocked(api.login).mockRejectedValueOnce(new CourierApiError({ status, code, retryAfterSeconds }));
    const { store, peek } = createMemoryTokenStore();
    const screen = await render(<App api={api} tokenStore={store} />);

    await fireEvent.changeText(await screen.findByTestId('courier-email-input'), 'courier@example.invalid');
    await fireEvent.changeText(screen.getByTestId('courier-password-input'), 'synthetic-password');
    await fireEvent.press(screen.getByTestId('courier-primary-submit'));

    expect(screen.getByText(expected)).toBeOnTheScreen();
    expect(screen.queryByText(/UNRECOGNIZED_TEST_DETAIL|HTTP_404|-12 giây/)).toBeNull();
    expect(screen.getByTestId('courier-password-input').props.value).toBe('');
    expect(screen.getByTestId('courier-email-input').props.value).toBe('courier@example.invalid');
    expect(screen.queryByTestId('home-refresh-button')).toBeNull();
    expect(peek()).toBeNull();
  });


  test.each([
    ['offline', new TypeError('private transport detail'), /không thể xác minh phiên đăng nhập/i],
    ['server', new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' }), /tạm thời gián đoạn/i],
    ['denial', new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' }), /không có quyền truy cập/i],
    ['expiry', new CourierApiError({ status: 401, code: 'SESSION_INVALID' }), /phiên đăng nhập đã hết hạn hoặc bị thu hồi/i],
  ] as const)('cold start explains %s without exposing private context', async (reason, error, expected) => {
    const api = createMockApi();
    jest.mocked(api.refresh).mockRejectedValueOnce(error);
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const screen = await render(<App api={api} tokenStore={store} />);

    await screen.findByTestId('courier-email-input');
    expect(screen.getByText(expected)).toBeOnTheScreen();
    if (reason !== 'expiry') expect(screen.queryByText(/hết hạn hoặc bị thu hồi/i)).toBeNull();
    expect(screen.queryByText(/private transport detail/)).toBeNull();
    expect(screen.queryByTestId('home-refresh-button')).toBeNull();
    expect(api.refresh).toHaveBeenCalledTimes(1);
    expect(api.getMe).not.toHaveBeenCalled();
    expect(peek()).toBeNull();
  });

  test('an unavailable Site list after token rotation is not evidence of expiry', async () => {
    const api = createMockApi();
    jest.mocked(api.getSites).mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' }));
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });

    await expect(manager.restoreSession()).resolves.toBe(false);
    expect(manager.getSnapshot()).toMatchObject({
      status: 'UNAUTHENTICATED', subject: null, accountId: null, sites: [], notice: expect.stringMatching(/tạm thời gián đoạn/i),
    });
    expect(manager.getAccessToken()).toBeNull();
    expect(peek()).toBeNull();
  });

  test('a failed refresh during work closes the session without claiming revocation on a network error', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    jest.mocked(api.refresh).mockRejectedValueOnce(new TypeError('private transport detail'));

    await expect(manager.refresh()).rejects.toBeInstanceOf(TypeError);
    expect(manager.getSnapshot()).toMatchObject({
      status: 'UNAUTHENTICATED', subject: null, accountId: null, sites: [], notice: expect.stringMatching(/không thể xác minh phiên đăng nhập/i),
    });
    expect(manager.getAccessToken()).toBeNull();
    expect(peek()).toBeNull();
  });


  test.each(['login', 'restore'])('publishes no authenticated state during the first %s profile check', async phase => {
    const api = createMockApi();
    const { store } = createMemoryTokenStore(phase === 'restore' ? VALID_SESSION.refreshToken : null);
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    let release!: () => void;
    const gate = new Promise<void>(resolve => { release = resolve; });
    let started!: () => void;
    const reading = new Promise<void>(resolve => { started = resolve; });
    jest.mocked(api.getMe).mockImplementationOnce(async () => {
      started();
      await gate;
      return { accountId: VALID_SESSION.accountId, displayName: 'Current Courier', securityVersion: 1 };
    });
    const ready = phase === 'login' ? manager.login('courier@example.invalid', 'synthetic-password') : manager.restoreSession();
    await reading;
    const snapshot = manager.getSnapshot();
    const operation = jest.fn(async () => 'private');
    const premature = manager.runAuthenticated(operation).catch(() => undefined);
    release();
    await Promise.all([premature, ready]);
    expect(snapshot.status).not.toBe('AUTHENTICATED');
    expect(operation).not.toHaveBeenCalled();
    expect(manager.getSnapshot().status).toBe('AUTHENTICATED');
  });

  test.each(['getMe', 'getSites'] as const)('a fast outage cannot mask a later %s authority denial', async endpoint => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    const unavailable = new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' });
    const denied = new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' });
    let rejectRead!: (reason: Error) => void;
    const delayed = new Promise<never>((_, reject) => { rejectRead = reject; });
    if (endpoint === 'getMe') {
      jest.mocked(api.getMe).mockReturnValueOnce(delayed);
      jest.mocked(api.getSites).mockRejectedValueOnce(unavailable);
    } else {
      jest.mocked(api.getSites).mockReturnValueOnce(delayed);
      jest.mocked(api.getMe).mockRejectedValueOnce(unavailable);
    }
    const result = manager.reloadContext().catch(error => error);
    await Promise.resolve();
    rejectRead(denied);
    expect(await result).toBe(denied);
    expect(manager.getSnapshot()).toMatchObject({ status: 'UNAUTHENTICATED', accountId: null, subject: null, sites: [] });
    expect(manager.getAccessToken()).toBeNull();
    expect(peek()).toBeNull();
    expect(api.refresh).not.toHaveBeenCalled();
  });

  test('a Site outage alone keeps a current Courier signed in but cannot hide a foreign profile', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    const unavailable = new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' });
    jest.mocked(api.getSites).mockRejectedValue(unavailable);
    await expect(manager.reloadContext()).rejects.toBe(unavailable);
    expect(manager.getSnapshot().status).toBe('AUTHENTICATED');
    expect(peek()).toBe(VALID_SESSION.refreshToken);
    jest.mocked(api.getMe).mockResolvedValueOnce({
      accountId: '22222222-2222-4222-8222-222222222222', displayName: 'Other Courier', securityVersion: 1,
    });
    await expect(manager.reloadContext()).rejects.toBeInstanceOf(CourierApiError);
    expect(manager.getSnapshot()).toMatchObject({ status: 'UNAUTHENTICATED', accountId: null, subject: null, sites: [] });
    expect(peek()).toBeNull();
  });

  test('ignores an old profile mismatch that resolves after logout and a verified new login', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    let reply!: () => void;
    const gate = new Promise<void>(resolve => { reply = resolve; });
    jest.mocked(api.getMe).mockImplementationOnce(async () => {
      await gate;
      return { accountId: '22222222-2222-4222-8222-222222222222', displayName: 'Late profile', securityVersion: 1 };
    });
    const delayed = manager.reloadContext();
    await manager.logout();
    await manager.login('courier@example.invalid', 'synthetic-password');
    reply();
    await expect(delayed).rejects.toMatchObject({ code: 'SESSION_CHANGED' });
    expect(manager.getSnapshot().subject?.accountId).toBe(VALID_SESSION.accountId);
    expect(peek()).toBe(VALID_SESSION.refreshToken);
  });

  test('a rotated session for a different Courier cannot retry a protected operation', async () => {
    const foreign = { ...VALID_SESSION, accountId: '22222222-2222-4222-8222-222222222222',
      accessToken: 'different-access', refreshToken: 'C'.repeat(43) };
    const api = createMockApi({ refresh: jest.fn(async () => foreign) });
    const { store, peek } = createMemoryTokenStore();
    const persist = jest.spyOn(store, 'setRefreshToken');
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    const operation = jest.fn(async (token: string) => {
      if (token === VALID_SESSION.accessToken) throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
      return 'unexpected retry';
    });
    await expect(manager.runAuthenticated(operation)).rejects.toBeDefined();
    expect(operation).toHaveBeenCalledTimes(1);
    expect(persist).not.toHaveBeenCalledWith(foreign.refreshToken);
    expect(manager.getSnapshot()).toMatchObject({ status: 'UNAUTHENTICATED', accountId: null, subject: null, sites: [] });
    expect(manager.getAccessToken()).toBeNull();
    expect(peek()).toBeNull();
  });

  test.each(['login', 'restore', 'reload'])('rejects a mismatched current profile during %s', async phase => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore(phase === 'restore' ? VALID_SESSION.refreshToken : null);
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    const login = () => manager.login('courier@example.invalid', 'synthetic-password');
    if (phase === 'reload') await login();
    const visible = jest.fn();
    manager.subscribe(visible);
    jest.mocked(api.getMe).mockResolvedValueOnce({
      accountId: '22222222-2222-4222-8222-222222222222', displayName: 'Foreign profile', securityVersion: 1,
    });
    if (phase === 'restore') await expect(manager.restoreSession()).resolves.toBe(false);
    else await expect(phase === 'login' ? login() : manager.reloadContext()).rejects.toBeDefined();
    expect(visible).not.toHaveBeenCalledWith(expect.objectContaining({ subject: expect.objectContaining({ displayName: 'Foreign profile' }) }));
    expect(manager.getSnapshot()).toMatchObject({ status: 'UNAUTHENTICATED', accountId: null, subject: null, sites: [] });
    expect(api.refresh).toHaveBeenCalledTimes(phase === 'restore' ? 1 : 0);
    expect(peek()).toBeNull();
  });

  test('Profile never renders another Courier or keeps the old private shell after an inconsistent profile response', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const screen = await render(<App api={api} tokenStore={store} />);
    await fireEvent.press(await screen.findByTestId('tab-profile'));
    jest.mocked(api.getMe).mockResolvedValueOnce({
      accountId: '22222222-2222-4222-8222-222222222222', displayName: 'Foreign profile', securityVersion: 1,
    });
    await fireEvent.press(screen.getByTestId('profile-refresh-button'));
    expect(screen.queryByText('Foreign profile')).toBeNull();
    expect(screen.queryByTestId('tab-home')).toBeNull();
    expect(await screen.findByTestId('courier-email-input')).toBeOnTheScreen();
    expect(peek()).toBeNull();
  });

  test('failed first profile read cannot leave a new authenticated session or restore a partial login', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    jest.mocked(api.getSites).mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' }));
    await expect(manager.login('courier@example.invalid', 'synthetic-password')).rejects.toMatchObject({ status: 503 });
    expect(manager.getSnapshot()).toMatchObject({ status: 'UNAUTHENTICATED', accountId: null, subject: null, sites: [] });
    expect(manager.getAccessToken()).toBeNull();
    expect(peek()).toBeNull();
    await expect(manager.restoreSession()).resolves.toBe(false);
    expect(api.refresh).not.toHaveBeenCalled();
  });

  test('logs in valid Courier, shows Home and Profile, and clears credentials on 204 logout', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();

    const screen = await render(<App api={api} tokenStore={store} />);

    const emailInput = await screen.findByTestId('courier-email-input');
    await fireEvent.changeText(emailInput, 'courier@argopost.local');
    await fireEvent.changeText(
      screen.getByTestId('courier-password-input'),
      '  exact-password-15+  ',
    );
    await fireEvent.press(screen.getByTestId('courier-primary-submit'));

    expect(await screen.findByText('Nguyễn Văn Courier')).toBeOnTheScreen();
    expect(await screen.findByTestId('home-tasks-empty')).toBeOnTheScreen();
    await fireEvent.press(screen.getByRole('button', { name: /Địa điểm được cấp quyền/, expanded: false }));
    expect(screen.getByText('Trạm Quận 1')).toBeOnTheScreen();

    // Password must never be trimmed.
    expect(api.login).toHaveBeenCalledWith({
      email: 'courier@argopost.local',
      password: '  exact-password-15+  ',
    });
    expect(peek()).toBe(VALID_SESSION.refreshToken);

    await fireEvent.press(screen.getByTestId('tab-profile'));
    const logoutBtn = await screen.findByTestId('profile-logout-button');

    await fireEvent.press(logoutBtn);
    await screen.findByTestId('courier-email-input');

    expect(api.logout).toHaveBeenCalledWith({
      refreshToken: VALID_SESSION.refreshToken,
    });
    expect(peek()).toBeNull();
  });

  test.each(['empty', 'unavailable'] as const)('Scan keeps delivery reachable when Handover is %s without submitting a command', async state => {
    const api = createMockApi();
    if (state === 'unavailable') {
      jest.mocked(api.getCourierHandovers).mockRejectedValueOnce(
        new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' }),
      );
    }
    const { store } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const operations = { getPending: jest.fn(async () => null), setPending: jest.fn(), clearPending: jest.fn() };
    const screen = await render(<App api={api} tokenStore={store} linehaulOperationStore={operations} />);
    await screen.findByTestId('home-tasks-empty');
    await fireEvent.press(screen.getByTestId('tab-scan'));
    expect(await screen.findByTestId('scan-unavailable')).toBeOnTheScreen();
    expect(screen.queryByText(/Fixture M0|ASG-M0|PKG-M0|JPG mẫu/)).toBeNull();
    expect(screen.queryByTestId('request-camera-button')).toBeNull();
    expect(screen.queryByTestId('upload-evidence-button')).toBeNull();
    expect(api.getCourierHandovers).not.toHaveBeenCalled();
    expect(api.getCourierDeliveryAssignments).toHaveBeenCalledTimes(1);

    await fireEvent.press(screen.getByRole('button', { name: 'Mở chuyến bàn giao' }));
    if (state === 'unavailable') {
      expect(await screen.findByText(/Chưa đọc được tuyến bàn giao/)).toBeOnTheScreen();
      expect(screen.queryByTestId('handover-empty')).toBeNull();
      expect(screen.getByTestId('handover-refresh')).toBeEnabled();
    } else {
      expect(await screen.findByTestId('handover-empty')).toBeOnTheScreen();
    }
    expect(screen.getByTestId('tab-handover')).toHaveProp('accessibilityState', expect.objectContaining({ selected: true }));
    expect(screen.queryByTestId('handover-camera')).toBeNull();
    expect(api.getCourierHandovers).toHaveBeenCalledTimes(1);
    expect(api.scanCourierHandover).not.toHaveBeenCalled();
    expect(operations.getPending).toHaveBeenCalledTimes(1);
    expect(operations.setPending).not.toHaveBeenCalled();
    expect(operations.clearPending).not.toHaveBeenCalled();

    await fireEvent.press(screen.getByTestId('tab-scan'));
    await fireEvent.press(screen.getByRole('button', { name: 'Mở phân công giao hàng' }));
    expect(screen.getByTestId('tab-home')).toHaveProp('accessibilityState', expect.objectContaining({ selected: true }));
    expect(api.getCourierDeliveryAssignments).toHaveBeenCalledTimes(2);
    expect(screen.queryByTestId('scan-unavailable')).toBeNull();
    expect(screen.queryByTestId('handover-error')).toBeNull();
    expect(await screen.findByTestId('home-tasks-empty')).toBeOnTheScreen();
  });

  test('keeps email and clears password when non-Courier or invalid credentials are rejected', async () => {
    const api = createMockApi({
      login: jest.fn(async () => {
        throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
      }),
    });
    const { store, peek } = createMemoryTokenStore();

    const screen = await render(<App api={api} tokenStore={store} />);
    const emailInput = await screen.findByTestId('courier-email-input');

    await fireEvent.changeText(emailInput, 'customer@argopost.local');
    await fireEvent.changeText(
      screen.getByTestId('courier-password-input'),
      'wrong-secret-password',
    );
    await fireEvent.press(screen.getByTestId('courier-primary-submit'));

    expect(await screen.findByText(/không hợp lệ hoặc đã hết hạn/i)).toBeOnTheScreen();

    expect(screen.getByTestId('courier-email-input').props.value).toBe('customer@argopost.local');
    expect(screen.getByTestId('courier-password-input').props.value).toBe('');
    expect(peek()).toBeNull();
  });

  test('revoking grant/session while app is open forces logout and clears private context', async () => {
    const getMe = jest
      .fn()
      .mockResolvedValueOnce({
        accountId: VALID_SESSION.accountId,
        displayName: 'Nguyễn Văn Courier',
        securityVersion: 1,
      })
      .mockRejectedValueOnce(
        new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' }),
      );
    const api = createMockApi({ getMe });
    const { store, peek } = createMemoryTokenStore();

    const screen = await render(<App api={api} tokenStore={store} />);
    const emailInput = await screen.findByTestId('courier-email-input');

    await fireEvent.changeText(emailInput, 'courier@argopost.local');
    await fireEvent.changeText(
      screen.getByTestId('courier-password-input'),
      'valid-password-15+',
    );
    await fireEvent.press(screen.getByTestId('courier-primary-submit'));

    const refreshBtn = await screen.findByTestId('home-refresh-button');
    await fireEvent.press(refreshBtn);

    await screen.findByTestId('courier-email-input');
    expect(screen.getByText(/Quyền truy cập đã bị thu hồi/i)).toBeOnTheScreen();
    expect(peek()).toBeNull();
  });

  test('pickup remains accessible by name after a site change and only reads the new scope once', async () => {
    const previous = AppState.currentState;
    AppState.currentState = 'active';
    try {
      const read = jest.fn(async () => ({ items: [], nextAfter: null }));
      const api = createMockApi({ getCourierPickupAssignments: read });
      const { store } = createMemoryTokenStore(VALID_SESSION.refreshToken);
      const site = { ...(await api.getSites('test')).items[0], permissions: ['PICKUP_TASK_READ'] };
      jest.mocked(api.getSites).mockResolvedValueOnce({ items: [site, {
        ...site, id: '33333333-3333-4333-8333-333333333333', name: 'Trạm Quận 3', code: 'STA-HCM-03',
      }] }).mockResolvedValue({ items: [site] });
      const screen = await render(<App api={api} tokenStore={store} pickupEnabled />);
      await screen.findByText('0 nhiệm vụ · 0 kiện');
      expect(read).toHaveBeenCalledTimes(1);
      await fireEvent.press(screen.getByTestId('home-refresh-button'));
      await screen.findByText('Trạm Quận 1');
      await screen.findByText('0 nhiệm vụ · 0 kiện');
      expect(read).toHaveBeenCalledTimes(2);
      await fireEvent.press(screen.getByRole('button', { name: 'Lấy hàng' }));
      expect(await screen.findByText('Bạn chưa có nhiệm vụ lấy hàng đang mở.')).toBeOnTheScreen();
      expect(api.getCourierDeliveryAssignments).not.toHaveBeenCalled();
    } finally { AppState.currentState = previous; }
  });

  test('a site change under the Android notification shade waits for explicit refresh', async () => {
    const previous = AppState.currentState;
    AppState.currentState = 'active';
    const existingMock = jest.isMockFunction(AppState.addEventListener);
    const listeners = jest.spyOn(AppState, 'addEventListener');
    const start = listeners.mock.calls.length;
    function emit(event: 'blur' | 'focus') {
      for (const [name, callback] of listeners.mock.calls.slice(start)) if (name === event) callback('active');
    }
    try {
      const read = jest.fn(async () => ({ items: [], nextAfter: null }));
      const api = createMockApi({ getCourierPickupAssignments: read });
      const { store } = createMemoryTokenStore(VALID_SESSION.refreshToken);
      const site = { ...(await api.getSites('test')).items[0], permissions: ['PICKUP_TASK_READ'] };
      const next = { items: [{ ...site, version: 2, name: 'Trạm mới' }] };
      jest.mocked(api.getSites).mockResolvedValueOnce({ items: [site] })
        .mockImplementationOnce(async () => { emit('blur'); return next; })
        .mockResolvedValue(next);
      const screen = await render(<App api={api} tokenStore={store} pickupEnabled />);
      await screen.findByText('0 nhiệm vụ · 0 kiện');
      await fireEvent.press(screen.getByTestId('home-refresh-button'));
      await screen.findByText('Trạm mới');
      await act(async () => emit('focus'));
      expect(read).toHaveBeenCalledTimes(1);
      expect(screen.queryByText('0 nhiệm vụ · 0 kiện')).toBeNull();
      await fireEvent.press(screen.getByTestId('home-refresh-button'));
      await screen.findByText('0 nhiệm vụ · 0 kiện');
      expect(read).toHaveBeenCalledTimes(2);
    } finally {
      if (!existingMock) listeners.mockRestore();
      AppState.currentState = previous;
    }
  });

  test('losing the last site removes shift actions instead of restoring legacy delivery access', async () => {
    const previous = AppState.currentState;
    AppState.currentState = 'active';
    try {
      const api = createMockApi();
      const { store } = createMemoryTokenStore(VALID_SESSION.refreshToken);
      const site = (await api.getSites('test')).items[0];
      jest.mocked(api.getSites).mockResolvedValueOnce({ items: [{ ...site, permissions: ['LINEHAUL_TRIP_READ'] }] })
        .mockResolvedValue({ items: [] });
      const screen = await render(<App api={api} tokenStore={store} />);
      expect(await screen.findByTestId('tab-handover')).toBeOnTheScreen();
      expect(screen.queryByTestId('tab-tasks')).toBeNull();
      await fireEvent.press(screen.getByTestId('home-refresh-button'));
      expect(await screen.findByText(/Chưa có tác vụ khả dụng/)).toBeOnTheScreen();
      for (const tab of ['tasks', 'scan', 'handover', 'transport', 'fund']) {
        expect(screen.queryByTestId('tab-' + tab)).toBeNull();
      }
      expect(api.getCourierDeliveryAssignments).not.toHaveBeenCalled();
    } finally { AppState.currentState = previous; }
  });

  test('a revoked Courier loses the private Profile before the device finishes clearing credentials', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const screen = await render(<App api={api} tokenStore={store} />);
    await fireEvent.press(await screen.findByTestId('tab-profile'));
    expect(screen.getByText(VALID_SESSION.accountId)).toBeOnTheScreen();

    let release!: () => void;
    const pending = new Promise<void>(resolve => { release = resolve; });
    const clear = store.clearRefreshToken;
    const clearing = jest.spyOn(store, 'clearRefreshToken').mockImplementationOnce(async () => {
      await pending;
      await clear();
    });
    // The denial must also take effect before the other context read completes.
    jest.mocked(api.getSites).mockImplementationOnce(async () => {
      await pending;
      return { items: [] };
    });
    jest.mocked(api.getMe).mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' }));
    await fireEvent.press(screen.getByTestId('profile-refresh-button'));
    try {
      expect(clearing).toHaveBeenCalledTimes(1);
      expect(peek()).not.toBeNull();
      expect(screen.queryByText(VALID_SESSION.accountId)).toBeNull();
      expect(screen.queryByText('Nguyễn Văn Courier')).toBeNull();
      expect(screen.queryByTestId('tab-profile')).toBeNull();
      expect(screen.queryByTestId('courier-primary-submit')).toBeNull();
      expect(screen.getByText('Đang đăng xuất…')).toBeOnTheScreen();
    } finally {
      await act(async () => { release(); await pending; });
    }
    expect(await screen.findByTestId('courier-email-input')).toBeOnTheScreen();
    expect(screen.getByText(/quyền truy cập đã bị thu hồi/i)).toBeOnTheScreen();
    expect(peek()).toBeNull();
  });

  test('a 401 followed by an unreadable device credential cannot leave the Courier shell authenticated', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    const previous = manager.captureCurrentSession(VALID_SESSION.accountId);
    jest.spyOn(store, 'getRefreshToken').mockRejectedValueOnce(new Error('private storage detail'));
    const protectedRead = jest.fn().mockRejectedValue(new CourierApiError({ status: 401, code: 'SESSION_INVALID' }));
    await expect(manager.runAuthenticated(protectedRead)).rejects.toBeDefined();
    expect(manager.getSnapshot()).toMatchObject({
      status: 'UNAUTHENTICATED', accountId: null, subject: null, sites: [],
      notice: expect.stringMatching(/không thể đọc phiên/i),
    });
    expect(manager.getSnapshot().notice).not.toMatch(/private storage detail|hết hạn|thu hồi/i);
    expect(manager.getAccessToken()).toBeNull();
    expect(previous).toThrow();
    expect(peek()).toBeNull();
    await expect(manager.runAuthenticated(protectedRead)).rejects.toMatchObject({ code: 'SESSION_INVALID' });
    expect(protectedRead).toHaveBeenCalledTimes(1);
    expect(api.refresh).not.toHaveBeenCalled();
  });


  test('a failed secure read at startup explains the device issue without claiming expiry or local deletion', async () => {
    const api = createMockApi();
    const { store } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    jest.spyOn(store, 'getRefreshToken').mockRejectedValueOnce(new Error('private read detail'));
    jest.spyOn(store, 'clearRefreshToken').mockRejectedValueOnce(new Error('private erase detail'));
    const screen = await render(<App api={api} tokenStore={store} />);

    await screen.findByTestId('courier-email-input');
    expect(screen.getByText(/không thể đọc phiên/i)).toBeOnTheScreen();
    expect(screen.getByText(/không thể xóa thông tin đăng nhập/i)).toBeOnTheScreen();
    expect(screen.queryByText(/private read|private erase|hết hạn|thu hồi/i)).toBeNull();
    expect(screen.queryByTestId('tab-profile')).toBeNull();
    expect(api.refresh).not.toHaveBeenCalled();
  });

  test('logout cuts off private data and new work even while SecureStore is still reading', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    const prior = manager.captureCurrentSession(VALID_SESSION.accountId);
    let release!: () => void;
    const gate = new Promise<void>(resolve => { release = resolve; });
    store.getRefreshToken = async () => { await gate; return peek(); };
    const sent = jest.fn(async () => 'private');
    const observe = jest.fn();
    manager.subscribe(observe);
    const logout = manager.logout();
    const snapshot = manager.getSnapshot();
    const token = manager.getAccessToken();
    const firstUpdate = observe.mock.calls[0]?.[0];
    const work = manager.runAuthenticated(sent).catch(error => error.code);
    release();
    await logout;
    expect(snapshot).toMatchObject({ subject: null, sites: [], accountId: null });
    expect(snapshot.status).not.toBe('AUTHENTICATED');
    expect(firstUpdate).toEqual(snapshot);
    expect(token).toBeNull();
    expect(prior).toThrow();
    expect(await work).toBe('SESSION_INVALID');
    expect(sent).not.toHaveBeenCalled();
    expect(peek()).toBeNull();
  });

  test('a slow logout unmounts Profile and removes the local credential before the server replies', async () => {
    let release!: () => void;
    const pending = new Promise<void>(resolve => { release = resolve; });
    const api = createMockApi({ logout: jest.fn(() => pending) });
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const screen = await render(<App api={api} tokenStore={store} />);
    await fireEvent.press(await screen.findByTestId('tab-profile'));
    await fireEvent.press(await screen.findByTestId('profile-logout-button'));
    const privateName = screen.queryByText('Nguyễn Văn Courier');
    const taskTab = screen.queryByTestId('tab-profile');
    const login = screen.queryByTestId('courier-email-input');
    const credentialRetained = peek() !== null;
    await act(async () => { release(); await pending; });
    expect(privateName).toBeNull();
    expect(taskTab).toBeNull();
    expect(login).not.toBeNull();
    expect(credentialRetained).toBe(false);
    expect(api.logout).toHaveBeenCalledTimes(1);
    expect(screen.queryByText(/chờ máy chủ xác nhận/i)).toBeNull();
  });

  test('repeated logout coalesces and late server denial cannot disturb a new sign-in', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    let release!: () => void;
    const gate = new Promise<void>(resolve => { release = resolve; });
    let entered!: () => void;
    const started = new Promise<void>(resolve => { entered = resolve; });
    jest.mocked(api.logout).mockImplementation(async () => {
      entered();
      await gate;
      throw new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' });
    });
    const first = manager.logout();
    const repeated = manager.logout();
    const results = Promise.allSettled([first, repeated]);
    await started;
    const cleared = peek() === null;
    const newSession = { ...VALID_SESSION, refreshToken: 'new-login', accessToken: 'new-access' };
    jest.mocked(api.login).mockResolvedValueOnce(newSession);
    await manager.login('courier@example.invalid', 'synthetic-password');
    release();
    expect(await results).toEqual(Array(2).fill({ status: 'fulfilled', value: { serverRevoked: false } }));
    expect(api.logout).toHaveBeenCalledTimes(1);
    expect(cleared).toBe(true);
    expect(peek()).toBe(newSession.refreshToken);
    expect(manager.getSnapshot()).toMatchObject({ status: 'AUTHENTICATED', notice: null });
  });

  test.each([true, false])('does not claim successful device cleanup when deletion fails (server revoked %s)', async revoked => {
    const api = createMockApi();
    if (!revoked) jest.mocked(api.logout).mockRejectedValueOnce(new Error('offline'));
    const { store } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    store.clearRefreshToken = jest.fn(async () => { throw new Error('private failure'); });
    expect(await manager.logout()).toEqual({ serverRevoked: revoked });
    expect(manager.getAccessToken()).toBeNull();
    const snapshot = manager.getSnapshot();
    expect(snapshot).toMatchObject({ status: 'UNAUTHENTICATED', subject: null, sites: [] });
    expect(snapshot.notice).toMatch(/không thể xóa.*thiết bị/i);
    expect(snapshot.notice).not.toContain('private failure');
    expect(snapshot.notice?.includes('chưa xác nhận')).toBe(!revoked);
  });

  test('unconfirmed server logout clears local credentials and shows warning notice', async () => {
    const api = createMockApi({
      logout: jest.fn(async () => {
        throw new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' });
      }),
    });
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);

    const screen = await render(<App api={api} tokenStore={store} />);
    const profileTab = await screen.findByTestId('tab-profile');

    await fireEvent.press(profileTab);
    const logoutBtn = await screen.findByTestId('profile-logout-button');

    await fireEvent.press(logoutBtn);
    await screen.findByTestId('courier-email-input');
    expect(screen.getByText(/chưa nhận được xác nhận thu hồi từ máy chủ/i)).toBeOnTheScreen();
    expect(peek()).toBeNull();
  });

  test('Profile refresh reads current account and Sites through the existing authenticated session', async () => {
    const api = createMockApi();
    const { store } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const screen = await render(<App api={api} tokenStore={store} />);
    await fireEvent.press(await screen.findByTestId('tab-profile'));
    jest.mocked(api.getMe).mockResolvedValueOnce({
      accountId: VALID_SESSION.accountId, displayName: 'Tên hiện hành', securityVersion: 2,
    });

    await fireEvent.press(screen.getByTestId('profile-refresh-button'));

    expect(await screen.findByText('Tên hiện hành')).toBeOnTheScreen();
    expect(screen.getByText('v2')).toBeOnTheScreen();
    expect(api.getMe).toHaveBeenCalledTimes(2);
    expect(api.getSites).toHaveBeenCalledTimes(2);
    expect(api.getMe).toHaveBeenLastCalledWith('jwt-access-token-2');
    expect(api.login).not.toHaveBeenCalled();
  });

  test('Profile refresh unavailable error keeps the verified account and allows retry', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const screen = await render(<App api={api} tokenStore={store} />);
    await fireEvent.press(await screen.findByTestId('tab-profile'));
    jest.mocked(api.getMe).mockRejectedValueOnce(
      new CourierApiError({ status: 503, code: 'SERVICE_UNAVAILABLE' }),
    );
    await fireEvent.press(screen.getByTestId('profile-refresh-button'));

    expect(await screen.findByRole('alert')).toBeOnTheScreen();
    expect(screen.getByText('Nguyễn Văn Courier')).toBeOnTheScreen();
    expect(peek()).not.toBeNull();
    await fireEvent.press(screen.getByTestId('profile-refresh-button'));
    expect(screen.queryByRole('alert')).toBeNull();
    expect(api.getMe).toHaveBeenCalledTimes(3);
  });

  test.each([401, 403])('Profile next request after %s clears protected account and stored credentials', async (status) => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const screen = await render(<App api={api} tokenStore={store} />);
    await fireEvent.press(await screen.findByTestId('tab-profile'));
    jest.mocked(api.getMe).mockRejectedValueOnce(
      new CourierApiError({ status, code: status === 401 ? 'SESSION_INVALID' : 'AUTHORITY_REQUIRED' }),
    );
    jest.mocked(api.refresh).mockRejectedValueOnce(
      new CourierApiError({ status: 401, code: 'SESSION_INVALID' }),
    );
    await fireEvent.press(screen.getByTestId('profile-refresh-button'));

    expect(await screen.findByTestId('courier-email-input')).toBeOnTheScreen();
    expect(screen.queryByText('Nguyễn Văn Courier')).toBeNull();
    expect(screen.queryByText(VALID_SESSION.accountId)).toBeNull();
    expect(screen.queryByTestId('tab-profile')).toBeNull();
    expect(peek()).toBeNull();
    expect(api.refresh).toHaveBeenCalledTimes(status === 401 ? 2 : 1);
  });

  test('a late 401 retries with the token already refreshed by another request', async () => {
    const api = createMockApi();
    const { store } = createMemoryTokenStore();
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    await manager.login('courier@example.invalid', 'synthetic-password');
    const supersededToken = VALID_SESSION.accessToken;
    let releaseLateResponse!: () => void;
    const lateResponse = new Promise<void>(resolve => { releaseLateResponse = resolve; });
    const unauthorized = () => new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    const delayedRequest = jest.fn(async (token: string) => {
      if (token !== supersededToken) return token;
      await lateResponse;
      throw unauthorized();
    });
    const delayedResult = manager.runAuthenticated(delayedRequest);
    const refreshedToken = await manager.runAuthenticated(async token => {
      if (token === supersededToken) throw unauthorized();
      return token;
    });
    releaseLateResponse();

    await expect(delayedResult).resolves.toBe(refreshedToken);
    expect(delayedRequest.mock.calls).toEqual([[supersededToken], [refreshedToken]]);
    expect(api.refresh).toHaveBeenCalledTimes(1);
  });

  test('refresh is single-flight and storage write failure clears local credentials', async () => {
    const api = createMockApi();
    const { store } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });

    const [first, second] = await Promise.all([manager.refresh(), manager.refresh()]);
    expect(api.refresh).toHaveBeenCalledTimes(1);
    expect(first.accessToken).toBe('jwt-access-token-2');
    expect(second.accessToken).toBe('jwt-access-token-2');

    const failingStore: CourierRefreshTokenStore = {
      getRefreshToken: async () => VALID_SESSION.refreshToken,
      setRefreshToken: async () => {
        throw new Error('KEYCHAIN_ERROR');
      },
      clearRefreshToken: jest.fn(async () => {}),
    };
    const failingManager = new CourierAuthSessionManager({ api, tokenStore: failingStore });
    await expect(failingManager.refresh()).rejects.toThrow('SECURE_STORAGE_WRITE_FAILED');
    expect(failingStore.clearRefreshToken).toHaveBeenCalled();
    expect(failingManager.getAccessToken()).toBeNull();
    expect(failingManager.getSnapshot().status).toBe('UNAUTHENTICATED');
  });

  test('overlapping refreshes share the read even when a second store read would arrive late', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    let finishLateRead!: (token: string | null) => void;
    const lateRead = new Promise<string | null>(resolve => { finishLateRead = resolve; });
    const read = jest.spyOn(store, 'getRefreshToken')
      .mockResolvedValueOnce(VALID_SESSION.refreshToken)
      .mockReturnValueOnce(lateRead);
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });

    const first = manager.refresh();
    const second = manager.refresh();
    const renewed = await first;
    finishLateRead(peek());

    await expect(second).resolves.toEqual(renewed);
    expect({ reads: read.mock.calls.length, rotations: jest.mocked(api.refresh).mock.calls.length })
      .toEqual({ reads: 1, rotations: 1 });
  });

  test('logout during a shared refresh rejects both waiters and keeps credentials cleared', async () => {
    const api = createMockApi();
    const { store, peek } = createMemoryTokenStore(VALID_SESSION.refreshToken);
    const manager = new CourierAuthSessionManager({ api, tokenStore: store });
    let markRefreshStarted!: () => void;
    const started = new Promise<void>(resolve => { markRefreshStarted = resolve; });
    let finishRefresh!: (session: typeof VALID_SESSION) => void;
    const delayed = new Promise<typeof VALID_SESSION>(resolve => { finishRefresh = resolve; });
    jest.mocked(api.refresh).mockImplementationOnce(() => {
      markRefreshStarted();
      return delayed;
    });

    const first = manager.refresh();
    const second = manager.refresh();
    const outcomes = Promise.allSettled([first, second]);
    await started;
    await manager.logout();
    finishRefresh(VALID_SESSION);

    for (const outcome of await outcomes) {
      expect(outcome.status).toBe('rejected');
      if (outcome.status === 'rejected') expect(outcome.reason).toMatchObject({ code: 'SESSION_CHANGED' });
    }
    expect(api.refresh).toHaveBeenCalledTimes(1);
    expect(api.logout).toHaveBeenCalledTimes(1);
    expect(manager.getAccessToken()).toBeNull();
    expect(manager.getSnapshot().status).toBe('UNAUTHENTICATED');
    expect(peek()).toBeNull();
  });

  test('API client sends native JSON without Cookie/Origin and attaches Bearer only on protected GETs', async () => {
    const fetchMock = jest.fn(async () =>
      new Response(JSON.stringify(VALID_SESSION), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
    const client = createCourierNativeApiClient({
      baseUrl: 'https://localhost:5443/',
      fetchImpl: fetchMock as unknown as typeof globalThis.fetch,
    });

    await client.login({ email: 'courier@argopost.local', password: 'valid-password-15+' });
    const [loginUrl, loginInit] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(loginUrl).toBe('https://localhost:5443/api/v1/courier-auth/login');
    expect(loginInit.credentials).toBe('omit');
    expect((loginInit.headers as Record<string, string>).Authorization).toBeUndefined();
    expect((loginInit.headers as Record<string, string>).Cookie).toBeUndefined();
    expect((loginInit.headers as Record<string, string>).Origin).toBeUndefined();

    fetchMock.mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          accountId: VALID_SESSION.accountId,
          displayName: 'Courier A',
          securityVersion: 1,
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      ),
    );
    await client.getMe('access-jwt');
    const [meUrl, meInit] = fetchMock.mock.calls[1] as unknown as [string, RequestInit];
    expect(meUrl).toBe('https://localhost:5443/api/v1/courier-auth/me');
    expect(meInit.credentials).toBe('omit');
    expect((meInit.headers as Record<string, string>).Authorization).toBe('Bearer access-jwt');
  });
});
