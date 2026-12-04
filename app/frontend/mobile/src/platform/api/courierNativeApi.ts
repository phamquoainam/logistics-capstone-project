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

export interface CourierLinehaulRoute {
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

export interface CourierLinehaulAssignment {
  id: string;
  version: number;
  driverId: string;
  driverDisplayName: string;
}

export interface CourierLinehaulTripSummary {
  id: string;
  code: string;
  version: number;
  state: 'ASSIGNED' | 'HANDOVER_CONFIRMED';
  manifestId: string;
  manifestVersion: number;
  route: CourierLinehaulRoute;
  assignment: CourierLinehaulAssignment;
  createdAt: string;
  updatedAt: string;
  sealId: string;
  itemCount: number;
}

export interface CourierLinehaulTrip
  extends Omit<CourierLinehaulTripSummary, 'sealId' | 'itemCount'> {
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

export interface CourierLinehaulScanProgress {
  sealVerified: boolean;
  parcelIds: string[];
}

export interface CourierLinehaulCompletedHandover {
  movementId: string;
  tripVersion: number;
  confirmedAt: string;
}

export interface CourierLinehaulWorkspace {
  trip: CourierLinehaulTrip;
  scans: CourierLinehaulScanProgress;
  driverConfirmed: boolean;
  handover: CourierLinehaulCompletedHandover | null;
  canHandover: boolean;
}

export interface CourierLinehaulTripPage {
  items: CourierLinehaulTripSummary[];
  total: number;
  nextAfter: string | null;
}

export type CourierLinehaulScanRequest =
  | { kind: 'SEAL'; value: string }
  | { kind: 'PARCEL'; value: string };

export interface CourierLinehaulConfirmRequest {
  vehicleChecked: true;
  loadChecked: true;
}

export interface CourierLinehaulReceipt {
  operationId: string;
  targetId: string;
  operation:
    | 'HANDOVER_COURIER_SCAN'
    | 'HANDOVER_COURIER_CONFIRM'
    | 'HANDOVER_OPS_SCAN'
    | 'HANDOVER_OPS_CONFIRM';
  committedVersion: number;
  outcome: string;
  replayed: boolean;
}

export interface CourierLinehaulResult {
  workspace: CourierLinehaulWorkspace;
  receipt: CourierLinehaulReceipt;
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
  getCourierHandovers(
    accessToken: string,
    params?: { after?: string; limit?: number },
  ): Promise<CourierLinehaulTripPage>;
  getCourierHandover(
    accessToken: string,
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulWorkspace; etag: string }>;
  scanCourierHandover(
    accessToken: string,
    tripId: string,
    idempotencyKey: string,
    etag: string,
    body: CourierLinehaulScanRequest,
  ): Promise<CourierLinehaulResult>;
  confirmCourierHandover(
    accessToken: string,
    tripId: string,
    idempotencyKey: string,
    etag: string,
    body: CourierLinehaulConfirmRequest,
  ): Promise<CourierLinehaulResult>;
  getCourierLinehaulCommand(
    accessToken: string,
    originalKey: string,
  ): Promise<CourierLinehaulResult>;
}

function normalizeBaseUrl(baseUrl: string): string {
  const normalized = baseUrl.replace(/\/+$/, '');
  if (new URL(normalized).protocol !== 'https:') {
    throw new Error('COURIER_HTTPS_REQUIRED');
  }
  return normalized;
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
        'Cache-Control': 'no-store',
      },
      credentials: 'omit',
    });

    if (response.status !== 200) {
      throw await parseRejectedError(response);
    }

    return (await response.json()) as TResponse;
  }

  async function getWithBearerResponse(path: string, accessToken: string): Promise<Response> {
    const response = await fetchFn(`${baseUrl}${path}`, {
      method: 'GET',
      headers: {
        Accept: 'application/json',
        Authorization: `Bearer ${accessToken}`,
        'Cache-Control': 'no-store',
      },
      credentials: 'omit',
    });

    if (response.status !== 200) {
      throw await parseRejectedError(response);
    }

    return response;
  }

  async function postCourierCommand<TResponse>(
    path: string,
    accessToken: string,
    idempotencyKey: string,
    etag: string,
    body: unknown,
  ): Promise<TResponse> {
    const response = await fetchFn(`${baseUrl}${path}`, {
      method: 'POST',
      headers: {
        Accept: 'application/json',
        'Content-Type': 'application/json',
        Authorization: `Bearer ${accessToken}`,
        'Cache-Control': 'no-store',
        'Idempotency-Key': idempotencyKey,
        'If-Match': etag,
      },
      credentials: 'omit',
      body: JSON.stringify(body),
    });

    if (response.status !== 200 && response.status !== 201) {
      throw await parseRejectedError(response);
    }

    return (await response.json()) as TResponse;
  }

  async function getCourierWorkspace(
    accessToken: string,
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulWorkspace; etag: string }> {
    const response = await getWithBearerResponse(
      `/api/v1/courier/trips/${encodeURIComponent(tripId)}/handover`,
      accessToken,
    );
    const workspace = (await response.json()) as CourierLinehaulWorkspace;
    const etag = response.headers.get('ETag');
    const expectedEtag = `"i${workspace.trip.version}"`;
    if (!etag || etag !== expectedEtag) {
      throw new CourierApiError({
        status: 502,
        code: 'INVALID_RESPONSE',
        message: 'Handover workspace is missing its matching Trip ETag.',
      });
    }
    return { workspace, etag };
  }

  function courierHandoverPath(tripId: string, action: 'scans' | 'confirmations'): string {
    return `/api/v1/courier/trips/${encodeURIComponent(tripId)}/handover/${action}`;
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
    getCourierHandovers: (accessToken, params) => {
      const query = new URLSearchParams();
      if (params?.after) query.set('after', params.after);
      if (params?.limit !== undefined) query.set('limit', String(params.limit));
      const suffix = query.size > 0 ? `?${query.toString()}` : '';
      return getWithBearer<CourierLinehaulTripPage>(
        `/api/v1/courier/handovers${suffix}`,
        accessToken,
      );
    },
    getCourierHandover: getCourierWorkspace,
    scanCourierHandover: (accessToken, tripId, idempotencyKey, etag, body) =>
      postCourierCommand<CourierLinehaulResult>(
        courierHandoverPath(tripId, 'scans'),
        accessToken,
        idempotencyKey,
        etag,
        body,
      ),
    confirmCourierHandover: (accessToken, tripId, idempotencyKey, etag, body) =>
      postCourierCommand<CourierLinehaulResult>(
        courierHandoverPath(tripId, 'confirmations'),
        accessToken,
        idempotencyKey,
        etag,
        body,
      ),
    getCourierLinehaulCommand: (accessToken, originalKey) =>
      getWithBearer<CourierLinehaulResult>(
        `/api/v1/courier/linehaul-commands/${encodeURIComponent(originalKey)}`,
        accessToken,
      ),
  };
}
