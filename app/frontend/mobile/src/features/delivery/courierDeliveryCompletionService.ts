import * as Crypto from 'expo-crypto';
import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import { completionOrigin, validPendingCompletion, type CourierCompletionStore, type PendingCourierCompletion } from '../../platform/secure-storage/courierCompletionStorage';
import type { CourierPodUploadFiles } from '../../platform/evidence/courierPodUploadFiles';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { canConfirmDelivery } from './courierDeliveryAssignmentService';
import { deliveryUuid, type CourierDeliveryLoad, type CourierDeliveryItem } from './courierDeliveryAssignments';
import { parseCourierDestination, type CourierDestination, sameCompletionReference, parseCourierCompletionDetail, parseCourierPodReservation, parseCourierAcceptedPod, parseCourierCompletedDelivery, validPodContent, type CourierCompletionDetail, type CourierCompletionReference } from './courierDeliveryCompletion';
import type { CapturedPodPhoto, PodPhotoScope } from './courierPodPhoto';

/** SecureStore round-trips this bounded JSON without rewriting it. Match the whole
 * command, including superseded requests, before treating a preview as recoverable. */
export function samePendingCompletion(a: PendingCourierCompletion | null, b: PendingCourierCompletion | null) {
  return JSON.stringify(a) === JSON.stringify(b);
}

/** These two local writes precede any reservation or upload for this photo. */
export class PodDraftSaveError extends Error {
  constructor(readonly staging: PendingCourierCompletion, cause: unknown) {
    super(cause instanceof Error ? cause.message : 'POD_DRAFT_SAVE_FAILED');
  }
}

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;
type Options = { store: CourierCompletionStore; files: CourierPodUploadFiles; origin: string; key?: () => string };
const scope = (value: CourierAuthSnapshot) => JSON.stringify([value.status,value.accountId,value.subject?.securityVersion,value.sites.map(site => [site.id,site.type,site.version,site.permissions]).sort()]);
/** Original requests survive remount/restart. Only current server facts establish
 * accepted POD or delivery; cache, journal, capture and retry do not establish it. */
export class CourierDeliveryCompletionService {
  private generation = 0;
  private observed: string;
  private stopped = false;
  private writing = false;
  private unsubscribe?: () => void;
  private readonly origin?: string;
  constructor(private readonly api: CourierNativeApiClient, private readonly session: Session, private readonly options?: Options) {
    this.observed = scope(session.getSnapshot()); this.origin = options ? completionOrigin(options.origin) : undefined;
  }
  dispose(): void { this.stopped = true; this.generation++; this.unsubscribe?.(); this.unsubscribe = undefined; }
  private current(): CourierAuthSnapshot {
    if (this.stopped) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
    if (!this.unsubscribe) {
      this.observed = scope(this.session.getSnapshot());
      this.unsubscribe = this.session.subscribe(value => { const next = scope(value); if (next !== this.observed) {this.observed = next; this.generation++;} });
    }
    const value = this.session.getSnapshot();
    if (value.status !== 'AUTHENTICATED' || !value.accountId || value.subject?.accountId !== value.accountId) throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    return value;
  }
  private own(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding']): CourierCompletionReference {
    const value = this.current(), assignment = load.assignment;
    // A reattempt keeps the parcel and shipment. Never let an older reference
    // supplied as a binding redirect the POD to the previous assignment.
    const { parcelId, shipmentId } = binding;
    if (assignment.state !== 'ASSIGNED' || assignment.courierId !== value.accountId || !value.sites.some(site => site.id === assignment.siteId && canConfirmDelivery(site))
      || ('assignmentId' in binding && binding.assignmentId !== assignment.id)
      || ('assignmentVersion' in binding && binding.assignmentVersion !== assignment.version)
      || !assignment.items.some(item => item.binding.parcelId === parcelId && item.binding.shipmentId === shipmentId))
      throw new CourierApiError({ status: 403, code: 'DELIVERY_COMPLETION_FORBIDDEN' });
    return { assignmentId: assignment.id, assignmentVersion: assignment.version, parcelId, shipmentId };
  }
  private guard(): PodPhotoScope {
    const captured = scope(this.current()), turn = this.generation;
    return { requireCurrent: () => { if (turn !== this.generation || captured !== scope(this.current())) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' }); } };
  }
  captureScope(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding']): PodPhotoScope {
    this.own(load,binding); const original = this.guard(); return { requireCurrent: () => { original.requireCurrent(); this.own(load,binding); } };
  }
  private async authorized<T>(request: (token: string) => Promise<T>, original = this.guard()): Promise<T> {
    original.requireCurrent();
    const value = await this.session.runAuthenticated(async token => {
      original.requireCurrent();
      try { return await request(token); }
      catch (failure) {
        if (failure instanceof CourierApiError && failure.status === 403 && failure.code === 'AUTHORITY_REQUIRED')
          throw new CourierApiError({ status: 403, code: 'DELIVERY_COMPLETION_FORBIDDEN' });
        throw failure;
      }
    });
    original.requireCurrent(); return value;
  }
  private async read(reference: CourierCompletionReference, original = this.guard()): Promise<CourierCompletionDetail> {
    const value = await this.authorized(token => this.api.getCourierDeliveryCompletion ? this.api.getCourierDeliveryCompletion(token,reference) : Promise.reject(this.unavailable()),original);
    try { return parseCourierCompletionDetail(value,reference); } catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
  }
  async detail(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding']): Promise<CourierCompletionDetail> { return this.read(this.own(load,binding)); }
  async destination(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding']): Promise<CourierDestination> {
    const reference = this.own(load, binding);
    const value = await this.authorized(token => this.api.getCourierDestination
      ? this.api.getCourierDestination(token, reference) : Promise.reject(this.unavailable()));
    this.own(load, binding);
    try { return parseCourierDestination(value, reference); }
    catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
  }
  private configured(): Options { if (!this.options) throw this.unavailable(); return this.options; }
  private unavailable() { return new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' }); }
  private key(): string { const key = (this.configured().key ?? Crypto.randomUUID)().toLowerCase(); if (!deliveryUuid(key)) throw new Error('COMPLETION_KEY_UNAVAILABLE'); return key; }
  async pending(): Promise<PendingCourierCompletion | null> {
    const original = this.guard(), value = await this.configured().store.getPending(); original.requireCurrent();
    if (value && !validPendingCompletion(value)) throw new Error('COMPLETION_PENDING_CORRUPT');
    if (value && (value.accountId !== this.current().accountId || value.origin !== this.origin)) throw new Error('COMPLETION_PENDING_OTHER_CONTEXT');
    return value;
  }
  private async exclusive<T>(work: () => Promise<T>): Promise<T> {
    if (this.writing) throw new Error('COMPLETION_BUSY'); this.writing = true;
    try { return await work(); } finally { this.writing = false; }
  }
  private async saveDraft(staging: PendingCourierCompletion, photo: CapturedPodPhoto, original: PodPhotoScope, retry = false) {
    if (staging.kind !== 'STAGING') throw new Error('COMPLETION_PENDING_CHANGED');
    const { content, fileId } = staging.input;
    const actual = photo.metadata();
    if (content.bytes !== actual.bytes || content.mime !== actual.mime || content.sha256 !== actual.sha256) {
      throw new Error('COMPLETION_PENDING_CHANGED');
    }
    const { store, files } = this.configured();
    try {
      if (!retry) await store.setPending(staging);
      original.requireCurrent();
      await files.save(fileId, photo);
    } catch (failure) {
      original.requireCurrent();
      if (failure instanceof CourierApiError) throw failure;
      photo.metadata(); // Recheck the original camera scope before offering the draft again.
      throw new PodDraftSaveError(staging, failure);
    }
    original.requireCurrent();
    return this.send(staging, original);
  }
  async sendPhoto(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding'], photo: CapturedPodPhoto): Promise<CourierCompletionDetail> {
    return this.exclusive(async () => {
      const reference = this.own(load,binding), original = this.guard(), options = this.configured();
      if (await this.pending()) throw new Error('COMPLETION_PENDING_MUST_BE_RECOVERED'); original.requireCurrent();
      options.files.cleanupExcept(null);
      const content = { ...photo.metadata() }; if (!validPodContent(content)) throw new Error('POD_CONTENT_INVALID');
      const staging: PendingCourierCompletion = { accountId: this.current().accountId!, origin: this.origin!, reference, idempotencyKey: this.key(), kind: 'STAGING', input: { fileId: this.key(),content } };
      return this.saveDraft(staging, photo, original);
    });
  }
  /** Explicit replacement of an unaccepted photo. The server serializes the new
   * reservation; retain the old original until its supersession is acknowledged. */
  async replacePhoto(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding'], photo: CapturedPodPhoto, expected: PendingCourierCompletion): Promise<CourierCompletionDetail> {
    return this.exclusive(async () => {
      const reference=this.own(load,binding), original=this.guard(), previous=await this.recoveryIntent(expected, original);
      if (previous.prior || (previous.kind !== 'RESERVE' && previous.kind !== 'UPLOAD')
        || !sameCompletionReference(previous.reference, reference)) throw new Error('COMPLETION_PENDING_MUST_BE_RECOVERED');
      const actual=await this.read(reference,original);
      if (actual.state!=='NONE'||actual.acceptedPodId) throw new CourierApiError({status:409,code:'STATE_CONFLICT'});
      const content={...photo.metadata()}, idempotencyKey=this.key(), fileId=this.key();
      if (!validPodContent(content)||idempotencyKey===previous.idempotencyKey||fileId===previous.input.fileId) throw new Error('COMPLETION_KEY_UNAVAILABLE');
      const staging: PendingCourierCompletion={accountId:previous.accountId,origin:previous.origin,reference,idempotencyKey,kind:'STAGING',input:{fileId,content},prior:previous.kind==='UPLOAD'?{kind:'UPLOAD',idempotencyKey:previous.idempotencyKey,input:previous.input}:{kind:'RESERVE',idempotencyKey:previous.idempotencyKey,input:previous.input}};
      return this.saveDraft(staging, photo, original);
    });
  }
  private async recheckMode(reference: CourierCompletionReference, single: boolean, original: PodPhotoScope) {
    const read = this.api.getCourierCollectionMode;
    if (!read) return;
    const mode = await this.authorized(token => read(token, reference), original);
    original.requireCurrent();
    if (mode !== 'NON_COD' && (single || mode !== 'COD'))
      throw new CourierApiError({ status: 409, code: 'COD_CONTEXT_CHANGED' });
  }

  async complete(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding'], detail: CourierCompletionDetail, delivered: boolean): Promise<CourierCompletionDetail> {
    return this.exclusive(async () => {
      const reference = this.own(load,binding), original = this.guard(), options = this.configured();
      await this.recheckMode(reference, true, original);
      const current = parseCourierCompletionDetail(detail,reference);
      if (!delivered || current.state !== 'NONE' || current.completionVersion !== 1 || !current.acceptedPodId) throw new CourierApiError({status:409,code:'STATE_CONFLICT'});
      if (await this.pending()) throw new Error('COMPLETION_PENDING_MUST_BE_RECOVERED'); original.requireCurrent();
      const value: PendingCourierCompletion = {accountId:this.current().accountId!,origin:this.origin!,reference,idempotencyKey:this.key(),kind:'COMPLETE',input:{podId:current.acceptedPodId,delivered:true}};
      await options.store.setPending(value); original.requireCurrent(); return this.send(value,original);
    });
  }
  // The button represents the exact journal record last shown. A newer
  // request may be for the same parcel and still be a different command.
  private async recoveryIntent(expected: PendingCourierCompletion, original: PodPhotoScope) {
    const current = await this.pending();
    original.requireCurrent();
    if (!current || !samePendingCompletion(current, expected)) {
      throw new Error('COMPLETION_PENDING_CHANGED');
    }
    return current;
  }
  async retry(expected: PendingCourierCompletion, draft?: CapturedPodPhoto): Promise<CourierCompletionDetail> {
    return this.exclusive(async () => {
      const original = this.guard();
      const pending = await this.recoveryIntent(expected, original);
      // The original SecureStore record has no station. Rebind writes to the
      // exact live assignment. Read-only reconciliation still works after delivery.
      const { sites } = this.current();
      if (pending.kind !== 'CLEANUP' && !sites.some(canConfirmDelivery))
        throw new CourierApiError({ status: 403, code: 'DELIVERY_COMPLETION_FORBIDDEN' });
      if (pending.kind !== 'CLEANUP' && sites.some(site => site.permissions !== undefined)) {
        const ref = pending.reference;
        const load = await this.authorized(token => this.api.getCourierDeliveryLoad
          ? this.api.getCourierDeliveryLoad(token, ref.assignmentId) : Promise.reject(this.unavailable()), original);
        this.own(load, ref);
        await this.recoveryIntent(pending, original);
      }
      if (draft) return this.saveDraft(pending, draft, original, true);
      return this.send(pending, original);
    });
  }
  async reconcile(expected: PendingCourierCompletion): Promise<CourierCompletionDetail> {
    return this.exclusive(async () => {
      const original = this.guard();
      const pending = await this.recoveryIntent(expected, original);
      if (pending.kind === 'CLEANUP') return this.readAcceptedPod(pending, original);
      const detail = await this.read(pending.reference,original);
      // The read can outlive the displayed intent. Only resolve the exact request
      // still in the journal, even if another request targets the same parcel.
      await this.recoveryIntent(pending, original);
      if (pending.kind === 'COMPLETE') {
        if (detail.acceptedPodId !== pending.input.podId) {
          throw new CourierApiError({ status: 409, code: 'STATE_CONFLICT' });
        }
        if (detail.state === 'DELIVERED') {
          await this.configured().store.clearPending();
          original.requireCurrent();
        }
        return detail;
      }
      if (pending.prior?.kind==='UPLOAD' && detail.acceptedPodId===pending.prior.input.podId) {
        // Accepted evidence is immutable: the replacement can no longer supersede
        // this original. Keep the original upload key until cleanup is journaled.
        const {prior,...base}=pending;
        const cleanup: PendingCourierCompletion={...base,kind:'CLEANUP',idempotencyKey:prior.idempotencyKey,input:prior.input};
        await this.configured().store.setPending(cleanup);original.requireCurrent();
        this.configured().files.remove(pending.input.fileId);this.configured().files.remove(prior.input.fileId);
        await this.configured().store.clearPending();original.requireCurrent();
      }
      if (pending.kind === 'UPLOAD' && detail.acceptedPodId === pending.input.podId) {
        const cleanup: PendingCourierCompletion = {...pending,kind:'CLEANUP'}; await this.configured().store.setPending(cleanup); original.requireCurrent();
        this.configured().files.remove(cleanup.input.fileId); await this.configured().store.clearPending(); original.requireCurrent();
      }
      return detail;
    });
  }
  // The upload was acknowledged. Remove the local image immediately, but keep
  // its original reference until the server confirms this exact POD on this parcel.
  private async readAcceptedPod(pending: PendingCourierCompletion, original: PodPhotoScope) {
    if (pending.kind !== 'CLEANUP') throw new Error('COMPLETION_PENDING_CORRUPT');
    const { files, store } = this.configured();
    files.remove(pending.input.fileId);
    const detail = await this.read(pending.reference, original);
    await this.recoveryIntent(pending, original);
    if (detail.acceptedPodId !== pending.input.podId)
      throw new CourierApiError({ status: 409, code: 'STATE_CONFLICT' });
    await store.clearPending();
    original.requireCurrent();
    return detail;
  }
  /** STAGING proves no request has yet been sent; other ambiguous commands remain saved. */
  async discardStaged(expected: PendingCourierCompletion): Promise<void> {
    return this.exclusive(async () => {
      const original = this.guard();
      const value = await this.recoveryIntent(expected, original);
      if (value.kind !== 'STAGING') throw new Error('COMPLETION_PENDING_MUST_BE_RECOVERED');
      this.configured().files.remove(value.input.fileId);
      if (value.prior) {
        const { prior, ...base } = value;
        await this.configured().store.setPending({ ...base, ...prior });
      } else {
        await this.configured().store.clearPending();
      }
      original.requireCurrent();
    });
  }
  private async send(saved: PendingCourierCompletion, original: PodPhotoScope): Promise<CourierCompletionDetail> {
    const options = this.configured(); let value = saved; original.requireCurrent();
    if (value.accountId !== this.current().accountId || value.origin !== this.origin) throw new Error('COMPLETION_PENDING_OTHER_CONTEXT');
    if (value.kind === 'STAGING') {
      await options.files.withBytes(value.input.fileId,value.input.content,original,async () => undefined);
      // Saving and verifying bytes can outlive the intent. Check before deleting files or reserving a POD.
      await this.recoveryIntent(value, original);
    }
    // Keep this original file across restart; remove only unrelated files in our own directory.
    options.files.cleanupExcept(value.kind === 'COMPLETE' ? null : value.prior ? [value.input.fileId,value.prior.input.fileId] : value.input.fileId);
    if (value.kind === 'STAGING') {
      value = {...value,kind:'RESERVE'}; await options.store.setPending(value); original.requireCurrent();
    }
    if (value.kind === 'RESERVE') {
      await this.recheckMode(value.reference, false, original);
      const operation = value;
      const reservation = parseCourierPodReservation(await this.authorized(token => this.api.reserveCourierPod ? this.api.reserveCourierPod(token,operation.reference,operation.idempotencyKey,1,operation.input.content) : Promise.reject(this.unavailable()),original),operation.idempotencyKey);
      if(operation.prior?.kind==='UPLOAD'&&reservation.podId===operation.prior.input.podId) throw new CourierApiError({status:502,code:'INVALID_RESPONSE'});
      const {prior,...current}=operation;
      value = {...current,kind:'UPLOAD',idempotencyKey:this.key(),input:{...operation.input,podId:reservation.podId}};
      await options.store.setPending(value); original.requireCurrent();
      if(prior) options.files.remove(prior.input.fileId);
    }
    if (value.kind === 'UPLOAD') {
      await this.recheckMode(value.reference, false, original);
      const operation = value;
      await options.files.withBytes(operation.input.fileId,operation.input.content,original,async bytes => {
        const accepted = await this.authorized(token => this.api.uploadCourierPod ? this.api.uploadCourierPod(token,operation.reference,operation.idempotencyKey,1,operation.input.podId,operation.input.content.mime,bytes) : Promise.reject(this.unavailable()),original);
        parseCourierAcceptedPod(accepted,operation.idempotencyKey,operation.input.podId);
      }); original.requireCurrent();
      await this.recoveryIntent(operation, original);
      value = {...operation,kind:'CLEANUP'}; await options.store.setPending(value); original.requireCurrent();
    }
    if (value.kind === 'CLEANUP') return this.readAcceptedPod(value, original);
    if (value.kind === 'COMPLETE') {
      await this.recheckMode(value.reference, true, original);
      const operation = value;
      const completed = parseCourierCompletedDelivery(await this.authorized(token => this.api.completeCourierDelivery ? this.api.completeCourierDelivery(token,operation.reference,operation.idempotencyKey,1,operation.input) : Promise.reject(this.unavailable()),original),operation.idempotencyKey,operation.reference,operation.input.podId);
      await options.store.clearPending(); original.requireCurrent(); return completed.detail;
    }
    throw new Error('COMPLETION_PENDING_CORRUPT');
  }
}
