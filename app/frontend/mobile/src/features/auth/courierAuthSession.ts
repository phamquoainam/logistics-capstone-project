import type {
  CourierNativeApiClient,
  CourierSite,
  CourierSubject,
  NativeSession,
} from '../../platform/api/courierNativeApi';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import type { CourierRefreshTokenStore } from '../../platform/secure-storage/courierTokenStorage';

export interface CourierAuthSnapshot {
  status: 'RESTORING' | 'SIGNING_OUT' | 'UNAUTHENTICATED' | 'AUTHENTICATED';
  accountId: string | null;
  subject: CourierSubject | null;
  sites: CourierSite[];
  notice: string | null;
}

export function courierScopeKey({ subject, sites }: Pick<CourierAuthSnapshot, 'subject' | 'sites'>) {
  return JSON.stringify([subject?.accountId, subject?.securityVersion,
    sites.map(site => [site.id, site.type, site.version, site.permissions]).sort()]);
}

class SecureStorageWriteFailure extends Error { constructor(){super('SECURE_STORAGE_WRITE_FAILED');} }

class SecureStorageReadFailure extends Error {
  constructor() {
    super('SECURE_STORAGE_READ_FAILED');
  }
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

// Profile and Sites are read in parallel. A transient failure must not win
// the race against an authority denial on the other request.
async function readContextPart<T>(read: () => Promise<T>) {
  try {
    return { ok: true as const, value: await read() };
  } catch (error) {
    if (isAuthInvalidationError(error)) throw error;
    return { ok: false as const, error };
  }
}

const localCleanupWarning = 'Không thể xóa thông tin đăng nhập trên thiết bị.';

function sessionFailureNotice(error: unknown): string {
  if (error instanceof SecureStorageReadFailure) {
    return 'Không thể đọc phiên đã lưu trên thiết bị. Vui lòng đăng nhập lại.';
  }
  if (error instanceof CourierApiError) {
    if (error.status === 403) {
      return 'Tài khoản không có quyền truy cập ứng dụng Courier. Vui lòng đăng nhập lại.';
    }
    if (error.status === 401) {
      return 'Phiên đăng nhập đã hết hạn hoặc bị thu hồi. Vui lòng đăng nhập lại.';
    }
    if (error.status === 503) {
      return 'Hệ thống tạm thời gián đoạn. Vui lòng đăng nhập lại sau.';
    }
  }
  return 'Không thể xác minh phiên đăng nhập. Vui lòng kiểm tra kết nối và đăng nhập lại.';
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
  private credentialRevision = Symbol();
  private accountId: string | null = null;
  private subject: CourierSubject | null = null;
  private sites: CourierSite[] = [];
  private status: CourierAuthSnapshot['status'] = 'UNAUTHENTICATED';
  private notice: string | null = null;

  private epoch = 0;
  private disposed = false;
  private readonly origin?: string;
  private assertCurrent(epoch: number): void {
    if (this.disposed || epoch !== this.epoch || this.api.origin !== this.origin
      || this.origin !== undefined && this.tokenStore.origin !== this.origin)
      throw new CourierApiError({status:401,code:'SESSION_CHANGED'});
  }
  dispose(): void {
    this.disposed=true;this.epoch++;this.accessToken=null;this.accountId=null;
    this.subject=null;this.sites=[];this.status='UNAUTHENTICATED';this.listeners.clear();
  }
  private logoutInFlight: { epoch: number; result: Promise<LogoutOutcome> } | null = null;
  private refreshEpoch = -1;
  private refreshInFlight: Promise<NativeSession | null> | null = null;

  constructor(params: {
    api: CourierNativeApiClient;
    tokenStore: CourierRefreshTokenStore;
  }) {
    this.api = params.api;
    this.origin = params.api.origin;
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

  // Readers can reject a stale page without retaining or exposing the credential.
  getCredentialRevision(): symbol {
    return this.credentialRevision;
  }

  captureCurrentSession(accountId: string): () => void {
    const epoch = this.epoch;
    const requireCurrent = () => {
      this.assertCurrent(epoch);
      if (this.status !== 'AUTHENTICATED' || this.accountId !== accountId) {
        throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
      }
    };
    requireCurrent();
    return requireCurrent;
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

  private clearMemory(status: 'UNAUTHENTICATED' | 'SIGNING_OUT', notice: string | null): void {
    this.accessToken = null;
    this.accountId = null;
    this.subject = null;
    this.sites = [];
    this.status = status;
    this.notice = notice;
  }

  private requireLocalLogoutComplete(): void {
    if (this.status === 'SIGNING_OUT') {
      throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
    }
  }

  private async clearLocalCredentials(notice: string | null = null, epoch = this.epoch): Promise<void> {
    if (this.disposed || epoch !== this.epoch) return;
    const clearingEpoch = ++this.epoch;
    const hideShell = this.status === 'AUTHENTICATED';
    // Unmount private screens before the first device I/O. Keep sign-in
    // unavailable until the previous credential can no longer be deleted late.
    this.clearMemory(hideShell ? 'SIGNING_OUT' : 'UNAUTHENTICATED', null);
    if (hideShell) this.emit();
    try {
      this.assertCurrent(clearingEpoch);
      await this.tokenStore.clearRefreshToken();
    } catch {
      notice = notice ? notice + ' ' + localCleanupWarning : localCleanupWarning;
    }
    if (this.disposed || clearingEpoch !== this.epoch) return;
    this.status = 'UNAUTHENTICATED';
    this.notice = notice;
    this.emit();
  }

  private async applySession(session: NativeSession, epoch: number): Promise<void> {
    this.assertCurrent(epoch);
    if (typeof session?.accountId !== 'string' || !session.accountId.trim()) {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    try {
      await this.tokenStore.setRefreshToken(session.refreshToken);
      this.assertCurrent(epoch);
    } catch {
      this.assertCurrent(epoch);
      await this.clearLocalCredentials(
        'Không thể lưu phiên an toàn trên thiết bị. Vui lòng đăng nhập lại.',epoch);
      throw new SecureStorageWriteFailure();
    }
    this.accessToken = session.accessToken;
    this.credentialRevision = Symbol();
    this.accountId = session.accountId;
    this.notice = null;
  }

  async restoreSession(): Promise<boolean> {
    this.requireLocalLogoutComplete();
    const epoch=++this.epoch;this.assertCurrent(epoch);
    this.status = 'RESTORING';
    this.notice = null;
    this.emit();

    try {
      const restored = await this.refreshSingleFlight(epoch);
      this.assertCurrent(epoch);
      if (!restored) {
        await this.clearLocalCredentials(null, epoch);
        return false;
      }
      const context = await this.readContext(restored.accessToken, restored.accountId, epoch);
      this.assertCurrent(epoch);
      this.publishContext(context);
      return true;
    } catch (error) {
      await this.clearLocalCredentials(sessionFailureNotice(error), epoch);
      return false;
    }
  }

  async login(email: string, password: string): Promise<void> {
    this.requireLocalLogoutComplete();
    const epoch=++this.epoch;this.assertCurrent(epoch);
    const session = await this.api.login({ email, password });
    this.assertCurrent(epoch);
    // Do not persist a new login until both owning reads have succeeded.
    const context = await this.readContext(session.accessToken, session.accountId, epoch);
    this.assertCurrent(epoch);
    await this.applySession(session, epoch);
    this.assertCurrent(epoch);
    this.publishContext(context);
  }

  async refresh(): Promise<NativeSession> {
    this.requireLocalLogoutComplete();
    const epoch = this.epoch;
    this.assertCurrent(epoch);

    let session: NativeSession | null;
    try {
      session = await this.refreshSingleFlight(epoch);
    } catch (error) {
      if (error instanceof SecureStorageWriteFailure) throw error;
      this.assertCurrent(epoch);
      await this.clearLocalCredentials(sessionFailureNotice(error), epoch);
      throw error;
    }
    this.assertCurrent(epoch);
    if (!session) {
      await this.clearLocalCredentials('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.', epoch);
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    }
    return session;
  }

  private async refreshSingleFlight(epoch: number): Promise<NativeSession | null> {
    this.assertCurrent(epoch);
    if (this.refreshInFlight && this.refreshEpoch === epoch) {
      return this.refreshInFlight;
    }

    // Publish the shared attempt before any caller starts reading SecureStore.
    const promise = Promise.resolve().then(async () => {
      this.assertCurrent(epoch);
      let refreshToken: string | null;
      try {
        refreshToken = await this.tokenStore.getRefreshToken();
      } catch {
        throw new SecureStorageReadFailure();
      }
      this.assertCurrent(epoch);
      if (!refreshToken) return null;

      const nextSession = await this.api.refresh({ refreshToken });
      this.assertCurrent(epoch);
      // A refresh may rotate credentials, never the principal of a pending operation.
      if (this.accountId !== null && nextSession?.accountId !== this.accountId) {
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      }
      await this.applySession(nextSession, epoch);
      this.assertCurrent(epoch);
      if (this.status === 'AUTHENTICATED') this.emit();
      return nextSession;
    });

    this.refreshEpoch = epoch;
    this.refreshInFlight = promise;
    try {
      return await promise;
    } finally {
      if (this.refreshInFlight === promise) this.refreshInFlight = null;
    }
  }

  async reloadContext(): Promise<void> {
    const epoch = this.epoch;
    const accountId = this.accountId;
    const context = await this.runAuthenticated(token => this.readContext(token, accountId, epoch));
    this.assertCurrent(epoch);
    this.publishContext(context);
  }

  private async readContext(accessToken: string, accountId: string | null, epoch: number) {
    this.assertCurrent(epoch);
    if (!accessToken || typeof accountId !== 'string' || !accountId.trim()) {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    const [profile, sites] = await Promise.all([
      readContextPart(() => this.api.getMe(accessToken)),
      readContextPart(() => this.api.getSites(accessToken)),
    ]);
    this.assertCurrent(epoch);
    if (!profile.ok) throw profile.error;
    const subject = profile.value;
    if (subject?.accountId !== accountId) {
      await this.clearLocalCredentials('Không thể xác minh tài khoản. Vui lòng đăng nhập lại.', epoch);
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    if (!sites.ok) throw sites.error;
    const sitesResponse = sites.value;
    if (!Array.isArray(sitesResponse?.items)) throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    const scoped = sitesResponse.items.some(site => site?.permissions !== undefined);
    if (sitesResponse.items.some(site => !site || (scoped && (!Array.isArray(site.permissions)
      || site.permissions.some(permission => typeof permission !== 'string')
      || new Set(site.permissions).size !== site.permissions.length)))) {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    return { subject, sites: sitesResponse.items };
  }

  private publishContext(context: { subject: CourierSubject; sites: CourierSite[] }): void {
    this.subject = context.subject;
    this.sites = context.sites;
    this.status = 'AUTHENTICATED';
    this.emit();
  }

  async runAuthenticated<T>(operation: (accessToken: string) => Promise<T>): Promise<T> {
    const epoch=this.epoch;this.assertCurrent(epoch);
    if (this.status !== 'AUTHENTICATED' || this.subject?.accountId !== this.accountId) {
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    }
    if (!this.accessToken) {
      await this.clearLocalCredentials('Phiên đăng nhập không tồn tại. Vui lòng đăng nhập lại.',epoch);
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    }

    const attemptedAccessToken = this.accessToken;

    try {
      const result=await operation(attemptedAccessToken);this.assertCurrent(epoch);return result;
    } catch (error) {
      this.assertCurrent(epoch);
      if (!isAuthInvalidationError(error)) {
        throw error;
      }

      // On 401/revocation, attempt single-flight refresh once if 401; 403 authority loss invalidates immediately.
      if (error instanceof CourierApiError && error.status === 403) {
        await this.clearLocalCredentials('Quyền truy cập đã bị thu hồi. Vui lòng đăng nhập lại.',epoch);
        throw error;
      }

      try {
        const currentAccessToken = this.accessToken;
        let retryAccessToken: string;
        if (error instanceof CourierApiError && error.status === 401
            && currentAccessToken && currentAccessToken !== attemptedAccessToken) {
          retryAccessToken = currentAccessToken;
        } else {
          retryAccessToken = (await this.refresh()).accessToken;
        }
        this.assertCurrent(epoch);
        const result = await operation(retryAccessToken);
        this.assertCurrent(epoch);
        return result;
      } catch (refreshOrRetryError) {
        this.assertCurrent(epoch);
        if (isAuthInvalidationError(refreshOrRetryError)) {
          await this.clearLocalCredentials('Phiên đăng nhập đã hết hạn hoặc bị thu hồi. Vui lòng đăng nhập lại.',epoch);
        }
        throw refreshOrRetryError;
      }
    }
  }

  async logout(): Promise<LogoutOutcome> {
    this.assertCurrent(this.epoch);
    if (this.logoutInFlight?.epoch === this.epoch) return this.logoutInFlight.result;

    // Cut off both old callbacks and new protected actions before the first store read.
    const epoch = ++this.epoch;
    this.refreshInFlight = null;
    this.clearMemory('SIGNING_OUT', null);
    const result = this.finishLogout(epoch);
    this.logoutInFlight = { epoch, result };
    this.emit();
    try {
      return await result;
    } finally {
      if (this.logoutInFlight?.epoch === epoch) this.logoutInFlight = null;
    }
  }

  private async finishLogout(epoch: number): Promise<LogoutOutcome> {
    let refreshToken: string | null = null;
    try {
      refreshToken = await this.tokenStore.getRefreshToken();
    } catch {
      // Still attempt local cleanup. A read failure cannot confirm revocation.
    }
    this.assertCurrent(epoch);
    let localFailure = false;
    try {
      await this.tokenStore.clearRefreshToken(refreshToken);
    } catch {
      localFailure = true;
    }

    this.assertCurrent(epoch);
    this.status = 'UNAUTHENTICATED';
    this.notice = localFailure ? localCleanupWarning : 'Đang chờ máy chủ xác nhận đăng xuất.';
    this.emit();

    let serverRevoked = false;
    if (refreshToken) {
      try {
        await this.api.logout({ refreshToken });
        serverRevoked = true;
      } catch {
        // A lost response is not proof of server revocation.
      }
    }

    // The user may already have signed in again while the server was responding.
    this.assertCurrent(this.epoch);
    if (this.epoch === epoch) {
      if (localFailure) {
        this.notice = serverRevoked
          ? localCleanupWarning + ' Máy chủ đã thu hồi phiên.'
          : localCleanupWarning + ' Máy chủ chưa xác nhận thu hồi phiên. Vui lòng giữ thiết bị bên mình và liên hệ hỗ trợ.';
      } else {
        this.notice = serverRevoked
          ? null
          : 'Đã đóng phiên trên ứng dụng, nhưng chưa nhận được xác nhận thu hồi từ máy chủ.';
      }
      this.emit();
    }
    return { serverRevoked };
  }
}
