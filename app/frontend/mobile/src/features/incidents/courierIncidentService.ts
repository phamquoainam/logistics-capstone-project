import * as Crypto from 'expo-crypto';
import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import { incidentTripFromContext, parseCourierIncidentContextPage, type CourierIncidentTrip } from './courierIncidentContexts';
import { courierOrigin } from '../../platform/api/courierOrigin';
import { samePendingIncident, validPendingCourierIncident, type CourierIncidentStore, type PendingCourierIncident } from '../../platform/secure-storage/courierIncidentStorage';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { incidentVersion, validIncidentInput, parseCourierIncidentHistory, parseCourierIncidentResult,
  type CourierIncidentBinding, type CourierIncidentType } from './courierLinehaulIncidents';
import { parseCourierIncidentHistory2, parseCourierIncidentReport2, parseCourierIncidentResult2, parseCourierIncidentOwnHandling,
  type CourierIncidentReadReport, type CourierIncidentReadResult, type CourierIncidentReadHistory, type CourierIncidentReport2,
  type CourierIncidentOwnHandling } from './courierIncidentHandling';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;
const scope = (value: CourierAuthSnapshot) => JSON.stringify([value.status, value.accountId,
  value.subject?.securityVersion, value.sites.map(site => [site.id, site.version]).sort()]);
const unavailable = () => new CourierApiError({ status: 503, code: 'TRANSFER_UNAVAILABLE' });
const invalid = () => new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
/** Local signal only after fresh own context/history succeeds, never from a wire code. */
export class CourierIncidentOriginalUnknown extends CourierApiError {
  constructor() { super({ status: 404, code: 'INCIDENT_ORIGINAL_UNKNOWN' }); }
}
/** The owning report result never writes the live Transport workspace or ETag. */
export class CourierIncidentService {
  private readonly origin: string;
  private observed: string;
  private generation = 0;
  private stopped = false;
  private writing = false;
  private unsubscribe?: () => void;
  constructor(private readonly api: CourierNativeApiClient, private readonly session: Session,
    private readonly store: CourierIncidentStore, origin: string, private readonly key: () => string = Crypto.randomUUID,
    readonly handlingV2 = false) {
    this.origin = courierOrigin(origin);
    if (api.origin !== undefined && api.origin !== this.origin) throw new Error('COURIER_ENDPOINT_MISMATCH');
    this.observed = scope(session.getSnapshot());
  }
  dispose(): void { this.stopped = true; this.generation++; this.unsubscribe?.(); this.unsubscribe = undefined; }
  private current(): CourierAuthSnapshot {
    if (this.stopped) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
    if (!this.unsubscribe) this.unsubscribe = this.session.subscribe(value => {
      const next = scope(value); if (next !== this.observed) { this.observed = next; this.generation++; }
    });
    const value = this.session.getSnapshot(), next = scope(value);
    if (next !== this.observed) { this.observed = next; this.generation++; }
    if (value.status !== 'AUTHENTICATED' || !deliveryUuid(value.accountId) || value.subject?.accountId !== value.accountId
      || !incidentVersion(value.subject.securityVersion)) throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    return value;
  }
  private own(trip: CourierIncidentTrip): CourierIncidentBinding {
    const value = this.current();
    if (!deliveryUuid(trip.id) || !incidentVersion(trip.version) || !deliveryUuid(trip.assignment.id)
      || !incidentVersion(trip.assignment.version) || trip.assignment.driverId !== value.accountId
      || ![trip.route.originSiteId, trip.route.destinationSiteId].every(id => value.sites.some(site => site.id === id)))
      throw new CourierApiError({ status: 403, code: 'INCIDENT_FORBIDDEN' });
    return { tripId: trip.id, assignmentId: trip.assignment.id, assignmentVersion: trip.assignment.version, accountId: value.accountId! };
  }
  private guard(): () => void {
    const original = scope(this.current()), generation = this.generation;
    return () => { if (generation !== this.generation || original !== scope(this.current())) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' }); };
  }
  private async authorized<T>(work: (token: string) => Promise<T>, requireCurrent = this.guard()): Promise<T> {
    requireCurrent();
    const result = await this.session.runAuthenticated(async token => { requireCurrent(); return work(token); });
    requireCurrent(); return result;
  }
  async listContexts(params: { after?: string; limit?: number } = {}) {
    const limit = params.limit ?? 25;
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 50 || params.after !== undefined && !deliveryUuid(params.after)) {
      throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    }
    const value = await this.authorized(token => this.api.getCourierIncidentTripContexts
      ? this.api.getCourierIncidentTripContexts(token, { ...params, limit }) : Promise.reject(unavailable()));
    let page;
    try { page = parseCourierIncidentContextPage(value, limit, params.after); } catch { throw invalid(); }
    // A denied candidate invalidates the page; never turn it into an empty list.
    for (const context of page.items) this.own(incidentTripFromContext(context));
    return page;
  }
  private async findCurrentContext(tripId: string, requireCurrent: () => void): Promise<CourierIncidentTrip> {
    let after: string | undefined;
    // Finite client work, not a server snapshot or permission attestation.
    for (let pageNumber = 0; pageNumber < 20; pageNumber++) {
      requireCurrent();
      const page = await this.listContexts({ ...(after ? { after } : {}), limit: 50 }); requireCurrent();
      const context = page.items.find(item => item.tripId === tripId);
      if (context) return incidentTripFromContext(context);
      if (page.nextAfter === null) throw new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' });
      after = page.nextAfter;
    }
    throw new CourierApiError({ status: 503, code: 'INCIDENT_CONTEXT_SEARCH_INCOMPLETE' });
  }
  async history(trip: CourierIncidentTrip, params: { afterSequence?: number; limit?: number } = {}) {
    const binding = this.own(trip), limit = params.limit ?? 25;
    if (!Number.isSafeInteger(limit) || limit < 1 || limit > 50
      || params.afterSequence !== undefined && !incidentVersion(params.afterSequence)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    const value = await this.authorized<CourierIncidentReadHistory>(token => this.handlingV2
      ? this.api.getCourierIncidentHistory2 ? this.api.getCourierIncidentHistory2(token, trip.id, params) : Promise.reject(unavailable())
      : this.api.getCourierIncidentHistory ? this.api.getCourierIncidentHistory(token, trip.id, params) : Promise.reject(unavailable()));
    try {
      const page = this.handlingV2 ? parseCourierIncidentHistory2(value, trip.id, limit, params.afterSequence, binding)
        : parseCourierIncidentHistory(value, trip.id, limit, params.afterSequence, binding);
      for (const report of page.items) this.references(report, trip);
      return page;
    }
    catch { throw invalid(); }
  }
  private references(report: CourierIncidentReadReport, trip: CourierIncidentTrip) {
    if (report.evidence.manifestId !== trip.manifestId || report.evidence.manifestVersion !== trip.manifestVersion
      || report.evidence.sealId !== trip.seal.id || report.schemaVersion === 'LINEHAUL_INCIDENT_REPORT_2'
      && report.handlingPolicyStatus === 'CONFIGURED' && report.handlingAtReport.initialQueueSiteId !== trip.route.originSiteId) throw invalid();
  }
  async handling(trip: CourierIncidentTrip, report: CourierIncidentReport2, previous?: CourierIncidentOwnHandling) {
    const binding = this.own(trip), requireCurrent = this.guard();
    try { parseCourierIncidentReport2(report, binding); this.references(report, trip); } catch { throw invalid(); }
    if (report.handlingPolicyStatus !== 'CONFIGURED') throw new Error('INCIDENT_HANDLING_NOT_CONFIGURED');
    const value = await this.authorized(token => this.api.getCourierIncidentHandling
      ? this.api.getCourierIncidentHandling(token, trip.id, report) : Promise.reject(unavailable()), requireCurrent);
    try { return parseCourierIncidentOwnHandling(value, report, previous); } catch { throw invalid(); }
  }
  canRetry(original: PendingCourierIncident): boolean {
    return (original.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_2') === this.handlingV2;
  }
  async pending(trip: CourierIncidentTrip): Promise<PendingCourierIncident | null> {
    const binding = this.own(trip), requireCurrent = this.guard(), value = await this.store.getPending(); requireCurrent();
    if (value && !validPendingCourierIncident(value)) throw new Error('INCIDENT_PENDING_CORRUPT');
    // Saved securityVersion is provenance, not a perpetual grant or a reason to
    // bypass fresh admission. Every recovery/retry still uses current Native auth.
    if (value && (value.origin !== this.origin || value.accountId !== binding.accountId
      || value.tripId !== trip.id
      || value.input.assignmentId !== binding.assignmentId || value.input.assignmentVersion !== binding.assignmentVersion
      || value.siteIds[0] !== trip.route.originSiteId || value.siteIds[1] !== trip.route.destinationSiteId)) throw new Error('INCIDENT_PENDING_OTHER_CONTEXT');
    return value;
  }
  private async exclusive<T>(work: () => Promise<T>): Promise<T> {
    if (this.writing) throw new Error('INCIDENT_BUSY'); this.writing = true;
    try { return await work(); } finally { this.writing = false; }
  }
  async report(trip: CourierIncidentTrip, type: CourierIncidentType, reason: string): Promise<CourierIncidentReadResult> {
    return this.exclusive(async () => {
      const binding = this.own(trip), requireCurrent = this.guard();
      const input = { assignmentId: binding.assignmentId, assignmentVersion: binding.assignmentVersion, type, reason };
      if (!validIncidentInput(input)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      if (trip.state === 'RECEIVED') throw new CourierApiError({ status: 409, code: 'STATE_CONFLICT' });
      if (await this.pending(trip)) throw new Error('INCIDENT_PENDING_MUST_BE_RECOVERED'); requireCurrent();
      const originalKey = this.key(); if (!deliveryUuid(originalKey)) throw new Error('INCIDENT_KEY_UNAVAILABLE');
      const original: PendingCourierIncident = { ...(this.handlingV2
        ? { schemaVersion: 'LINEHAUL_INCIDENT_PENDING_2' as const, view: 'INCIDENT_HANDLING_2' as const }
        : { schemaVersion: 'LINEHAUL_INCIDENT_PENDING_1' as const }), origin: this.origin,
        accountId: binding.accountId, securityVersion: this.current().subject!.securityVersion,
        siteIds: [trip.route.originSiteId, trip.route.destinationSiteId], tripId: trip.id, tripVersion: trip.version, originalKey, input };
      await this.store.setPending(original); requireCurrent();
      return this.send(original, trip, requireCurrent);
    });
  }
  private result(value: unknown, original: PendingCourierIncident, trip: CourierIncidentTrip): CourierIncidentReadResult {
    try {
      const parse = original.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_2' ? parseCourierIncidentResult2 : parseCourierIncidentResult;
      const result = parse(value, original.originalKey, this.own(trip), { tripVersion: original.tripVersion, input: original.input });
      this.references(result.report, trip);
      return result;
    } catch (failure) { if (failure instanceof CourierApiError && failure.status !== 502) throw failure; throw invalid(); }
  }
  private async requirePending(trip: CourierIncidentTrip, expected: PendingCourierIncident, requireCurrent: () => void) {
    requireCurrent();
    const saved = await this.pending(trip);
    requireCurrent();
    if (!saved || !samePendingIncident(saved, expected)) throw new Error('INCIDENT_PENDING_CHANGED');
    return saved;
  }
  private async accepted(value: unknown, original: PendingCourierIncident, trip: CourierIncidentTrip, requireCurrent: () => void) {
    requireCurrent();
    const result = this.result(value, original, trip);
    await this.store.clearPending(original);
    requireCurrent();
    return result;
  }
  private async send(original: PendingCourierIncident, trip: CourierIncidentTrip, requireCurrent: () => void) {
    const value = await this.authorized<CourierIncidentReadResult>(async token => {
      // Authentication may have waited for refresh. Check the exact command
      // again on every dispatch, including after an unknown original result.
      await this.requirePending(trip, original, requireCurrent);
      requireCurrent();
      if (original.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_2') {
        if (!this.api.reportCourierIncident2) throw unavailable();
        return this.api.reportCourierIncident2(token, original.tripId, original.originalKey, original.tripVersion, original.input);
      }
      if (!this.api.reportCourierIncident) throw unavailable();
      return this.api.reportCourierIncident(token, original.tripId, original.originalKey, original.tripVersion, original.input);
    }, requireCurrent);
    if (original.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_2' && !value.receipt.replayed
      && value.report.handlingPolicyStatus !== 'CONFIGURED') throw invalid();
    return this.accepted(value, original, trip, requireCurrent);
  }
  private originalResult(original: PendingCourierIncident, requireCurrent: () => void) {
    return this.authorized<CourierIncidentReadResult>(token => original.schemaVersion === 'LINEHAUL_INCIDENT_PENDING_2'
      ? this.api.getCourierIncidentCommand2 ? this.api.getCourierIncidentCommand2(token, original.originalKey) : Promise.reject(unavailable())
      : this.api.getCourierIncidentCommand ? this.api.getCourierIncidentCommand(token, original.originalKey) : Promise.reject(unavailable()), requireCurrent);
  }
  /** Read the original wire view, including after a feature-mode change. */
  reconcile(trip: CourierIncidentTrip, expected: PendingCourierIncident): Promise<CourierIncidentReadResult> {
    return this.recover(trip, expected, false);
  }
  /** Explicit user action only. Never substitute a second intent on the same Trip. */
  retry(trip: CourierIncidentTrip, expected: PendingCourierIncident): Promise<CourierIncidentReadResult> {
    return this.recover(trip, expected, true);
  }
  private recover(trip: CourierIncidentTrip, expected: PendingCourierIncident, resend: boolean) {
    return this.exclusive(async () => {
      const requireCurrent = this.guard();
      const original = await this.requirePending(trip, expected, requireCurrent);
      let value: CourierIncidentReadResult;
      try { value = await this.originalResult(original, requireCurrent); }
      catch (failure) {
        requireCurrent();
        if (!(failure instanceof CourierApiError) || failure.status !== 404) throw failure;
        if (resend && !this.canRetry(original)) throw new Error('INCIDENT_PENDING_VERSION_MISMATCH');
        const current = await this.findCurrentContext(original.tripId, requireCurrent);
        await this.requirePending(current, original, requireCurrent);
        requireCurrent();
        await this.history(current);
        requireCurrent();
        if (!resend) {
          await this.requirePending(current, original, requireCurrent);
          requireCurrent();
          throw new CourierIncidentOriginalUnknown();
        }
        if (current.state === 'RECEIVED') throw new CourierApiError({ status: 409, code: 'STATE_CONFLICT' });
        return this.send(original, current, requireCurrent);
      }
      return this.accepted(value, original, trip, requireCurrent);
    });
  }
}
