import * as Crypto from 'expo-crypto';

import {
  CourierApiError,
  type CourierLinehaulConfirmRequest,
  type CourierLinehaulResult,
  type CourierLinehaulScanRequest,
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

const COURIER_HANDOVER_OPERATIONS = {
  SCAN: 'HANDOVER_COURIER_SCAN',
  CONFIRM: 'HANDOVER_COURIER_CONFIRM',
} as const;

const COURIER_TRANSPORT_OPERATIONS = {
  DEPART: 'TRANSPORT_DEPART',
  ARRIVE: 'TRANSPORT_ARRIVE',
} as const;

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
}

function assertTransportOperationResult(
  result: CourierLinehaulTransportResult,
  operation: Extract<PendingCourierLinehaulOperation, { kind: 'DEPART' | 'ARRIVE' }>,
): void {
  if (
    !result ||
    !result.workspace ||
    !result.workspace.trip ||
    !result.receipt ||
    result.workspace.trip.id !== operation.tripId ||
    result.workspace.schemaVersion !== 'LINEHAUL_TRANSPORT_1' ||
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
}

export class CourierLinehaulHandoverService {
  private readonly api: CourierNativeApiClient;
  private readonly sessionManager: CourierAuthSessionManager;
  private readonly operationStore: CourierLinehaulOperationStore;
  private readonly createOperationKey: () => string;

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

  listHandovers(params?: { after?: string; limit?: number }): Promise<CourierLinehaulTripPage> {
    return this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierHandovers(accessToken, params),
    );
  }

  listTransportTrips(
    params?: { after?: string; limit?: number },
  ): Promise<CourierLinehaulTransportTripPage> {
    return this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierTransportTrips(accessToken, params),
    );
  }

  getHandover(
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulWorkspace; etag: string }> {
    return this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierHandover(accessToken, tripId),
    );
  }

  getTransportWorkspace(
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulTransportWorkspace; etag: string }> {
    return this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierTransportWorkspace(accessToken, tripId),
    );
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
      body,
    };
    return this.submit(operation);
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
      body,
    };
    return this.submit(operation);
  }

  depart(
    accountId: string,
    tripId: string,
    etag: string,
  ): Promise<CourierLinehaulTransportResult> {
    return this.submitTransport({
      kind: 'DEPART',
      accountId,
      tripId,
      idempotencyKey: this.createOperationKey().toLowerCase(),
      etag,
      body: {},
    });
  }

  arrive(
    accountId: string,
    tripId: string,
    etag: string,
  ): Promise<CourierLinehaulTransportResult> {
    return this.submitTransport({
      kind: 'ARRIVE',
      accountId,
      tripId,
      idempotencyKey: this.createOperationKey().toLowerCase(),
      etag,
      body: {},
    });
  }

  async reconcilePending(accountId: string): Promise<boolean> {
    const pending = await this.operationStore.getPending();
    if (!pending) return false;
    if (pending.accountId !== accountId) {
      throw new Error('LINEHAUL_PENDING_OPERATION_OTHER_ACCOUNT');
    }

    if (pending.kind === 'DEPART' || pending.kind === 'ARRIVE') {
      const result = await this.sessionManager.runAuthenticated(async (accessToken) => {
        try {
          return await this.api.getCourierTransportCommand(accessToken, pending.idempotencyKey);
        } catch (error) {
          if (!(error instanceof CourierApiError) || error.status !== 404) throw error;
          return this.submitTransportStored(accessToken, pending);
        }
      });
      assertTransportOperationResult(result, pending);
    } else {
      const handoverOperation = pending;
      const result = await this.sessionManager.runAuthenticated(async (accessToken) => {
        try {
          return await this.api.getCourierLinehaulCommand(
            accessToken,
            handoverOperation.idempotencyKey,
          );
        } catch (error) {
          if (!(error instanceof CourierApiError) || error.status !== 404) throw error;
          return this.submitStored(accessToken, handoverOperation);
        }
      });
      assertOperationResult(result, handoverOperation);
    }
    await this.operationStore.clearPending();
    return true;
  }

  private async submit(
    operation: Extract<PendingCourierLinehaulOperation, { kind: 'SCAN' | 'CONFIRM' }>,
  ): Promise<CourierLinehaulResult> {
    const pending = await this.operationStore.getPending();
    if (pending) {
      throw new Error('LINEHAUL_PENDING_OPERATION_MUST_BE_RECOVERED');
    }

    await this.operationStore.setPending(operation);
    const result = await this.sessionManager.runAuthenticated((accessToken) =>
      this.submitStored(accessToken, operation),
    );
    assertOperationResult(result, operation);
    await this.operationStore.clearPending();
    return result;
  }

  private async submitTransport(
    operation: Extract<PendingCourierLinehaulOperation, { kind: 'DEPART' | 'ARRIVE' }>,
  ): Promise<CourierLinehaulTransportResult> {
    const pending = await this.operationStore.getPending();
    if (pending) throw new Error('LINEHAUL_PENDING_OPERATION_MUST_BE_RECOVERED');

    await this.operationStore.setPending(operation);
    const result = await this.sessionManager.runAuthenticated((accessToken) =>
      this.submitTransportStored(accessToken, operation),
    );
    assertTransportOperationResult(result, operation);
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
