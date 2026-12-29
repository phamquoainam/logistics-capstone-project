import { courierOrigin } from './courierOrigin';
import { selectionRequest, type RemittancePage, type SelectionQuery } from '../../features/delivery/courierRemittanceSelection';
import { lookupRemittanceReceipt, type ReceiptLookup } from '../../features/delivery/courierRemittanceHistory';
import { remittanceCommands } from '../../features/delivery/courierRemittanceSubmission';
import { handbackPage, handbackEnvelope, handbackConfirmation, type HandbackPage,
  handbackRequestEnvelope, handbackRequested, type HandbackRequestCommand, type HandbackSelection,
  type HandbackCommand, type HandbackConfirmation } from '../../features/returns/courierHandbacks';
import { failureEnvelope, failureResult, type FailureCommand, type FailureResult } from '../../features/delivery/courierFailureReport';
import { codWireBinding, parseOriginalCodReceipt, originalCodRequest, parseCourierCodDetail, type parseCourierCodReceipt, type CourierCodLookup } from '../../features/delivery/courierCodCollection';
import type { CodOriginal } from '../../features/delivery/courierCodReceiptStore';
import { parseCourierIncidentContextPage, type CourierIncidentContextPage } from '../../features/incidents/courierIncidentContexts';
import { incidentVersion, validIncidentInput, parseCourierIncidentHistory, parseCourierIncidentResult,
  type CourierIncidentInput, type CourierIncidentHistory, type CourierIncidentResult } from '../../features/incidents/courierLinehaulIncidents';
import { INCIDENT_HANDLING_VIEW, parseCourierIncidentHistory2, parseCourierIncidentReport2,
  parseCourierIncidentResult2, parseCourierIncidentOwnHandling, type CourierIncidentHistory2,
  type CourierIncidentReport2, type CourierIncidentResult2, type CourierIncidentOwnHandling } from '../../features/incidents/courierIncidentHandling';
import { parseCourierDestination, type CourierDestination, parseCourierCompletionDetail, validCompletionReference, type CourierCompletionReference, type CourierCompletionDetail, parseCourierPodReservation, parseCourierAcceptedPod, parseCourierCompletedDelivery, validPodContent, type CourierPodReservation, type CourierAcceptedPod, type CourierCompletedDelivery } from '../../features/delivery/courierDeliveryCompletion';
import { parsePickupDetail, validPickupSelection, pickupLookup, pickupCommand, parsePickupReceipt,
  parsePickupPage, validPickupCursor, type PickupPage, parsePickupTeam, type PickupTeam,
  parsePickupHandovers, validHandoverQuery, type PickupHandovers, type HandoverState,
  type PickupSelection, type PickupDetail, type PickupLookup, type PickupCommand, type PickupReceipt } from '../../features/pickup/courierPickup';
import { MAX_POD_PHOTO_BYTES, type PodPhotoMetadata } from '../../features/delivery/courierPodPhoto';
import {
  deliveryUuid, parseCourierDeliveryLoad, parseCourierDeliveryPage,
  type CourierDeliveryLoad, type CourierDeliveryPage,
} from '../../features/delivery/courierDeliveryAssignments';
import { parseCourierReleaseWorkspace, parseCourierReleaseResult, releaseVersion, validReleaseInput,
  type CourierReleaseWorkspace, type CourierReleaseResult, type CourierReleaseReference, type CourierReleaseInput } from '../../features/delivery/courierDeliveryRelease';
import {
  parseCourierRoutedTransportPage, parseCourierRoutedTransportWorkspace, validCourierRouteReference,
  type CourierEffectiveRoute, type CourierRouteReference, type CourierRoutedTransportWorkspace,
} from '../../features/transport/courierTransportRouting';
import { parseCourierRoutedHandoverPage, parseCourierRoutedHandoverWorkspace } from '../../features/handover/courierHandoverRouting';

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
  /** Absent only on legacy hosts. Navigation hints never replace command authorization. */
  permissions?: readonly string[];
}

export function siteAllows(site: CourierSite, permission: string) {
  return site.permissions === undefined || site.permissions.includes(permission);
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
  effectiveRoute?: CourierEffectiveRoute;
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
  schemaVersion?: 'LINEHAUL_HANDOVER_ROUTING_2';
  trip: CourierLinehaulTrip;
  scans: CourierLinehaulScanProgress;
  driverConfirmed: boolean;
  handover: CourierLinehaulCompletedHandover | null;
  canHandover: boolean;
  effectiveRoute?: CourierEffectiveRoute;
}

export interface CourierLinehaulTripPage {
  items: CourierLinehaulTripSummary[];
  total: number;
  nextAfter: string | null;
}

export type CourierLinehaulTransportTripState =
  | 'ASSIGNED'
  | 'HANDOVER_CONFIRMED'
  | 'IN_TRANSIT'
  | 'ARRIVED'
  | 'RECEIVING'
  | 'RECEIVED';

export type CourierLinehaulTransportTripSummary = Omit<
  CourierLinehaulTripSummary,
  'state'
> & {
  state: CourierLinehaulTransportTripState;
  effectiveRoute?: CourierEffectiveRoute;
};

export interface CourierLinehaulTransportTripPage {
  items: CourierLinehaulTransportTripSummary[];
  total: number;
  nextAfter: string | null;
}

export type CourierLinehaulTransportTrip = Omit<CourierLinehaulTrip, 'state'> & {
  state: CourierLinehaulTransportTripState;
};

export interface CourierLinehaulTransportEvent {
  id: string;
  operation: 'DEPART' | 'ARRIVE';
  tripVersion: number;
  occurredAt: string;
  handoverId: string;
  departureEventId: string | null;
}

interface CourierLegacyTransportWorkspace {
  schemaVersion: 'LINEHAUL_TRANSPORT_1';
  trip: CourierLinehaulTransportTrip;
  handoverId: string | null;
  departure: CourierLinehaulTransportEvent | null;
  arrival: CourierLinehaulTransportEvent | null;
  courierHeldParcelIds: string[];
  canDepart: boolean;
  canArrive: boolean;
}

export type CourierLinehaulTransportWorkspace = CourierLegacyTransportWorkspace | CourierRoutedTransportWorkspace;

export type CourierLinehaulScanRequest = (
  | { kind: 'SEAL'; value: string }
  | { kind: 'PARCEL'; value: string }
) & { routing?: CourierRouteReference };

export type CourierLinehaulTransportRequest = Record<string, never> | { routing: CourierRouteReference };

export interface CourierLinehaulConfirmRequest {
  vehicleChecked: true;
  loadChecked: true;
  routing?: CourierRouteReference;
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

export interface CourierLinehaulTransportReceipt {
  operationId: string;
  targetId: string;
  operation: 'TRANSPORT_DEPART' | 'TRANSPORT_ARRIVE';
  committedVersion: number;
  outcome: 'COMMITTED';
  replayed: boolean;
}

export interface CourierLinehaulTransportResult {
  workspace: CourierLinehaulTransportWorkspace;
  receipt: CourierLinehaulTransportReceipt;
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
  readonly fromHttpResponse: boolean;
  readonly status: number;
  readonly code: CourierApiErrorCode | string;
  readonly requestId?: string;
  readonly retryAfterSeconds?: number;

  constructor(params: {
    fromHttpResponse?: boolean;
    status: number;
    code: CourierApiErrorCode | string;
    message?: string;
    requestId?: string;
    retryAfterSeconds?: number;
  }) {
    super(params.message ?? params.code);
    this.name = 'CourierApiError';
    this.fromHttpResponse = params.fromHttpResponse === true;
    this.status = params.status;
    this.code = params.code;
    this.requestId = params.requestId;
    this.retryAfterSeconds = params.retryAfterSeconds;
  }
}

export type CourierCodQuery = Readonly<{
  origin: string;
  selected: CourierCompletionReference;
  release: CourierReleaseWorkspace;
  details: readonly CourierCompletionDetail[];
}>;

export interface CourierNativeApiClient {
  recoverStoredCodReceipt?(accessToken: string, origin: string, request: CodOriginal):
    Promise<ReturnType<typeof parseOriginalCodReceipt>>;
  remittanceSelection?(token: string, stationId: string, query: SelectionQuery): Promise<RemittancePage>;
  remittanceCommands?(token: string): ReturnType<typeof remittanceCommands>;
  recoverRemittanceReceipt?(token: string, lookup: ReceiptLookup): ReturnType<typeof lookupRemittanceReceipt>;
  pendingHandbacks?(token: string, station: CourierSite, after: string | null): Promise<HandbackPage>;
  courierHandback?(token: string, original: HandbackCommand, action: 'confirm' | 'receipt'): Promise<HandbackConfirmation>;
  courierHandbackRequest?(token: string, original: HandbackRequestCommand, stationVersion: number,
    action: 'request' | 'receipt'): Promise<HandbackSelection>;
  courierFailure?(token: string, original: FailureCommand, action: 'report' | 'receipt'): Promise<FailureResult>;
  getCourierCollectionMode?(accessToken: string, selected: CourierCompletionReference): Promise<'COD' | 'NON_COD'>;
  getCourierCodDetail?(accessToken: string, query: CourierCodQuery, actor: string, station: string):
    Promise<{ body: unknown; headers: { cacheControl: string; etag: string | null }; state: 'AWAITING_POD' | 'POD_BOUND' }>;
  collectCourierCod?(accessToken: string, lookup: CourierCodLookup, actor: string, station: string):
    Promise<ReturnType<typeof parseCourierCodReceipt>>;
  recoverCourierCodReceipt?(accessToken: string, lookup: CourierCodLookup, actor: string, station: string):
    Promise<ReturnType<typeof parseCourierCodReceipt>>;
  getCourierPickupAssignments?(accessToken: string, after?: string, limit?: number): Promise<PickupPage>;
  getPickupTeam?(accessToken: string, stationId: string): Promise<PickupTeam>;
  getCourierPickupHandovers?(accessToken: string, stationId: string, state: HandoverState,
    limit: number, after?: string): Promise<PickupHandovers>;
  getCourierPickupDetail?(accessToken: string, selection: PickupSelection): Promise<PickupDetail>;
  commandCourierPickup?(accessToken: string, lookup: PickupLookup, input: PickupCommand): Promise<PickupReceipt>;
  recoverCourierPickup?(accessToken: string, lookup: PickupLookup): Promise<PickupReceipt>;
  readonly origin?: string;
  getCourierIncidentTripContexts?(accessToken: string, params?: { after?: string; limit?: number }): Promise<CourierIncidentContextPage>;
  reserveCourierPod?(accessToken: string, reference: CourierCompletionReference, key: string, completionVersion: 1, content: PodPhotoMetadata): Promise<CourierPodReservation>;
  uploadCourierPod?(accessToken: string, reference: CourierCompletionReference, key: string, completionVersion: 1, podId: string, mime: PodPhotoMetadata['mime'], bytes: Uint8Array): Promise<CourierAcceptedPod>;
  completeCourierDelivery?(accessToken: string, reference: CourierCompletionReference, key: string, completionVersion: 1, input: { podId: string; delivered: true }): Promise<CourierCompletedDelivery>;

  getCourierIncidentHistory?(accessToken: string, tripId: string, params?: { afterSequence?: number; limit?: number }): Promise<CourierIncidentHistory>;
  reportCourierIncident?(accessToken: string, tripId: string, originalKey: string, tripVersion: number, input: CourierIncidentInput): Promise<CourierIncidentResult>;
  getCourierIncidentCommand?(accessToken: string, originalKey: string): Promise<CourierIncidentResult>;
  getCourierIncidentHistory2?(accessToken: string, tripId: string, params?: { afterSequence?: number; limit?: number }): Promise<CourierIncidentHistory2>;
  reportCourierIncident2?(accessToken: string, tripId: string, originalKey: string, tripVersion: number, input: CourierIncidentInput): Promise<CourierIncidentResult2>;
  getCourierIncidentCommand2?(accessToken: string, originalKey: string): Promise<CourierIncidentResult2>;
  getCourierIncidentHandling?(accessToken: string, tripId: string, report: CourierIncidentReport2): Promise<CourierIncidentOwnHandling>;
  getCourierDestination?(accessToken: string, reference: CourierCompletionReference): Promise<CourierDestination>;
  getCourierDeliveryCompletion?(accessToken: string, reference: CourierCompletionReference): Promise<CourierCompletionDetail>;
  getCourierDeliveryRelease?(accessToken: string, assignmentId: string): Promise<CourierReleaseWorkspace>;
  commandCourierDeliveryRelease?(accessToken: string, reference: CourierReleaseReference, key: string, input: CourierReleaseInput): Promise<CourierReleaseResult>;
  getCourierDeliveryAssignments?(accessToken: string, params?: { after?: string; limit?: number }): Promise<CourierDeliveryPage>;
  getCourierDeliveryLoad?(accessToken: string, assignmentId: string): Promise<CourierDeliveryLoad>;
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
  getCourierTransportTrips(
    accessToken: string,
    params?: { after?: string; limit?: number },
  ): Promise<CourierLinehaulTransportTripPage>;
  getCourierHandover(
    accessToken: string,
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulWorkspace; etag: string }>;
  getCourierTransportWorkspace(
    accessToken: string,
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulTransportWorkspace; etag: string }>;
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
  departCourierTrip(
    accessToken: string,
    tripId: string,
    idempotencyKey: string,
    etag: string,
    body: CourierLinehaulTransportRequest,
  ): Promise<CourierLinehaulTransportResult>;
  arriveCourierTrip(
    accessToken: string,
    tripId: string,
    idempotencyKey: string,
    etag: string,
    body: CourierLinehaulTransportRequest,
  ): Promise<CourierLinehaulTransportResult>;
  getCourierTransportCommand(
    accessToken: string,
    originalKey: string,
    view?: 'ROUTING_2',
  ): Promise<CourierLinehaulTransportResult>;
  getCourierLinehaulCommand(
    accessToken: string,
    originalKey: string,
    view?: 'ROUTING_2',
  ): Promise<CourierLinehaulResult>;
}

function normalizeBaseUrl(baseUrl: string): string {
  if (new URL(baseUrl).protocol !== 'https:') {
    throw new Error('COURIER_HTTPS_REQUIRED');
  }
  return courierOrigin(baseUrl);
}

function privatePickupResponse(response: Response) {
  const cache = response.headers.get('Cache-Control')?.toLowerCase().split(',').map(s => s.trim());
  return cache?.includes('no-store') && !cache.includes('public');
}

async function parseRejectedError(response: Response, context?: 'pickup-lookup' | 'pickup-write' | 'pickup-detail'): Promise<CourierApiError> {
  const requestId = response.headers.get('X-Request-Id') ?? undefined;
  const retryAfterRaw = response.headers.get('Retry-After');
  const retryAfterParsed = retryAfterRaw ? Number.parseInt(retryAfterRaw, 10) : Number.NaN;
  const retryAfterSeconds = Number.isFinite(retryAfterParsed) ? retryAfterParsed : undefined;

  let code = `HTTP_${response.status}`;
  try {
    const payload = (await response.json()) as { code?: unknown; message?: unknown; requestId?: unknown };
    if (context && (response.status === 409 || response.status === 412
      || (response.status === 404 && (context === 'pickup-lookup' || payload?.code === 'RESOURCE_NOT_FOUND')))) {
      // Only a correlated server rejection may retire a key or permit another attempt.
      if (!privatePickupResponse(response) || !payload || !deliveryUuid(requestId)
        || Object.keys(payload).some(key => !['code', 'message', 'requestId'].includes(key))
        || payload.message !== 'Request rejected.' || payload.requestId !== requestId)
        return new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    if (typeof payload?.code === 'string' && payload.code.length > 0) {
      code = payload.code;
    }
  } catch {
    // Keep HTTP status fallback when body is empty or non-JSON.
  }

  return new CourierApiError({
    fromHttpResponse: true,
    status: response.status,
    code,
    requestId,
    retryAfterSeconds,
  });
}

export function createCourierNativeApiClient(config: {
  baseUrl: string;
  fetchImpl?: typeof globalThis.fetch;
  handoverRoutingV2?: boolean;
  transportRoutingV2?: boolean;
  collectionRouting?: boolean;
  handbackRouting?: boolean;
  failureRouting?: boolean;
  remittanceHistory?: boolean;
  remittanceSelection?: boolean;
  remittanceSubmission?: boolean;
}): CourierNativeApiClient {
  const baseUrl = normalizeBaseUrl(config.baseUrl);
  const fetchFn = config.fetchImpl ?? globalThis.fetch;

  async function protectedResponse(url: string, init: RequestInit,
    operation?: 'remittance-receipt' | 'remittance-selection' | 'handback') {
    let response: Response;
    try {
      response = await fetchFn(url, { ...init, credentials: 'omit', redirect: 'error' });
    } catch { throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' }); }
    // Verify the response route before treating even a denial or a receipt as authoritative.
    if (response.redirected || response.url !== url)
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    if (response.status >= 400) {
      // Never echo an error payload containing private evidence. Even 404 preserves the original.
      const status = response.status;
      const code = status === 400 && operation ? 'VALIDATION_FAILED'
        : status === 409 && operation === 'remittance-selection' ? 'REMITTANCE_CONTEXT_CHANGED'
        : status === 409 ? (init.method === 'GET' ? 'COD_INCOMPLETE_DELIVERY' : 'IDEMPOTENCY_CONFLICT') : status === 403 ? 'AUTHORITY_REQUIRED'
        : status === 401 ? 'SESSION_INVALID' : status === 503 ? 'SOURCE_UNAVAILABLE' : `HTTP_${status}`;
      throw new CourierApiError({ status, code, fromHttpResponse: true });
    }
    try {
      const cacheControl = response.headers.get('Cache-Control');
      if (response.status !== 200 || cacheControl?.trim().toLowerCase() !== 'no-store') throw new Error();
      const body: unknown = await response.json();
      return { body, headers: { cacheControl, etag: response.headers.get('ETag') } };
    } catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
  }

  async function codCommand(accessToken: string, lookup: CourierCodLookup, actor: string, station: string, recover: boolean) {
    const { origin, requested } = lookup;
    if (origin !== baseUrl || requested.facts.courierId !== actor || requested.facts.siteId !== station)
      throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
    let request: ReturnType<typeof originalCodRequest>;
    try { request = originalCodRequest(lookup); }
    catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
    return sendCod(accessToken, request, recover);
  }

  async function sendCod(accessToken: string, saved: CodOriginal, recover: boolean) {
    const { original: request } = codWireBinding(saved);
    const url = `${baseUrl}/api/v1/courier/delivery-assignments/${request.assignmentId}/shipments/${request.shipmentId}/cod${recover ? '/receipt' : ''}`;
    const { body, headers } = await protectedResponse(url, {
      method: 'POST', body: request.body,
      headers: { Accept: 'application/json', 'Content-Type': 'application/json',
        Authorization: `Bearer ${accessToken}`, 'Cache-Control': 'no-store', ...request.headers },
    });
    try { return parseOriginalCodReceipt(body, headers, request); }
    catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
  }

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
        Accept: path === '/api/v1/courier/sites' ? 'application/vnd.argopost.courier-sites.v2+json' : 'application/json',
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

  async function taskResponse(path: string, init: RequestInit) {
    const url = baseUrl + path;
    if (!path.startsWith('/api/v1/courier/pickup-')) return fetchFn(url, init);
    const response = await fetchFn(url, { ...init, redirect: 'error' });
    // A lookup error can authorize an explicit retry. Check its route before parsing even a 404.
    if (response.redirected || response.url !== url
      || (response.status >= 300 && response.status < 400))
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    return response;
  }

  async function getWithBearerResponse(path: string, accessToken: string, context?: 'pickup-lookup' | 'pickup-detail'): Promise<Response> {
    const response = await taskResponse(path, {
      method: 'GET',
      headers: {
        Accept: 'application/json',
        Authorization: `Bearer ${accessToken}`,
        'Cache-Control': 'no-store',
      },
      credentials: 'omit',
    });

    if (response.status !== 200) {
      throw await parseRejectedError(response, context);
    }

    return response;
  }

  async function postCourierCommand<TResponse>(
    path: string,
    accessToken: string,
    idempotencyKey: string,
    etag: string,
    body: unknown,
    read?: (response: Response) => Promise<TResponse>,
    context?: 'pickup-write',
  ): Promise<TResponse> {
    const response = await taskResponse(path, {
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
      throw await parseRejectedError(response, context);
    }

    return read ? read(response) : (await response.json()) as TResponse;
  }

  function requirePickupHeaders(response: Response, version?: number) {
    if (response.status !== 200 || !privatePickupResponse(response)
      || (version !== undefined && response.headers.get('ETag') !== `"${version}"`))
      throw new Error('INVALID_PICKUP_HEADERS');
  }

  async function pickupReceipt(response: Response, ref: PickupLookup): Promise<PickupReceipt> {
    try {
      requirePickupHeaders(response, ref.assignmentVersion);
      return parsePickupReceipt(await response.json(), ref);
    } catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
  }

  async function readWithNetworkStatus(path: string, accessToken: string) {
    try {
      return await getWithBearerResponse(path, accessToken);
    } catch (error) {
      if (error instanceof TypeError) throw new CourierApiError({ status: 0, code: 'NETWORK_ERROR' });
      throw error;
    }
  }

  async function readHandover(path: string, accessToken: string) {
    const response = await readWithNetworkStatus(path, accessToken);
    try {
      const value: unknown = await response.json();
      return { response, value };
    } catch {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
  }

  async function getCourierWorkspace(
    accessToken: string,
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulWorkspace; etag: string }> {
    const { response, value } = await readHandover(
      `/api/v1/courier/trips/${encodeURIComponent(tripId)}/handover${config.handoverRoutingV2 ? '?view=ROUTING_2' : ''}`,
      accessToken,
    );
    let workspace: CourierLinehaulWorkspace;
    try {
      workspace = config.handoverRoutingV2
        ? parseCourierRoutedHandoverWorkspace(value, tripId)
        : value as CourierLinehaulWorkspace;
    } catch {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    const etag = response.headers.get('ETag');
    const expectedEtag = `"i${workspace.trip.version}"`;
    if (workspace.trip.id !== tripId || !etag || etag !== expectedEtag) {
      throw new CourierApiError({
        status: 502,
        code: 'INVALID_RESPONSE',
        message: 'Handover workspace is missing its matching Trip ETag.',
      });
    }
    return { workspace, etag };
  }

  async function getCourierTransportWorkspace(
    accessToken: string,
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulTransportWorkspace; etag: string }> {
    const response = await getWithBearerResponse(
      `/api/v1/courier/trips/${encodeURIComponent(tripId)}/transport${config.transportRoutingV2 ? '?view=ROUTING_2' : ''}`,
      accessToken,
    );
    const value: unknown = await response.json();
    const etag = response.headers.get('ETag');
    if (config.transportRoutingV2) {
      try {
        const workspace = parseCourierRoutedTransportWorkspace(value, tripId);
        if (etag !== `"i${workspace.trip.version}"`) throw new Error('TRANSPORT_ETAG_MISMATCH');
        return { workspace, etag };
      } catch {
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      }
    }
    const workspace = value as CourierLegacyTransportWorkspace;
    if (
      !workspace ||
      typeof workspace !== 'object' ||
      !workspace.trip ||
      typeof workspace.trip !== 'object' ||
      !Number.isSafeInteger(workspace.trip.version) ||
      workspace.trip.version < 1
    ) {
      throw new CourierApiError({
        status: 502,
        code: 'INVALID_RESPONSE',
        message: 'Transport workspace does not match the requested Trip and ETag.',
      });
    }
    const expectedEtag = `"i${workspace.trip.version}"`;
    if (
      workspace.schemaVersion !== 'LINEHAUL_TRANSPORT_1' ||
      workspace.trip.id !== tripId ||
      !etag ||
      etag !== expectedEtag
    ) {
      throw new CourierApiError({
        status: 502,
        code: 'INVALID_RESPONSE',
        message: 'Transport workspace does not match the requested Trip and ETag.',
      });
    }
    return { workspace, etag };
  }

  function courierHandoverPath(tripId: string, action: 'scans' | 'confirmations'): string {
    return `/api/v1/courier/trips/${encodeURIComponent(tripId)}/handover/${action}`;
  }

  function postHandover(
    accessToken: string,
    tripId: string,
    key: string,
    etag: string,
    body: CourierLinehaulScanRequest | CourierLinehaulConfirmRequest,
    action: 'scans' | 'confirmations',
  ) {
    const routed = Object.hasOwn(body, 'routing');
    if (routed && (Object.keys(body).length !== 3 || !validCourierRouteReference(body.routing))) {
      throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    }
    return postCourierCommand<CourierLinehaulResult>(
      courierHandoverPath(tripId, action) + (routed ? '?view=ROUTING_2' : ''),
      accessToken, key, etag, body,
    );
  }

  function courierTransportPath(tripId: string, action: 'departures' | 'arrivals'): string {
    return `/api/v1/courier/trips/${encodeURIComponent(tripId)}/${action}`;
  }

  async function postTransport(
    accessToken: string,
    tripId: string,
    key: string,
    etag: string,
    body: CourierLinehaulTransportRequest,
    action: 'departures' | 'arrivals',
  ): Promise<CourierLinehaulTransportResult> {
    const routed = Object.hasOwn(body, 'routing');
    if (routed && (Object.keys(body).length !== 1 || !validCourierRouteReference(body.routing))) {
      throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    }
    return postCourierCommand<CourierLinehaulTransportResult>(
      courierTransportPath(tripId, action) + (routed ? '?view=ROUTING_2' : ''),
      accessToken, key, etag, body,
    );
  }

  return {
    get origin() { return baseUrl; },
    remittanceCommands: config.remittanceSubmission === true && config.remittanceSelection === true && config.remittanceHistory === true
      ? token => remittanceCommands(baseUrl, async (stationId, path, body, key) => {
        if (!token.trim() || !deliveryUuid(stationId)) throw new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' });
        const url = baseUrl + '/api/v1/courier/sites/' + stationId + '/remittances' + path;
        const response = await protectedResponse(url, { method: 'POST', body,
          headers: { Accept: 'application/json', 'Content-Type': 'application/json', 'Cache-Control': 'no-store',
            Authorization: 'Bearer ' + token, ...(key ? { 'Idempotency-Key': key } : {}) },
        }, 'remittance-receipt');
        return response.body;
      }) : undefined,
    remittanceSelection: config.remittanceSelection === true ? async (token, stationId, query) => {
      if (!token.trim()) throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
      let request: ReturnType<typeof selectionRequest>;
      try { request = selectionRequest(stationId, query); }
      catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
      const url = baseUrl + '/api/v1/courier/sites/' + stationId + '/remittances/selection';
      const { body } = await protectedResponse(url, { method: 'POST', body: request.body,
        headers: { Accept: 'application/json', 'Content-Type': 'application/json',
          'Cache-Control': 'no-store', Authorization: `Bearer ${token}` },
      }, 'remittance-selection');
      try { return request.parse(body); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    } : undefined,
    recoverRemittanceReceipt: config.remittanceHistory === true ? async (token, { bound, reader, key }) => {
      if (reader.origin !== baseUrl || !token.trim())
        throw new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' });
      return lookupRemittanceReceipt({ bound, reader, key }, async (stationId, request) => {
        const url = `${baseUrl}/api/v1/courier/sites/${stationId}/remittances/receipt`;
        const { body } = await protectedResponse(url, {
          method: 'POST', body: request,
          headers: { Accept: 'application/json', 'Content-Type': 'application/json', 'Cache-Control': 'no-store',
            Authorization: `Bearer ${token}`, 'Idempotency-Key': key },
        }, 'remittance-receipt');
        return body;
      });
    } : undefined,
    pendingHandbacks: config.handbackRouting === true ? async (token, station, after) => {
      if (!deliveryUuid(station.id) || station.type !== 'STATION' || !Number.isSafeInteger(station.version)
        || station.version < 1 || (after !== null && !deliveryUuid(after)))
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const { body } = await protectedResponse(`${baseUrl}/api/v1/courier/sites/${station.id}/handbacks/pending`, {
        method: 'POST', headers: { Authorization: `Bearer ${token}`, Accept: 'application/json',
          'Content-Type': 'application/json', 'Cache-Control': 'no-store' }, body: JSON.stringify({ after }),
      }, 'handback');
      try { return handbackPage(body, station.id, station.version, after); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    } : undefined,
    courierHandback: config.handbackRouting === true ? async (token, original, action) => {
      if (original.origin !== baseUrl || (action !== 'confirm' && action !== 'receipt'))
        throw new CourierApiError({ status: 403, code: 'HANDBACK_CONTEXT_CHANGED' });
      let wire: ReturnType<typeof handbackEnvelope>;
      try { wire = handbackEnvelope(original); }
      catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
      const url = baseUrl + wire.path + (action === 'receipt' ? '/receipt' : '');
      const { body } = await protectedResponse(url, {
        method: 'POST', headers: { ...wire.headers, Authorization: `Bearer ${token}`, Accept: 'application/json',
          'Content-Type': 'application/json', 'Cache-Control': 'no-store' }, body: wire.body,
      }, 'handback');
      try { return handbackConfirmation(body, original); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    } : undefined,
    courierHandbackRequest: config.handbackRouting === true && config.failureRouting === true && config.collectionRouting === true
      ? async (token, original, stationVersion, action) => {
        if (original.origin !== baseUrl || (action !== 'request' && action !== 'receipt'))
          throw new CourierApiError({ status: 403, code: 'HANDBACK_CONTEXT_CHANGED' });
        let wire: ReturnType<typeof handbackRequestEnvelope>;
        try { wire = handbackRequestEnvelope(original); }
        catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
        const { body } = await protectedResponse(baseUrl + wire.path + (action === 'receipt' ? '/receipt' : ''), {
          method: 'POST', headers: { ...wire.headers, Authorization: `Bearer ${token}`, Accept: 'application/json',
            'Content-Type': 'application/json', 'Cache-Control': 'no-store' }, body: wire.body,
        }, 'handback');
        try { return handbackRequested(body, original, stationVersion); }
        catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
      } : undefined,
    courierFailure: config.failureRouting === true && config.collectionRouting === true ? async (token, original, action) => {
      if (original.origin !== baseUrl || (action !== 'report' && action !== 'receipt'))
        throw new CourierApiError({ status: 403, code: 'FAILURE_CONTEXT_CHANGED' });
      let wire: ReturnType<typeof failureEnvelope>;
      try { wire = failureEnvelope(original); }
      catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
      const url = baseUrl + wire.path + (action === 'receipt' ? '/receipt' : '');
      const { body } = await protectedResponse(url, {
        method: 'POST', headers: { ...wire.headers, Authorization: `Bearer ${token}`, Accept: 'application/json',
          'Content-Type': 'application/json', 'Cache-Control': 'no-store' }, body: wire.body,
      });
      try { return failureResult(body, original); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    } : undefined,
    getCourierCollectionMode: config.collectionRouting ? async (token, selected) => {
      if (!validCompletionReference(selected)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const { assignmentId, assignmentVersion, shipmentId, parcelId } = selected;
      const url = `${baseUrl}/api/v1/courier/delivery-assignments/${assignmentId}/shipments/${shipmentId}/collection-mode`
        + `?assignmentVersion=${assignmentVersion}&parcelId=${parcelId}`;
      const { body } = await protectedResponse(url, { method: 'GET', headers: {
        Accept: 'application/json', Authorization: `Bearer ${token}`, 'Cache-Control': 'no-store',
      } });
      const value = body as Record<string, unknown> | null;
      if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== 5
        || value.assignmentId !== assignmentId || value.assignmentVersion !== assignmentVersion
        || value.shipmentId !== shipmentId || value.parcelId !== parcelId
        || (value.mode !== 'COD' && value.mode !== 'NON_COD'))
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      return value.mode;
    } : undefined,
    getCourierIncidentTripContexts: async (accessToken, params) => {
      const limit = params?.limit ?? 25;
      if (!Number.isSafeInteger(limit) || limit < 1 || limit > 50 || params?.after !== undefined && !deliveryUuid(params.after)) {
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      }
      const query = new URLSearchParams({ view: 'INCIDENT_CONTEXT_1', limit: String(limit) });
      if (params?.after !== undefined) query.set('after', params.after);
      const value = await getWithBearer<unknown>(`/api/v1/courier/incident-trip-contexts?${query}`, accessToken);
      try { return parseCourierIncidentContextPage(value, limit, params?.after); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierIncidentHistory: async (accessToken, tripId, params) => {
      const limit = params?.limit ?? 25;
      if (!deliveryUuid(tripId) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50
        || params?.afterSequence !== undefined && !incidentVersion(params.afterSequence)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const query = new URLSearchParams({ limit: String(limit) });
      if (params?.afterSequence !== undefined) query.set('afterSequence', String(params.afterSequence));
      const value = await getWithBearer<unknown>(`/api/v1/courier/trips/${tripId}/incidents?${query}`, accessToken);
      try { return parseCourierIncidentHistory(value, tripId, limit, params?.afterSequence); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    reportCourierIncident: async (accessToken, tripId, key, tripVersion, input) => {
      if (!deliveryUuid(tripId) || !deliveryUuid(key) || !incidentVersion(tripVersion) || !validIncidentInput(input)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const value = await postCourierCommand<unknown>(`/api/v1/courier/trips/${tripId}/incidents`, accessToken, key, `"i${tripVersion}"`, input);
      try { return parseCourierIncidentResult(value, key, undefined, { tripVersion, input }); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierIncidentCommand: async (accessToken, key) => {
      if (!deliveryUuid(key)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const value = await getWithBearer<unknown>(`/api/v1/courier/incident-commands/${key}`, accessToken);
      try { return parseCourierIncidentResult(value, key); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierIncidentHistory2: async (accessToken, tripId, params) => {
      const limit = params?.limit ?? 25;
      if (!deliveryUuid(tripId) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50
        || params?.afterSequence !== undefined && !incidentVersion(params.afterSequence)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const query = new URLSearchParams({ view: INCIDENT_HANDLING_VIEW, limit: String(limit) });
      if (params?.afterSequence !== undefined) query.set('afterSequence', String(params.afterSequence));
      const value = await getWithBearer<unknown>(`/api/v1/courier/trips/${tripId}/incidents?${query}`, accessToken);
      try { return parseCourierIncidentHistory2(value, tripId, limit, params?.afterSequence); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    reportCourierIncident2: async (accessToken, tripId, key, tripVersion, input) => {
      if (!deliveryUuid(tripId) || !deliveryUuid(key) || !incidentVersion(tripVersion) || !validIncidentInput(input)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const value = await postCourierCommand<unknown>(`/api/v1/courier/trips/${tripId}/incidents?view=${INCIDENT_HANDLING_VIEW}`, accessToken, key, `"i${tripVersion}"`, input);
      try {
        const result = parseCourierIncidentResult2(value, key, undefined, { tripVersion, input });
        if (!result.receipt.replayed && result.report.handlingPolicyStatus !== 'CONFIGURED') throw new Error();
        return result;
      }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierIncidentCommand2: async (accessToken, key) => {
      if (!deliveryUuid(key)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const value = await getWithBearer<unknown>(`/api/v1/courier/incident-commands/${key}?view=${INCIDENT_HANDLING_VIEW}`, accessToken);
      try { return parseCourierIncidentResult2(value, key); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierIncidentHandling: async (accessToken, tripId, report) => {
      if (!deliveryUuid(tripId)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      try { parseCourierIncidentReport2(report); if (report.tripId !== tripId || report.handlingPolicyStatus !== 'CONFIGURED') throw new Error(); }
      catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
      const value = await getWithBearer<unknown>(`/api/v1/courier/trips/${tripId}/incidents/${report.reportId}/handling?view=${INCIDENT_HANDLING_VIEW}`, accessToken);
      try { return parseCourierIncidentOwnHandling(value, report); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    activate: (body) => postJson<void>('/api/v1/courier-auth/activation', body, 204),
    login: (body) => postJson<NativeSession>('/api/v1/courier-auth/login', body, 200),
    refresh: (body) => postJson<NativeSession>('/api/v1/courier-auth/refresh', body, 200),
    logout: (body) => postJson<void>('/api/v1/courier-auth/logout', body, 204),
    getMe: (accessToken) => getWithBearer<CourierSubject>('/api/v1/courier-auth/me', accessToken),
    requestRecovery: (body) => postJson<void>('/api/v1/courier-auth/recovery', body, 202),
    confirmRecovery: (body) => postJson<void>('/api/v1/courier-auth/recovery/confirm', body, 204),
    getSites: (accessToken) => getWithBearer<CourierSitesResponse>('/api/v1/courier/sites', accessToken),
    reserveCourierPod: async (accessToken, reference, key, completionVersion, content) => {
      if (!validCompletionReference(reference) || !deliveryUuid(key) || completionVersion !== 1 || !validPodContent(content)) throw new CourierApiError({status:400,code:'VALIDATION_FAILED'});
      const value = await postCourierCommand<unknown>(`/api/v1/courier/delivery-assignments/${reference.assignmentId}/parcels/${reference.parcelId}/pod-reservations`,accessToken,key,'"1"',
        {shipmentId:reference.shipmentId,assignmentVersion:reference.assignmentVersion,...content});
      try { return parseCourierPodReservation(value,key); } catch { throw new CourierApiError({status:502,code:'INVALID_RESPONSE'}); }
    },
    uploadCourierPod: async (accessToken, reference, key, completionVersion, podId, mime, bytes) => {
      if (!validCompletionReference(reference) || !deliveryUuid(key) || completionVersion !== 1 || !deliveryUuid(podId)
        || !['image/jpeg','image/png'].includes(mime) || !(bytes instanceof Uint8Array) || bytes.byteLength < 1 || bytes.byteLength > MAX_POD_PHOTO_BYTES)
        throw new CourierApiError({status:400,code:'VALIDATION_FAILED'});
      const body = new Uint8Array(bytes);
      try {
        const response = await fetchFn(`${baseUrl}/api/v1/courier/delivery-assignments/${reference.assignmentId}/parcels/${reference.parcelId}/pod/${podId}`,{
          method:'PUT',credentials:'omit',headers:{Accept:'application/json','Content-Type':mime,Authorization:`Bearer ${accessToken}`,'Cache-Control':'no-store','Idempotency-Key':key,'If-Match':'"1"'},body:body.buffer});
        if (response.status !== 200) throw await parseRejectedError(response);
        try { return parseCourierAcceptedPod(await response.json(),key,podId); } catch { throw new CourierApiError({status:502,code:'INVALID_RESPONSE'}); }
      } finally { body.fill(0); }
    },
    getCourierCodDetail: async (accessToken, query, actor, station) => {
      const { selected, release, details } = query;
      if (query.origin !== baseUrl || actor !== release.load.courierId || station !== release.load.siteId)
        throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
      if (!validCompletionReference(selected) || !release.completed
        || selected.assignmentId !== release.load.reference.assignmentId
        || selected.assignmentVersion !== release.load.reference.assignmentVersion
        || !release.load.items.some(({ binding }) => binding.shipmentId === selected.shipmentId && binding.parcelId === selected.parcelId))
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const { assignmentId, assignmentVersion, shipmentId } = selected;
      const url = `${baseUrl}/api/v1/courier/delivery-assignments/${assignmentId}/shipments/${shipmentId}/cod?assignmentVersion=${assignmentVersion}`;
      const { body, headers } = await protectedResponse(url, {
        method: 'GET', headers: { Accept: 'application/json', Authorization: `Bearer ${accessToken}`, 'Cache-Control': 'no-store' },
      });
      try {
        const parsed = parseCourierCodDetail(body, headers, release, actor, station, shipmentId, details);
        if (parsed.pending.delivery.assignment.id !== assignmentId
          || parsed.pending.delivery.assignment.version !== assignmentVersion
          || !parsed.pending.terms.bookedParcelIds.includes(selected.parcelId)) throw new Error();
        return { body, headers, state: parsed.state };
      } catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    collectCourierCod: (token, lookup, actor, station) => codCommand(token, lookup, actor, station, false),
    recoverCourierCodReceipt: (token, lookup, actor, station) => codCommand(token, lookup, actor, station, true),
    recoverStoredCodReceipt: async (token, origin, request) => {
      if (origin !== baseUrl) throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
      return sendCod(token, request, true);
    },
    completeCourierDelivery: async (accessToken, reference, key, completionVersion, input) => {
      if (!validCompletionReference(reference) || !deliveryUuid(key) || completionVersion !== 1 || !input || Object.keys(input).length !== 2
        || !deliveryUuid(input.podId) || input.delivered !== true) throw new CourierApiError({status:400,code:'VALIDATION_FAILED'});
      const value = await postCourierCommand<unknown>(`/api/v1/courier/delivery-assignments/${reference.assignmentId}/parcels/${reference.parcelId}/delivered`,accessToken,key,'"1"',
        {shipmentId:reference.shipmentId,assignmentVersion:reference.assignmentVersion,podId:input.podId,delivered:true});
      try { return parseCourierCompletedDelivery(value,key,reference,input.podId); } catch { throw new CourierApiError({status:502,code:'INVALID_RESPONSE'}); }
    },
    getCourierDestination: async (accessToken, reference) => {
      if (!validCompletionReference(reference)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const query = new URLSearchParams({
        shipmentId: reference.shipmentId, assignmentVersion: String(reference.assignmentVersion), view: 'destination',
      });
      const value = await getWithBearer<unknown>(`/api/v1/courier/delivery-assignments/${reference.assignmentId}/parcels/${reference.parcelId}/delivery?${query}`, accessToken);
      try { return parseCourierDestination(value, reference); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierDeliveryCompletion: async (accessToken, reference) => {
      if (!validCompletionReference(reference)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const query = new URLSearchParams({ shipmentId: reference.shipmentId, assignmentVersion: String(reference.assignmentVersion) });
      const value = await getWithBearer<unknown>(`/api/v1/courier/delivery-assignments/${reference.assignmentId}/parcels/${reference.parcelId}/delivery?${query}`, accessToken);
      try { return parseCourierCompletionDetail(value, reference); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierDeliveryRelease: async (accessToken, assignmentId) => {
      if (!deliveryUuid(assignmentId)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const value = await getWithBearer<unknown>(`/api/v1/courier/delivery-assignments/${assignmentId}/release`, accessToken);
      try { return parseCourierReleaseWorkspace(value, assignmentId); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    commandCourierDeliveryRelease: async (accessToken, reference, key, input) => {
      if (!deliveryUuid(reference.assignmentId) || !releaseVersion(reference.assignmentVersion) || !deliveryUuid(key) || !validReleaseInput(input)) {
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      }
      const path = `/api/v1/courier/delivery-assignments/${reference.assignmentId}/release/${input.operation === 'SCAN' ? 'scans' : 'confirm'}`;
      const value = await postCourierCommand<unknown>(path, accessToken, key, `"${reference.assignmentVersion}"`, input.body);
      try { return parseCourierReleaseResult(value, reference, key, input); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    commandCourierPickup: async (accessToken, lookup, input) => {
      let ref: PickupLookup, command: PickupCommand;
      try { ref = pickupLookup(lookup); command = pickupCommand(ref, input); }
      catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
      const suffix = { SCAN: 'scans', COLLECT: 'confirm', FAIL: 'failures' }[command.kind];
      const path = `/api/v1/courier/pickup-assignments/${ref.assignmentId}/${suffix}`;
      return postCourierCommand(path, accessToken, ref.operationKey, `"${ref.assignmentVersion}"`, command.body,
        response => pickupReceipt(response, ref), 'pickup-write');
    },
    recoverCourierPickup: async (accessToken, lookup) => {
      let ref: PickupLookup;
      try { ref = pickupLookup(lookup); }
      catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
      const path = `/api/v1/courier/pickup-assignments/${ref.assignmentId}/commands/${ref.operationKey}`;
        return pickupReceipt(await getWithBearerResponse(path, accessToken, 'pickup-lookup'), ref);
    },
    getPickupTeam: async (accessToken, stationId) => {
      if (!deliveryUuid(stationId)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const response = await getWithBearerResponse(`/api/v1/courier/pickup-team?stationId=${stationId}`, accessToken);
      try {
        requirePickupHeaders(response);
        return parsePickupTeam(await response.json());
      } catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierPickupHandovers: async (accessToken, stationId, state, limit, after) => {
      if (!validHandoverQuery(stationId, state, limit, after))
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const query = new URLSearchParams({ stationId, state, limit: String(limit) });
      if (after) query.set('after', after);
      const response = await getWithBearerResponse(`/api/v1/courier/pickup-assignments/handovers?${query}`, accessToken);
      try {
        requirePickupHeaders(response);
        return parsePickupHandovers(await response.json(), stationId, state, limit, after);
      } catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierPickupAssignments: async (accessToken, after, limit = 25) => {
      if (!validPickupCursor(after, limit)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const query = new URLSearchParams({ limit: String(limit) });
      if (after !== undefined) query.set('after', after);
      const response = await readWithNetworkStatus(`/api/v1/courier/pickup-assignments?${query}`, accessToken);
      try {
        requirePickupHeaders(response);
        return parsePickupPage(await response.json(), limit, after);
      } catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierPickupDetail: async (accessToken, selection) => {
      if (!validPickupSelection(selection)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const expected = { ...selection, slot: { ...selection.slot } };
      const response = await getWithBearerResponse(`/api/v1/courier/pickup-assignments/${expected.assignmentId}`, accessToken, 'pickup-detail');
      try {
        requirePickupHeaders(response, expected.assignmentVersion);
        return parsePickupDetail(await response.json(), expected);
      } catch {
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      }
    },
    getCourierDeliveryAssignments: async (accessToken, params) => {
      const limit = params?.limit ?? 25;
      if (!Number.isSafeInteger(limit) || limit < 1 || limit > 50 || params?.after !== undefined && !deliveryUuid(params.after)) {
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      }
      const query = new URLSearchParams({ limit: String(limit) });
      if (params?.after) query.set('after', params.after);
      const body = await getWithBearer<unknown>(`/api/v1/courier/delivery-assignments?${query}`, accessToken);
      try { return parseCourierDeliveryPage(body, limit, params?.after); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierDeliveryLoad: async (accessToken, assignmentId) => {
      if (!deliveryUuid(assignmentId)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const body = await getWithBearer<unknown>(`/api/v1/courier/delivery-assignments/${assignmentId}`, accessToken);
      try { return parseCourierDeliveryLoad(body, assignmentId); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierHandovers: async (accessToken, params) => {
      const query = new URLSearchParams();
      if (config.handoverRoutingV2) {
        const limit = params?.limit ?? 25;
        if (!incidentVersion(limit) || limit > 50 || params?.after !== undefined && !deliveryUuid(params.after)) {
          throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
        }
        query.set('view', 'ROUTING_2');
        query.set('limit', String(limit));
        if (params?.after !== undefined) query.set('after', params.after);
        const { value } = await readHandover(`/api/v1/courier/handovers?${query}`, accessToken);
        try { return parseCourierRoutedHandoverPage(value, limit, params?.after); }
        catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
      }
      if (params?.after) query.set('after', params.after);
      if (params?.limit !== undefined) query.set('limit', String(params.limit));
      const suffix = query.size > 0 ? `?${query.toString()}` : '';
      return getWithBearer<CourierLinehaulTripPage>(
        `/api/v1/courier/handovers${suffix}`,
        accessToken,
      );
    },
    getCourierTransportTrips: async (accessToken, params) => {
      const query = new URLSearchParams({ view: config.transportRoutingV2 ? 'TRANSPORT_ROUTING_2' : 'TRANSPORT_1' });
      if (params?.after) query.set('after', params.after);
      if (params?.limit !== undefined) query.set('limit', String(params.limit));
      const path = `/api/v1/courier/trips?${query.toString()}`;
      if (!config.transportRoutingV2) return getWithBearer<CourierLinehaulTransportTripPage>(path, accessToken);
      const limit = params?.limit ?? 25;
      if (!incidentVersion(limit) || limit > 50 || params?.after !== undefined && !deliveryUuid(params.after)) {
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      }
      query.set('limit', String(limit));
      const value = await getWithBearer<unknown>(`/api/v1/courier/trips?${query}`, accessToken);
      try { return parseCourierRoutedTransportPage(value, limit, params?.after); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    },
    getCourierHandover: getCourierWorkspace,
    getCourierTransportWorkspace,
    scanCourierHandover: (accessToken, tripId, idempotencyKey, etag, body) =>
      postHandover(accessToken, tripId, idempotencyKey, etag, body, 'scans'),
    confirmCourierHandover: (accessToken, tripId, idempotencyKey, etag, body) =>
      postHandover(accessToken, tripId, idempotencyKey, etag, body, 'confirmations'),
    departCourierTrip: (accessToken, tripId, idempotencyKey, etag, body) =>
      postTransport(accessToken, tripId, idempotencyKey, etag, body, 'departures'),
    arriveCourierTrip: (accessToken, tripId, idempotencyKey, etag, body) =>
      postTransport(accessToken, tripId, idempotencyKey, etag, body, 'arrivals'),
    getCourierTransportCommand: (accessToken, originalKey, view) =>
      getWithBearer<CourierLinehaulTransportResult>(
        `/api/v1/courier/transport-commands/${encodeURIComponent(originalKey)}${view === 'ROUTING_2' ? '?view=ROUTING_2' : ''}`,
        accessToken,
      ),
    getCourierLinehaulCommand: (accessToken, originalKey, view) =>
      getWithBearer<CourierLinehaulResult>(
        `/api/v1/courier/linehaul-commands/${encodeURIComponent(originalKey)}${view === 'ROUTING_2' ? '?view=ROUTING_2' : ''}`,
        accessToken,
      ),
  };
}
