export type CourierApiErrorCode =
  | 'VALIDATION_FAILED'
  | 'NATIVE_TRANSPORT_REQUIRED'
  | 'SESSION_INVALID'
  | 'TOKEN_INVALID_OR_EXPIRED'
  | 'IDEMPOTENCY_CONFLICT'
  | 'RATE_LIMITED'
  | 'SERVICE_UNAVAILABLE'
  | 'RESOURCE_NOT_FOUND'
  | 'AUTHORITY_REQUIRED';

export interface NativeSession {
  accountId: string;
  accessToken: string;
  refreshToken: string;
  expiresAt: string;
  absoluteExpiresAt: string;
}

export interface CourierSubject {
  accountId: string;
  displayName: string;
  securityVersion: number;
}

export interface CourierSite {
  id: string;
  code: string;
  name: string;
  type: 'STATION' | 'HUB';
  version: number;
}

export interface CourierSitesResponse {
  items: CourierSite[];
}

export interface CourierTripRoute {
  originSiteId: string;
  originSiteVersion: number;
  destinationSiteId: string;
  destinationCode: string;
  destinationSiteVersion: number;
  linkId: string;
  linkVersion: number;
  datasetVersion: string;
  serviceCode: string;
  originAreaCode: string;
  destinationAreaCode: string;
  effectiveFrom: string;
  effectiveTo: string | null;
}

export interface CourierTripAssignment {
  id: string;
  version: number;
  driverId: string;
  driverDisplayName: string;
}

export interface CourierTripSummary {
  id: string;
  code: string;
  version: number;
  state: 'ASSIGNED';
  manifestId: string;
  manifestVersion: number;
  route: CourierTripRoute;
  assignment: CourierTripAssignment;
  createdAt: string;
  updatedAt: string;
  sealId: string;
  itemCount: number;
}

export interface CourierTripPage {
  items: CourierTripSummary[];
  total: number;
  nextAfter: string | null;
}

export interface CourierTrip extends Omit<CourierTripSummary, 'sealId' | 'itemCount'> {
  seal: {
    id: string;
    manifestVersion: number;
    sealedAt: string;
  };
  items: {
    parcelId: string;
    shipmentId: string;
    barcode: string;
  }[];
  provenance: 'LOCAL_TEST';
}

export interface ProofPasswordRequest {
  token: string;
  password: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface RefreshRequest {
  refreshToken: string;
}

export interface RecoveryRequest {
  email: string;
}

export class CourierApiError extends Error {
  readonly status: number;
  readonly code: CourierApiErrorCode | string;
  readonly requestId?: string;
  readonly retryAfterSeconds?: number;

  constructor(params: {
    status: number;
    code: CourierApiErrorCode | string;
    message?: string;
    requestId?: string;
    retryAfterSeconds?: number;
  }) {
    super(params.message ?? params.code);
    this.name = 'CourierApiError';
    this.status = params.status;
    this.code = params.code;
    this.requestId = params.requestId;
    this.retryAfterSeconds = params.retryAfterSeconds;
  }
}

export interface CourierNativeApiClient {
  activate(body: ProofPasswordRequest): Promise<void>;
  login(body: LoginRequest): Promise<NativeSession>;
  refresh(body: RefreshRequest): Promise<NativeSession>;
  logout(body: RefreshRequest): Promise<void>;
  getMe(accessToken: string): Promise<CourierSubject>;
  requestRecovery(body: RecoveryRequest): Promise<void>;
  confirmRecovery(body: ProofPasswordRequest): Promise<void>;
  getSites(accessToken: string): Promise<CourierSitesResponse>;
  getAssignedTrips(accessToken: string, after?: string): Promise<CourierTripPage>;
  getAssignedTrip(accessToken: string, tripId: string): Promise<CourierTrip>;
}

function normalizeBaseUrl(baseUrl: string): string {
  return baseUrl.replace(/\/+$/, '');
}

async function parseRejectedError(response: Response): Promise<CourierApiError> {
  const requestId = response.headers.get('X-Request-Id') ?? undefined;
  const retryAfterRaw = response.headers.get('Retry-After');
  const retryAfterParsed = retryAfterRaw ? Number.parseInt(retryAfterRaw, 10) : Number.NaN;
  const retryAfterSeconds = Number.isFinite(retryAfterParsed) ? retryAfterParsed : undefined;

  let code = `HTTP_${response.status}`;
  try {
    const payload = (await response.json()) as { code?: unknown };
    if (typeof payload?.code === 'string' && payload.code.length > 0) {
      code = payload.code;
    }
  } catch {
    // Keep HTTP status fallback when body is empty or non-JSON.
  }

  return new CourierApiError({
    status: response.status,
    code,
    requestId,
    retryAfterSeconds,
  });
}

export function createCourierNativeApiClient(config: {
  baseUrl: string;
  fetchImpl?: typeof globalThis.fetch;
}): CourierNativeApiClient {
  const baseUrl = normalizeBaseUrl(config.baseUrl);
  const fetchFn = config.fetchImpl ?? globalThis.fetch;

  async function postJson<TResponse>(
    path: string,
    body: unknown,
    expectedStatus: 200 | 202 | 204,
  ): Promise<TResponse> {
    const response = await fetchFn(`${baseUrl}${path}`, {
      method: 'POST',
      headers: {
        Accept: 'application/json',
        'Content-Type': 'application/json',
      },
      // Native endpoints reject Cookie/Origin/Authorization on auth POSTs.
      credentials: 'omit',
      body: JSON.stringify(body),
    });

    if (response.status !== expectedStatus) {
      throw await parseRejectedError(response);
    }

    if (expectedStatus === 204 || expectedStatus === 202) {
      return undefined as TResponse;
    }

    return (await response.json()) as TResponse;
  }

  async function getWithBearer<TResponse>(path: string, accessToken: string): Promise<TResponse> {
    const response = await fetchFn(`${baseUrl}${path}`, {
      method: 'GET',
      headers: {
        Accept: 'application/json',
        Authorization: `Bearer ${accessToken}`,
      },
      credentials: 'omit',
    });

    if (response.status !== 200) {
      throw await parseRejectedError(response);
    }

    return (await response.json()) as TResponse;
  }

  return {
    activate: (body) => postJson<void>('/api/v1/courier-auth/activation', body, 204),
    login: (body) => postJson<NativeSession>('/api/v1/courier-auth/login', body, 200),
    refresh: (body) => postJson<NativeSession>('/api/v1/courier-auth/refresh', body, 200),
    logout: (body) => postJson<void>('/api/v1/courier-auth/logout', body, 204),
    getMe: (accessToken) => getWithBearer<CourierSubject>('/api/v1/courier-auth/me', accessToken),
    requestRecovery: (body) => postJson<void>('/api/v1/courier-auth/recovery', body, 202),
    confirmRecovery: (body) => postJson<void>('/api/v1/courier-auth/recovery/confirm', body, 204),
    getSites: (accessToken) => getWithBearer<CourierSitesResponse>('/api/v1/courier/sites', accessToken),
    getAssignedTrips: (accessToken, after) =>
      getWithBearer<CourierTripPage>(
        `/api/v1/courier/trips?limit=50${after ? `&after=${encodeURIComponent(after)}` : ''}`,
        accessToken,
      ),
    getAssignedTrip: (accessToken, tripId) =>
      getWithBearer<CourierTrip>(
        `/api/v1/courier/trips/${encodeURIComponent(tripId)}`,
        accessToken,
      ),
  };
}
