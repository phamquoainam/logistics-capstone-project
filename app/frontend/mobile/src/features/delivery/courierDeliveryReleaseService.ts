import * as Crypto from 'expo-crypto';
import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierDeliveryReleaseStore, PendingCourierDeliveryRelease } from '../../platform/secure-storage/courierDeliveryReleaseStorage';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import type { CourierReleaseWorkspace, CourierReleaseInput, CourierReleaseResult } from './courierDeliveryRelease';
import type { CourierDeliveryLoad } from './courierDeliveryAssignments';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;
const scope = (snapshot: CourierAuthSnapshot) => JSON.stringify([snapshot.status, snapshot.accountId, snapshot.subject?.securityVersion,
  snapshot.sites.map(site => [site.id, site.version]).sort()]);

export class CourierDeliveryReleaseService {
  private generation = 0;
  private observed: string;
  private unsubscribe?: () => void;
  private writing = false;
  constructor(private readonly api: CourierNativeApiClient, private readonly session: Session,
    private readonly store: CourierDeliveryReleaseStore, private readonly key = Crypto.randomUUID) {
    this.observed = scope(session.getSnapshot());
  }
  dispose(): void { this.generation++; this.unsubscribe?.(); this.unsubscribe = undefined; }
  private current(): CourierAuthSnapshot {
    if (!this.unsubscribe) {
      this.observed = scope(this.session.getSnapshot());
      this.unsubscribe = this.session.subscribe(value => { const next = scope(value); if (next !== this.observed) { this.observed = next; this.generation++; } });
    }
    const snapshot = this.session.getSnapshot();
    if (snapshot.status !== 'AUTHENTICATED' || !snapshot.accountId || snapshot.subject?.accountId !== snapshot.accountId) throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    return snapshot;
  }
  private async authorized<T>(request: (token: string) => Promise<T>): Promise<T> {
    const captured = this.current(), generation = this.generation;
    const value = await this.session.runAuthenticated(async token => {
      if (generation !== this.generation || scope(captured) !== scope(this.current())) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
      try { return await request(token); }
      catch (failure) {
        if (failure instanceof CourierApiError && failure.status === 403 && failure.code === 'AUTHORITY_REQUIRED') throw new CourierApiError({ status: 403, code: 'DELIVERY_RELEASE_FORBIDDEN' });
        throw failure;
      }
    });
    if (generation !== this.generation || scope(captured) !== scope(this.current())) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
    return value;
  }
  private own(workspace: CourierReleaseWorkspace): void {
    const snapshot = this.current();
    if (workspace.side !== 'COURIER' || workspace.load.courierId !== snapshot.accountId || !snapshot.sites.some(site => site.id === workspace.load.siteId)) throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
  }
  async detail(assignmentId: string): Promise<CourierReleaseWorkspace> {
    const value = await this.authorized(token => this.api.getCourierDeliveryRelease ? this.api.getCourierDeliveryRelease(token, assignmentId)
      : Promise.reject(new CourierApiError({ status: 503, code: 'RELEASE_UNAVAILABLE' })));
    this.own(value); return value;
  }
  /** Immutable labels are consumed from the actual assignment owner, never derived as proof. */
  async labels(workspace: CourierReleaseWorkspace): Promise<CourierDeliveryLoad> {
    const value = await this.authorized(token => this.api.getCourierDeliveryLoad ? this.api.getCourierDeliveryLoad(token, workspace.load.reference.assignmentId)
      : Promise.reject(new CourierApiError({ status: 503, code: 'ASSIGNMENT_UNAVAILABLE' })));
    this.own(workspace);
    const assignment = value.assignment;
    if (assignment.id !== workspace.load.reference.assignmentId || assignment.version !== workspace.load.reference.assignmentVersion
      || assignment.siteId !== workspace.load.siteId || assignment.courierId !== workspace.load.courierId
      || assignment.items.length !== workspace.load.items.length || assignment.items.some((item, index) => {
        const current = workspace.load.items[index];
        return item.binding.parcelId !== current.binding.parcelId || item.binding.shipmentId !== current.binding.shipmentId || item.custodyVersion !== current.custodyVersion;
      })) throw new CourierApiError({ status: 412, code: 'PRECONDITION_STALE' });
    return value;
  }
  async pending(): Promise<PendingCourierDeliveryRelease | null> {
    const snapshot = this.current(), generation = this.generation, value = await this.store.getPending();
    if (generation !== this.generation || scope(snapshot) !== scope(this.current())) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
    if (value && value.accountId !== snapshot.accountId) throw new Error('DELIVERY_RELEASE_PENDING_OTHER_ACCOUNT');
    return value;
  }
  async command(workspace: CourierReleaseWorkspace, input: CourierReleaseInput): Promise<CourierReleaseResult> {
    if (this.writing) throw new Error('DELIVERY_RELEASE_OPERATION_BUSY');
    this.writing = true;
    try {
      this.own(workspace);
      const captured = this.current(), generation = this.generation;
      if (await this.pending()) throw new Error('DELIVERY_RELEASE_PENDING_MUST_BE_RECOVERED');
      if (workspace.completed || workspace.courierConfirmed || input.operation === 'CONFIRM' && !workspace.canConfirm
        || input.operation === 'SCAN' && (!workspace.load.items.some(item => item.binding.parcelId === input.body.parcelId && item.binding.shipmentId === input.body.shipmentId)
          || workspace.scans.parcelIds.includes(input.body.parcelId))) throw new CourierApiError({ status: 409, code: 'STATE_CONFLICT' });
      const operation: PendingCourierDeliveryRelease = { accountId: this.current().accountId!, reference: { ...workspace.load.reference }, idempotencyKey: this.key().toLowerCase(), input: JSON.parse(JSON.stringify(input)) as CourierReleaseInput };
      await this.store.setPending(operation);
      if (generation !== this.generation || scope(captured) !== scope(this.current())) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
      return await this.send(operation);
    } finally { this.writing = false; }
  }
  /** Explicit retry of the saved exact command. No new key, input or automatic blind retry. */
  async retry(): Promise<CourierReleaseResult> {
    if (this.writing) throw new Error('DELIVERY_RELEASE_OPERATION_BUSY');
    this.writing = true;
    try {
      const operation = await this.pending(); if (!operation) throw new Error('DELIVERY_RELEASE_NO_PENDING');
      return await this.send(operation);
    } finally { this.writing = false; }
  }
  private async send(operation: PendingCourierDeliveryRelease): Promise<CourierReleaseResult> {
    if (operation.accountId !== this.current().accountId) throw new Error('DELIVERY_RELEASE_PENDING_OTHER_ACCOUNT');
    try {
      const value = await this.authorized(token => this.api.commandCourierDeliveryRelease ? this.api.commandCourierDeliveryRelease(token, operation.reference, operation.idempotencyKey, operation.input)
        : Promise.reject(new CourierApiError({ status: 503, code: 'RELEASE_UNAVAILABLE' })));
      this.own(value.workspace);
      if (value.receipt.operationId !== operation.idempotencyKey || value.receipt.assignmentId !== operation.reference.assignmentId
        || value.receipt.assignmentVersion !== operation.reference.assignmentVersion || value.receipt.operation !== operation.input.operation) throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      await this.store.clearPending(); return value;
    } catch (failure) {
      if (failure instanceof CourierApiError && [400, 403, 404, 409, 412, 428].includes(failure.status)) await this.store.clearPending();
      throw failure;
    }
  }
}
