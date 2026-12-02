import type {
  CourierNativeApiClient,
  CourierSite,
  CourierSubject,
  NativeSession,
} from '../../platform/api/courierNativeApi';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import type { CourierRefreshTokenStore } from '../../platform/secure-storage/courierTokenStorage';

export interface CourierAuthSnapshot {
  status: 'RESTORING' | 'UNAUTHENTICATED' | 'AUTHENTICATED';
  accountId: string | null;
  subject: CourierSubject | null;
  sites: CourierSite[];
  notice: string | null;
}

export interface LogoutOutcome {
  serverRevoked: boolean;
}

function isAuthInvalidationError(error: unknown): boolean {
  if (!(error instanceof CourierApiError)) {
    return false;
  }
  return (
    error.status === 401 ||
    error.code === 'SESSION_INVALID' ||
    error.code === 'TOKEN_INVALID_OR_EXPIRED' ||
    error.code === 'AUTHORITY_REQUIRED'
  );
}

/**
 * Manages Courier native session state.
 * Access tokens remain strictly in memory; only the opaque refresh token
 * is persisted via CourierRefreshTokenStore (OS Keychain/Keystore).
 */
export class CourierAuthSessionManager {
  private readonly api: CourierNativeApiClient;
  private readonly tokenStore: CourierRefreshTokenStore;
  private readonly listeners = new Set<(snapshot: CourierAuthSnapshot) => void>();

  // Access token is kept strictly in memory and never persisted.
  private accessToken: string | null = null;
  private accountId: string | null = null;
  private subject: CourierSubject | null = null;
  private sites: CourierSite[] = [];
  private status: CourierAuthSnapshot['status'] = 'UNAUTHENTICATED';
  private notice: string | null = null;

  private refreshInFlight: Promise<NativeSession> | null = null;

  constructor(params: {
    api: CourierNativeApiClient;
    tokenStore: CourierRefreshTokenStore;
  }) {
    this.api = params.api;
    this.tokenStore = params.tokenStore;
  }

  getSnapshot(): CourierAuthSnapshot {
    return {
      status: this.status,
      accountId: this.accountId,
      subject: this.subject,
      sites: [...this.sites],
      notice: this.notice,
    };
  }

  getAccessToken(): string | null {
    return this.accessToken;
  }

  subscribe(listener: (snapshot: CourierAuthSnapshot) => void): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  private emit(): void {
    const snapshot = this.getSnapshot();
    for (const listener of this.listeners) {
      listener(snapshot);
    }
  }

  private async clearLocalCredentials(notice: string | null = null): Promise<void> {
    this.accessToken = null;
    this.accountId = null;
    this.subject = null;
    this.sites = [];
    this.status = 'UNAUTHENTICATED';
    this.notice = notice;
    try {
      await this.tokenStore.clearRefreshToken();
    } catch {
      // Fail closed: memory credentials are already cleared.
    }
    this.emit();
  }

  private async applySession(session: NativeSession): Promise<void> {
    try {
      await this.tokenStore.setRefreshToken(session.refreshToken);
    } catch {
      await this.clearLocalCredentials(
        'Không thể lưu phiên an toàn trên thiết bị. Vui lòng đăng nhập lại.',
      );
      throw new Error('SECURE_STORAGE_WRITE_FAILED');
    }
    this.accessToken = session.accessToken;
    this.accountId = session.accountId;
    this.status = 'AUTHENTICATED';
    this.notice = null;
  }

  async restoreSession(): Promise<boolean> {
    this.status = 'RESTORING';
    this.notice = null;
    this.emit();

    let storedRefreshToken: string | null = null;
    try {
      storedRefreshToken = await this.tokenStore.getRefreshToken();
    } catch {
      await this.clearLocalCredentials();
      return false;
    }

    if (!storedRefreshToken) {
      await this.clearLocalCredentials();
      return false;
    }

    try {
      await this.refreshSingleFlight(storedRefreshToken);
      await this.loadContextWithCurrentAccess();
      this.emit();
      return true;
    } catch {
      await this.clearLocalCredentials('Phiên đăng nhập đã hết hạn hoặc bị thu hồi. Vui lòng đăng nhập lại.');
      return false;
    }
  }

  async login(email: string, password: string): Promise<void> {
    const session = await this.api.login({ email, password });
    await this.applySession(session);
    try {
      await this.loadContextWithCurrentAccess();
      this.emit();
    } catch (error) {
      if (isAuthInvalidationError(error)) {
        await this.clearLocalCredentials('Phiên vừa tạo không còn hợp lệ. Vui lòng đăng nhập lại.');
      }
      throw error;
    }
  }

  async refresh(): Promise<NativeSession> {
    const storedRefreshToken = await this.tokenStore.getRefreshToken();
    if (!storedRefreshToken) {
      await this.clearLocalCredentials('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    }
    try {
      return await this.refreshSingleFlight(storedRefreshToken);
    } catch (error) {
      await this.clearLocalCredentials('Phiên đăng nhập đã hết hạn hoặc bị thu hồi. Vui lòng đăng nhập lại.');
      throw error;
    }
  }

  private async refreshSingleFlight(refreshToken: string): Promise<NativeSession> {
    if (this.refreshInFlight) {
      return this.refreshInFlight;
    }

    const promise = (async () => {
      const nextSession = await this.api.refresh({ refreshToken });
      await this.applySession(nextSession);
      return nextSession;
    })();

    this.refreshInFlight = promise;
    try {
      return await promise;
    } finally {
      this.refreshInFlight = null;
    }
  }

  async reloadContext(): Promise<void> {
    await this.runAuthenticated(async (token) => {
      const [subject, sitesResponse] = await Promise.all([
        this.api.getMe(token),
        this.api.getSites(token),
      ]);
      this.subject = subject;
      this.sites = sitesResponse.items;
    });
    this.emit();
  }

  private async loadContextWithCurrentAccess(): Promise<void> {
    if (!this.accessToken) {
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    }
    const [subject, sitesResponse] = await Promise.all([
      this.api.getMe(this.accessToken),
      this.api.getSites(this.accessToken),
    ]);
    this.subject = subject;
    this.sites = sitesResponse.items;
  }

  async runAuthenticated<T>(operation: (accessToken: string) => Promise<T>): Promise<T> {
    if (!this.accessToken) {
      await this.clearLocalCredentials('Phiên đăng nhập không tồn tại. Vui lòng đăng nhập lại.');
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    }

    try {
      return await operation(this.accessToken);
    } catch (error) {
      if (!isAuthInvalidationError(error)) {
        throw error;
      }

      // On 401/revocation, attempt single-flight refresh once if 401; 403 authority loss invalidates immediately.
      if (error instanceof CourierApiError && error.status === 403) {
        await this.clearLocalCredentials('Quyền truy cập đã bị thu hồi. Vui lòng đăng nhập lại.');
        throw error;
      }

      try {
        const refreshed = await this.refresh();
        return await operation(refreshed.accessToken);
      } catch (refreshOrRetryError) {
        if (isAuthInvalidationError(refreshOrRetryError)) {
          await this.clearLocalCredentials('Phiên đăng nhập đã hết hạn hoặc bị thu hồi. Vui lòng đăng nhập lại.');
        }
        throw refreshOrRetryError;
      }
    }
  }

  async logout(): Promise<LogoutOutcome> {
    let refreshToken: string | null = null;
    try {
      refreshToken = await this.tokenStore.getRefreshToken();
    } catch {
      refreshToken = null;
    }

    let serverRevoked = false;
    if (refreshToken) {
      try {
        await this.api.logout({ refreshToken });
        serverRevoked = true;
      } catch {
        serverRevoked = false;
      }
    }

    await this.clearLocalCredentials(
      serverRevoked
        ? null
        : 'Đã xóa thông tin đăng nhập trên thiết bị, nhưng chưa nhận được xác nhận thu hồi từ máy chủ.',
    );

    return { serverRevoked };
  }
}
