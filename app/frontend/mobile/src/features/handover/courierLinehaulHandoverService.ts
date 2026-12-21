import * as Crypto from 'expo-crypto';

import {
  CourierApiError,
  type CourierLinehaulConfirmRequest,
  type CourierLinehaulResult,
  type CourierLinehaulScanRequest,
  type CourierLinehaulTransportRequest,
  type CourierLinehaulTransportTripPage,
  type CourierLinehaulTransportResult,
  type CourierLinehaulTransportWorkspace,
  type CourierLinehaulTripPage,
  type CourierLinehaulWorkspace,
  type CourierNativeApiClient,
} from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager } from '../auth/courierAuthSession';
import type {
  CourierLinehaulOperationStore,
  PendingCourierLinehaulOperation,
} from '../../platform/secure-storage/courierLinehaulOperationStorage';
import {
  parseCourierRoutedTransportWorkspace,
  validCourierRouteReference,
  type CourierRouteReference,
} from '../transport/courierTransportRouting';
import { parseCourierRoutedHandoverWorkspace } from './courierHandoverRouting';

const COURIER_HANDOVER_OPERATIONS = {
  SCAN: 'HANDOVER_COURIER_SCAN',
  CONFIRM: 'HANDOVER_COURIER_CONFIRM',
} as const;

const COURIER_TRANSPORT_OPERATIONS = {
  DEPART: 'TRANSPORT_DEPART',
  ARRIVE: 'TRANSPORT_ARRIVE',
} as const;

function requireAssignedDriver(
  trip: { assignment: { driverId: string } },
  accountId: string | null,
): void {
  if (!accountId || trip?.assignment?.driverId !== accountId) {
    throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
  }
}

function expectedReceiptOperation(
  operation: Extract<PendingCourierLinehaulOperation, { kind: 'SCAN' | 'CONFIRM' }>,
): (typeof COURIER_HANDOVER_OPERATIONS)[typeof operation.kind] {
  return COURIER_HANDOVER_OPERATIONS[operation.kind];
}

function expectedTransportReceiptOperation(
  operation: Extract<PendingCourierLinehaulOperation, { kind: 'DEPART' | 'ARRIVE' }>,
): (typeof COURIER_TRANSPORT_OPERATIONS)[typeof operation.kind] {
  return COURIER_TRANSPORT_OPERATIONS[operation.kind];
}

function assertOperationResult(
  result: CourierLinehaulResult,
  operation: Extract<PendingCourierLinehaulOperation, { kind: 'SCAN' | 'CONFIRM' }>,
): void {
  requireAssignedDriver(result?.workspace?.trip, operation.accountId);
  if (
    result.workspace.trip.id !== operation.tripId ||
    result.receipt.targetId !== operation.tripId ||
    result.receipt.operation !== expectedReceiptOperation(operation)
  ) {
    throw new CourierApiError({
      status: 502,
      code: 'INVALID_RESPONSE',
      message: 'Handover response does not match the pending Courier operation.',
    });
  }
  const routing = operation.body.routing;
  if (routing) {
    try {
      const workspace = parseCourierRoutedHandoverWorkspace(result.workspace, operation.tripId);
      const scanned = operation.kind === 'SCAN' && (operation.body.kind === 'SEAL'
        ? workspace.scans.sealVerified && operation.body.value === workspace.trip.seal.id
        : workspace.trip.items.some(item => item.barcode === operation.body.value
          && workspace.scans.parcelIds.includes(item.parcelId)));
      // Only the original confirmation receipt proves the Driver's own scans.
      // The parser already checks that scan IDs are unique members of this load.
      const confirmed = workspace.driverConfirmed && workspace.scans.sealVerified
        && workspace.scans.parcelIds.length === workspace.trip.items.length;
      if (!(operation.kind === 'CONFIRM' ? confirmed : scanned)
          || result.receipt.operationId !== operation.idempotencyKey || result.receipt.outcome !== 'COMMITTED'
          || typeof result.receipt.replayed !== 'boolean'
          || result.receipt.committedVersion !== Number(operation.etag.slice(2, -1))
          || result.receipt.committedVersion !== workspace.trip.version
          || workspace.effectiveRoute.routeVersion !== routing.routeVersion
          || workspace.effectiveRoute.routeRevisionId !== routing.routeRevisionId) throw new Error('ROUTE_RECEIPT_MISMATCH');
    } catch {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
  }
}

function assertTransportOperationResult(
  result: CourierLinehaulTransportResult,
  operation: Extract<PendingCourierLinehaulOperation, { kind: 'DEPART' | 'ARRIVE' }>,
): void {
  requireAssignedDriver(result?.workspace?.trip, operation.accountId);
  const routing = operation.body.routing;
  if (
    !result ||
    !result.workspace ||
    !result.workspace.trip ||
    !result.receipt ||
    result.workspace.trip.id !== operation.tripId ||
    result.workspace.schemaVersion !== (routing ? 'LINEHAUL_TRANSPORT_ROUTING_2' : 'LINEHAUL_TRANSPORT_1') ||
    result.receipt.targetId !== operation.tripId ||
    result.receipt.operation !== expectedTransportReceiptOperation(operation) ||
    result.receipt.outcome !== 'COMMITTED' ||
    result.receipt.committedVersion !== result.workspace.trip.version
  ) {
    throw new CourierApiError({
      status: 502,
      code: 'INVALID_RESPONSE',
      message: 'Transport response does not match the pending Courier operation.',
    });
  }
  if (routing) {
    try {
      const workspace = parseCourierRoutedTransportWorkspace(result.workspace, operation.tripId);
      const eventRoute = operation.kind === 'DEPART' ? workspace.departureRoute : workspace.arrivalRoute;
      const state = operation.kind === 'DEPART' ? 'IN_TRANSIT' : 'ARRIVED';
      if (!eventRoute || workspace.trip.state !== state || result.receipt.operationId !== operation.idempotencyKey
          || typeof result.receipt.replayed !== 'boolean'
          || result.receipt.committedVersion !== Number(operation.etag.slice(2, -1)) + 1
          || eventRoute.routeVersion !== routing.routeVersion || eventRoute.routeRevisionId !== routing.routeRevisionId
          || workspace.effectiveRoute.routeVersion !== routing.routeVersion
          || workspace.effectiveRoute.routeRevisionId !== routing.routeRevisionId) throw new Error('ROUTE_RECEIPT_MISMATCH');
    } catch {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
  }
}

export class CourierLinehaulHandoverService {
  private readonly api: CourierNativeApiClient;
  private readonly sessionManager: CourierAuthSessionManager;
  private readonly operationStore: CourierLinehaulOperationStore;
  private readonly createOperationKey: () => string;
  private operationRunning = false;

  constructor(params: {
    api: CourierNativeApiClient;
    sessionManager: CourierAuthSessionManager;
    operationStore: CourierLinehaulOperationStore;
    createOperationKey?: () => string;
  }) {
    this.api = params.api;
    this.sessionManager = params.sessionManager;
    this.operationStore = params.operationStore;
    this.createOperationKey = params.createOperationKey ?? Crypto.randomUUID;
  }

  async listHandovers(params?: { after?: string; limit?: number }): Promise<CourierLinehaulTripPage> {
    const page = await this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierHandovers(accessToken, params),
    );
    const { accountId } = this.sessionManager.getSnapshot();
    for (const trip of page.items) requireAssignedDriver(trip, accountId);
    return page;
  }

  async listTransportTrips(
    params?: { after?: string; limit?: number },
  ): Promise<CourierLinehaulTransportTripPage> {
    const page = await this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierTransportTrips(accessToken, params),
    );
    const { accountId } = this.sessionManager.getSnapshot();
    for (const trip of page.items) requireAssignedDriver(trip, accountId);
    return page;
  }

  async getHandover(
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulWorkspace; etag: string }> {
    const result = await this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierHandover(accessToken, tripId),
    );
    requireAssignedDriver(result.workspace.trip, this.sessionManager.getSnapshot().accountId);
    return result;
  }

  async getTransportWorkspace(
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulTransportWorkspace; etag: string }> {
    const result = await this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierTransportWorkspace(accessToken, tripId),
    );
    requireAssignedDriver(result.workspace.trip, this.sessionManager.getSnapshot().accountId);
    return result;
  }

  async scan(
    accountId: string,
    tripId: string,
    etag: string,
    body: CourierLinehaulScanRequest,
  ): Promise<CourierLinehaulResult> {
    const operation: PendingCourierLinehaulOperation = {
      kind: 'SCAN',
      accountId,
      tripId,
      etag,
      idempotencyKey: this.createOperationKey().toLowerCase(),
      ...this.routeOrigin(body.routing),
      body,
    };
    return this.withOperationLock(() => this.submit(operation));
  }

  async confirm(
    accountId: string,
    tripId: string,
    etag: string,
    body: CourierLinehaulConfirmRequest,
  ): Promise<CourierLinehaulResult> {
    const operation: PendingCourierLinehaulOperation = {
      kind: 'CONFIRM',
      accountId,
      tripId,
      etag,
      idempotencyKey: this.createOperationKey().toLowerCase(),
      ...this.routeOrigin(body.routing),
      body,
    };
    return this.withOperationLock(() => this.submit(operation));
  }

  depart(
    accountId: string,
    tripId: string,
    etag: string,
    routing?: CourierRouteReference,
  ): Promise<CourierLinehaulTransportResult> {
    return this.withOperationLock(() => this.submitTransport({
      kind: 'DEPART',
      accountId,
      tripId,
      idempotencyKey: this.createOperationKey().toLowerCase(),
      etag,
      ...this.routeIntent(routing),
    }));
  }

  arrive(
    accountId: string,
    tripId: string,
    etag: string,
    routing?: CourierRouteReference,
  ): Promise<CourierLinehaulTransportResult> {
    return this.withOperationLock(() => this.submitTransport({
      kind: 'ARRIVE',
      accountId,
      tripId,
      idempotencyKey: this.createOperationKey().toLowerCase(),
      etag,
      ...this.routeIntent(routing),
    }));
  }

  private routeIntent(routing?: CourierRouteReference): { origin?: string; body: CourierLinehaulTransportRequest } {
    return routing ? { ...this.routeOrigin(routing), body: { routing: { ...routing } } } : { body: {} };
  }

  private routeOrigin(routing?: CourierRouteReference): { origin?: string } {
    if (!routing) return {};
    if (!this.api.origin || !validCourierRouteReference(routing)) {
      throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    }
    return { origin: this.api.origin };
  }

  private async withOperationLock<T>(work: () => Promise<T>): Promise<T> {
    if (this.operationRunning) throw new Error('LINEHAUL_PENDING_OPERATION_MUST_BE_RECOVERED');
    this.operationRunning = true;
    try {
      return await work();
    } finally {
      this.operationRunning = false;
    }
  }

  reconcilePending(accountId: string, retryRoutedUnknown = false): Promise<boolean> {
    return this.withOperationLock(() => this.reconcileStored(accountId, retryRoutedUnknown));
  }

  private async reconcileStored(accountId: string, retryRoutedUnknown: boolean): Promise<boolean> {
    // A second login can have the same account ID. Bind the retry to the session
    // that initiated it, before touching device storage or consulting the server.
    const requireCurrent = this.sessionManager.captureCurrentSession(accountId);
    const pending = await this.operationStore.getPending();
    requireCurrent();
    if (!pending) return false;
    if (pending.accountId !== accountId) {
      throw new Error('LINEHAUL_PENDING_OPERATION_OTHER_ACCOUNT');
    }

    const routing = pending.body.routing;
    if (routing && (!pending.origin || pending.origin !== this.api.origin)) {
      throw new Error('LINEHAUL_PENDING_OPERATION_OTHER_ORIGIN');
    }
    if (pending.kind === 'DEPART' || pending.kind === 'ARRIVE') {
      const result = await this.sessionManager.runAuthenticated(async (accessToken) => {
        requireCurrent();
        try {
          return await (routing
            ? this.api.getCourierTransportCommand(accessToken, pending.idempotencyKey, 'ROUTING_2')
            : this.api.getCourierTransportCommand(accessToken, pending.idempotencyKey));
        } catch (error) {
          if (!(error instanceof CourierApiError) || error.status !== 404) throw error;
          requireCurrent();
          if (routing) {
            const current = await this.api.getCourierTransportWorkspace(accessToken, pending.tripId);
            requireCurrent();
            const route = current.workspace.schemaVersion === 'LINEHAUL_TRANSPORT_ROUTING_2'
              ? current.workspace.effectiveRoute : null;
            const allowed = pending.kind === 'DEPART' ? current.workspace.canDepart : current.workspace.canArrive;
            if (!route || current.workspace.trip.assignment.driverId !== accountId || current.etag !== pending.etag || !allowed
                || route.routeVersion !== routing.routeVersion || route.routeRevisionId !== routing.routeRevisionId) {
              throw new CourierApiError({ status: 412, code: 'PRECONDITION_STALE' });
            }
            if (!retryRoutedUnknown) throw new Error('LINEHAUL_ORIGINAL_OPERATION_UNKNOWN');
          }
          return this.submitTransportStored(accessToken, pending);
        }
      });
      assertTransportOperationResult(result, pending);
    } else {
      const handoverOperation = pending;
      const result = await this.sessionManager.runAuthenticated(async (accessToken) => {
        requireCurrent();
        try {
          return await (routing
            ? this.api.getCourierLinehaulCommand(accessToken, pending.idempotencyKey, 'ROUTING_2')
            : this.api.getCourierLinehaulCommand(accessToken, pending.idempotencyKey));
        } catch (error) {
          if (!(error instanceof CourierApiError) || error.status !== 404) throw error;
          requireCurrent();
          if (routing) {
            const { workspace, etag } = await this.api.getCourierHandover(accessToken, pending.tripId);
            requireCurrent();
            const route = workspace.effectiveRoute;
            if (workspace.schemaVersion !== 'LINEHAUL_HANDOVER_ROUTING_2' || !route || etag !== pending.etag
                || workspace.trip.assignment.driverId !== accountId
                || !workspace.canHandover || workspace.driverConfirmed || workspace.trip.state !== 'ASSIGNED'
                || route.routeVersion !== routing.routeVersion || route.routeRevisionId !== routing.routeRevisionId) {
              throw new CourierApiError({ status: 412, code: 'PRECONDITION_STALE' });
            }
            if (!retryRoutedUnknown) throw new Error('LINEHAUL_ORIGINAL_OPERATION_UNKNOWN');
          }
          return this.submitStored(accessToken, handoverOperation);
        }
      });
      assertOperationResult(result, handoverOperation);
    }
    requireCurrent();
    await this.operationStore.clearPending();
    return true;
  }

  private async submit(
    operation: Extract<PendingCourierLinehaulOperation, { kind: 'SCAN' | 'CONFIRM' }>,
  ): Promise<CourierLinehaulResult> {
    const requireCurrent = this.sessionManager.captureCurrentSession(operation.accountId);
    const pending = await this.operationStore.getPending();
    if (pending) {
      throw new Error('LINEHAUL_PENDING_OPERATION_MUST_BE_RECOVERED');
    }

    requireCurrent();
    await this.operationStore.setPending(operation);
    requireCurrent();
    const result = await this.sessionManager.runAuthenticated((accessToken) => {
      requireCurrent();
      return this.submitStored(accessToken, operation);
    });
    assertOperationResult(result, operation);
    requireCurrent();
    await this.operationStore.clearPending();
    return result;
  }

  private async submitTransport(
    operation: Extract<PendingCourierLinehaulOperation, { kind: 'DEPART' | 'ARRIVE' }>,
  ): Promise<CourierLinehaulTransportResult> {
    const requireCurrent = this.sessionManager.captureCurrentSession(operation.accountId);
    const pending = await this.operationStore.getPending();
    if (pending) throw new Error('LINEHAUL_PENDING_OPERATION_MUST_BE_RECOVERED');

    requireCurrent();
    await this.operationStore.setPending(operation);
    requireCurrent();
    const result = await this.sessionManager.runAuthenticated((accessToken) => {
      requireCurrent();
      return this.submitTransportStored(accessToken, operation);
    });
    assertTransportOperationResult(result, operation);
    requireCurrent();
    await this.operationStore.clearPending();
    return result;
  }

  private submitStored(
    accessToken: string,
    operation: Extract<PendingCourierLinehaulOperation, { kind: 'SCAN' | 'CONFIRM' }>,
  ): Promise<CourierLinehaulResult> {
    if (operation.kind === 'SCAN') {
      return this.api.scanCourierHandover(
        accessToken,
        operation.tripId,
        operation.idempotencyKey,
        operation.etag,
        operation.body,
      );
    }
    return this.api.confirmCourierHandover(
      accessToken,
      operation.tripId,
      operation.idempotencyKey,
      operation.etag,
      operation.body,
    );
  }

  private submitTransportStored(
    accessToken: string,
    operation: Extract<PendingCourierLinehaulOperation, { kind: 'DEPART' | 'ARRIVE' }>,
  ): Promise<CourierLinehaulTransportResult> {
    if (operation.kind === 'DEPART') {
      return this.api.departCourierTrip(
        accessToken,
        operation.tripId,
        operation.idempotencyKey,
        operation.etag,
        operation.body,
      );
    }
    return this.api.arriveCourierTrip(
      accessToken,
      operation.tripId,
      operation.idempotencyKey,
      operation.etag,
      operation.body,
    );
  }
}
