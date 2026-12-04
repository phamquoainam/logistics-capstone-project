import * as Crypto from 'expo-crypto';

import {
  CourierApiError,
  type CourierLinehaulConfirmRequest,
  type CourierLinehaulResult,
  type CourierLinehaulScanRequest,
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

function expectedReceiptOperation(
  operation: PendingCourierLinehaulOperation,
): (typeof COURIER_HANDOVER_OPERATIONS)[PendingCourierLinehaulOperation['kind']] {
  return COURIER_HANDOVER_OPERATIONS[operation.kind];
}

function assertOperationResult(
  result: CourierLinehaulResult,
  operation: PendingCourierLinehaulOperation,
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

  getHandover(
    tripId: string,
  ): Promise<{ workspace: CourierLinehaulWorkspace; etag: string }> {
    return this.sessionManager.runAuthenticated((accessToken) =>
      this.api.getCourierHandover(accessToken, tripId),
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

  async reconcilePending(accountId: string): Promise<boolean> {
    const pending = await this.operationStore.getPending();
    if (!pending) return false;
    if (pending.accountId !== accountId) {
      throw new Error('LINEHAUL_PENDING_OPERATION_OTHER_ACCOUNT');
    }

    const result = await this.sessionManager.runAuthenticated(async (accessToken) => {
      try {
        return await this.api.getCourierLinehaulCommand(
          accessToken,
          pending.idempotencyKey,
        );
      } catch (error) {
        if (!(error instanceof CourierApiError) || error.status !== 404) {
          throw error;
        }
        return this.submitStored(accessToken, pending);
      }
    });

    assertOperationResult(result, pending);
    await this.operationStore.clearPending();
    return true;
  }

  private async submit(
    operation: PendingCourierLinehaulOperation,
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

  private submitStored(
    accessToken: string,
    operation: PendingCourierLinehaulOperation,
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
}
