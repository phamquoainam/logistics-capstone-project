import { CourierApiError, type CourierCodQuery, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import type { CourierDeliveryLoad, CourierDeliveryPage } from './courierDeliveryAssignments';
import { matchesCodDetail, originalCodRequest, parseCourierCodDetail, type CourierCodLookup } from './courierCodCollection';
import type { FailureObservation } from './courierFailureObservation';
import { handbackEnvelope, type HandbackCommand, type HandbackConfirmation,
  handbackRequestEnvelope, type HandbackRequestCommand, type HandbackSelection } from '../returns/courierHandbacks';
import { failureEnvelope, type FailureCommand, type FailureResult } from './courierFailureReport';
import { remittanceInstant, type RemittanceShift, type SelectionQuery } from './courierRemittanceSelection';
import type { Holder, HolderStatement, remittanceCommands } from './courierRemittanceSubmission';
import type { ReceiptLookup, lookupRemittanceReceipt } from './courierRemittanceHistory';
import { reviewCourierRemittance } from './courierRemittanceReview';
import { bindRemittanceOriginal } from './courierRemittanceOriginal';
import type { CodPartition, CodReceiptStore } from './courierCodReceiptStore';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>
  & Partial<Pick<CourierAuthSessionManager, 'getCredentialRevision' | 'captureCurrentSession'>>;
type OriginalArgs = Parameters<typeof bindRemittanceOriginal>;
type Quote = Awaited<ReturnType<ReturnType<typeof remittanceCommands>['review']>>;
type History = Awaited<ReturnType<typeof lookupRemittanceReceipt>>;
type Remittance = {
  lookup: ReceiptLookup; shift: RemittanceShift; requestId?: string; busy: boolean;
  statements: Map<string, HolderStatement>; history?: History; historyCurrent: boolean;
};
const remittanceConflict = () => new CourierApiError({ status: 409, code: 'REMITTANCE_CONTEXT_CHANGED' });

// V96 permits a single immutable count per request. The decoder already
// orders lines by the original command and checks every derived VND amount.
function consistentHistory(previous: History, next: History) {
  return remittanceInstant(previous.submittedAt) === remittanceInstant(next.submittedAt)
    && previous.lines.every(({ count, collectionId }, index) => {
      const line = next.lines[index];
      return line.collectionId === collectionId && (!count || (line.count !== null
        && count.receiptId === line.count.receiptId && count.countedVnd === line.count.countedVnd
        && remittanceInstant(count.countedAt) === remittanceInstant(line.count.countedAt)));
    });
}

export type MatchedCollection = Readonly<{ collectionId: string; collectedAt: string }>;
type CodReceiptBatch = {
  count: number;
  check(active: () => boolean): Promise<{ receipts: readonly MatchedCollection[]; unresolved: number; next?: CodReceiptBatch }>;
};

function scope(snapshot: CourierAuthSnapshot): string {
  return JSON.stringify([snapshot.status, snapshot.accountId, snapshot.subject?.accountId, snapshot.subject?.securityVersion,
    snapshot.sites.map(site => [site.id, site.type, site.version]).sort((a, b) => String(a[0]).localeCompare(String(b[0])))]);
}

/** Original native session only. Late results cannot restore a prior account/scope. */
export class CourierDeliveryAssignmentService {
  private generation = 0;
  private currentScope: string;
  private readonly scopeListeners = new Set<() => void>();
  private unsubscribe?: () => void;
  constructor(private readonly api: CourierNativeApiClient, private readonly session: Session,
    private readonly codStore?: CodReceiptStore) {
    this.currentScope = scope(session.getSnapshot());
  }
  private watch(): void {
    if (this.unsubscribe) return;
    this.currentScope = scope(this.session.getSnapshot());
    this.unsubscribe = this.session.subscribe(snapshot => {
      const next = scope(snapshot);
      if (next === this.currentScope) return;
      this.currentScope = next;
      this.generation++;
      this.remittances.clear();
      this.failures.clear();
      this.handbacks.clear();
      this.handbackRequests.clear();
      for (const retire of this.scopeListeners) retire();
    });
  }

  // React can batch a loss and restoration of authority into identical props.
  // Observe the same transitions that invalidate in-flight reads.
  onDeliveryScopeChange(retire: () => void) {
    this.watch();
    this.scopeListeners.add(retire);
    return () => { this.scopeListeners.delete(retire); };
  }
  dispose(): void { this.failures.clear(); this.handbacks.clear(); this.handbackRequests.clear(); this.remittances.clear(); this.generation++; this.unsubscribe?.(); this.unsubscribe = undefined; }
  private async read<T>(request: (token: string) => Promise<T>, owners: (value: T) => { courierId: string; siteId: string }[]): Promise<T> {
    this.watch();
    const initial = this.session.getSnapshot();
    const generation = this.generation;
    if (initial.status !== 'AUTHENTICATED' || !initial.accountId || !initial.subject || initial.subject.accountId !== initial.accountId) {
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    }
    const value = await this.session.runAuthenticated(async token => {
      try { return await request(token); }
      catch (failure) {
        // A Courier may have current linehaul access without Delivery READ.
        // Keep feature denial local; actual native session invalidation remains
        // 401 and follows the unchanged manager refresh/revocation path.
        if (failure instanceof CourierApiError && failure.status === 403 && failure.code === 'AUTHORITY_REQUIRED') {
          throw new CourierApiError({ status: 403, code: 'DELIVERY_ASSIGNMENT_FORBIDDEN' });
        }
        throw failure;
      }
    });
    const current = this.session.getSnapshot();
    if (generation !== this.generation || scope(current) !== scope(initial) || current.status !== 'AUTHENTICATED') {
      throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
    }
    if (owners(value).some(item => item.courierId !== current.accountId || !current.sites.some(site => site.id === item.siteId))) {
      throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    }
    return value;
  }
  // Only live rows issued to this authenticated session can initiate a confirmation.
  private readonly offered = new WeakMap<HandbackSelection, number>();
  private readonly handbacks = new Map<string, { original: HandbackCommand; receipt?: HandbackConfirmation }>();
  private readonly confirming = new Set<string>();

  get routesHandbacks() { return !!this.api.pendingHandbacks && !!this.api.courierHandback; }

  private handbackScope(siteId: string) {
    this.watch();
    const generation = this.generation;
    const snapshot = this.session.getSnapshot();
    const station = snapshot.sites.find(s => s.id === siteId && s.type === 'STATION');
    const courierId = snapshot.accountId;
    const origin = this.api.origin;
    const denied = () => new CourierApiError({ status: 403, code: 'HANDBACK_CONTEXT_CHANGED' });
    if (!this.routesHandbacks || !station || !courierId || !origin || snapshot.status !== 'AUTHENTICATED'
      || snapshot.subject?.accountId !== courierId) throw denied();
    const initial = scope(snapshot);
    const current = () => {
      if (generation !== this.generation || this.api.origin !== origin || initial !== scope(this.session.getSnapshot()))
        throw denied();
    };
    return { origin, station, courierId, current, generation };
  }

  async pendingHandbacks(siteId: string, after: string | null = null) {
    const { station, courierId, current, generation } = this.handbackScope(siteId);
    const page = await this.read(token => {
      current();
      return this.api.pendingHandbacks!(token, station, after);
    }, () => [{ siteId, courierId }]);
    current();
    for (const item of page.items) this.offered.set(item, generation);
    return page;
  }

  unresolvedHandbacks(siteId: string) {
    return this.sessionHandbacks(siteId, false);
  }

  confirmedHandbacks(siteId: string) {
    return this.sessionHandbacks(siteId, true);
  }

  private sessionHandbacks(siteId: string, confirmed: boolean) {
    const { courierId, origin } = this.handbackScope(siteId);
    return [...this.handbacks.values()].flatMap(({ original, receipt }) => !!receipt === confirmed
      && original.courierId === courierId && original.origin === origin
      && original.selection.stationId === siteId ? [original.selection] : []);
  }

  async confirmHandback(selection: HandbackSelection, input: { confirmed: true; key: string } | 'receipt',
    active: () => boolean) {
    const { requestId, stationId: siteId } = selection;
    const { current, station, courierId, origin, generation } = this.handbackScope(siteId);
    const slot = [origin, courierId, siteId, requestId].join('|');
    const saved = this.handbacks.get(slot);
    const conflict = () => new CourierApiError({ status: 409, code: 'HANDBACK_RECEIPT_REQUIRED' });
    if (this.confirming.has(slot) || this.offered.get(selection) !== generation || selection.stationVersion !== station.version)
      throw conflict();
    let original: HandbackCommand;
    if (input === 'receipt') {
      if (!saved || saved.original.selection !== selection) throw conflict();
      original = saved.original;
    } else {
      if (saved) throw conflict();
      original = Object.freeze({ origin, courierId, selection, key: input.key, confirmed: input.confirmed });
    }
    handbackEnvelope(original);
    this.confirming.add(slot);
    try {
      const result = await this.read(token => {
        current();
        if (!active()) throw conflict();
        // Authentication refresh may invoke this callback twice. Once sent,
        // only the same read-only lookup may run, even on the refreshed token.
        const lookup = input === 'receipt' || this.handbacks.has(slot);
        if (!lookup) this.handbacks.set(slot, { original });
        return this.api.courierHandback!(token, original, lookup ? 'receipt' : 'confirm');
      }, () => [{ siteId, courierId }]);
      current();
      if (saved?.receipt && (saved.receipt.confirmationId !== result.confirmationId
        || saved.receipt.confirmedAt !== result.confirmedAt))
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      if (active()) this.handbacks.set(slot, { original, receipt: result });
      return result;
    } finally {
      this.confirming.delete(slot);
    }
  }

  private readonly submittedShipments = new Set<string>();

  private codGuard(courierId: string, siteId: string) {
    this.watch();
    const generation = this.generation;
    // A session refresh may re-enter this callback. Recheck scope before every transmission.
    return () => {
      const current = this.session.getSnapshot();
      if (this.generation !== generation || current.status !== 'AUTHENTICATED'
        || current.accountId !== courierId || current.subject?.accountId !== courierId
        || !current.sites.some(site => site.id === siteId && site.type === 'STATION'))
        throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
    };
  }

  private withCodScope<T>(courierId: string, siteId: string, operation: (token: string, current: () => void) => Promise<T>) {
    const requireCurrent = this.codGuard(courierId, siteId);
    return this.read(token => {
      requireCurrent();
      return operation(token, requireCurrent);
    }, () => [{ courierId, siteId }]);
  }

  get canSelectRemittance() { return !!this.api.remittanceSelection && !!this.session.getCredentialRevision; }
  get canSubmitRemittance() {
    return !!(this.canSelectRemittance && this.api.remittanceCommands && this.api.recoverRemittanceReceipt
      && this.session.captureCurrentSession && this.api.origin);
  }
  private readonly remittances = new Map<string, Remittance>();
  private readonly quotes = new WeakMap<Quote, () => void>();

  async reviewRemittance(courierId: string, stationId: string, shift: RemittanceShift,
    ids: readonly string[], active: () => boolean) {
    if (!this.canSubmitRemittance) throw remittanceConflict();
    const revision = this.session.getCredentialRevision!();
    const requireStation = this.codGuard(courierId, stationId);
    const check = () => {
      requireStation();
      if (revision !== this.session.getCredentialRevision!() || !active()) throw remittanceConflict();
    };
    const quote = await this.withCodScope(courierId, stationId, token => {
      check();
      return this.api.remittanceCommands!(token).review({ courierId, stationId, shift }, ids);
    });
    check();
    this.quotes.set(quote, check);
    return quote;
  }

  remittanceKeys(courierId: string, stationId: string) {
    const snapshot = this.session.getSnapshot();
    if (snapshot.status !== 'AUTHENTICATED' || snapshot.accountId !== courierId
      || snapshot.subject?.accountId !== courierId || !snapshot.sites.some(s => s.id === stationId && s.type === 'STATION')) return [];
    return Array.from(this.remittances, ([key, { lookup }]) =>
      lookup.reader.courierId === courierId && lookup.reader.stationId === stationId ? key : null)
      .filter(key => key !== null);
  }

  async submitRemittance(quote: Quote, entries: Parameters<typeof reviewCourierRemittance>[2],
    key: string, active: () => boolean) {
    const check = this.quotes.get(quote);
    if (!check || !active()) throw remittanceConflict();
    check();
    const review = reviewCourierRemittance(quote, quote, entries);
    const { stationId, courierId, shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, startsAt, endsAt } = quote;
    const shift = Object.freeze({ shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, startsAt, endsAt });
    const ids = quote.items.map(line => line.collectionId);
    const fresh = await this.reviewRemittance(courierId, stationId, shift, ids, active);
    check();
    const lookup = this.bindOriginal(key, review, fresh, fresh);
    const record: Remittance = { lookup, shift, busy: true, statements: new Map(), historyCurrent: false };
    try {
      await this.withCodScope(courierId, stationId, async token => {
        // Never repeat a financial write when runAuthenticated refreshes the token.
        if (this.remittances.has(key) || !active()) throw remittanceConflict();
        check();
        for (const prior of this.remittances.values()) {
          const { bound, reader, key: previous } = prior.lookup;
          if (bound(reader, previous).submitted.some(row => ids.includes(row.collectionId))) throw remittanceConflict();
        }
        this.remittances.set(key, record);
        record.requestId = await this.api.remittanceCommands!(token).submit(lookup);
      });
    } finally { record.busy = false; }
    return this.remittanceReceipt(key, active);
  }

  async remittanceReceipt(key: string, active: () => boolean) {
    const record = this.remittances.get(key);
    if (!record || record.busy || !active()) throw remittanceConflict();
    record.busy = true;
    // Invalidate old buttons even on failure, keeping the last facts for comparison.
    record.historyCurrent = false;
    try {
      const history = await this.readOriginal(record.lookup)(active);
      if (record.requestId && history.requestId !== record.requestId) throw remittanceConflict();
      if (record.history && !consistentHistory(record.history, history)) throw remittanceConflict();
      record.requestId = history.requestId;
      record.history = history;
      record.historyCurrent = true;
      return history;
    } finally { record.busy = false; }
  }

  async remittanceHolder(key: string, history: History, collectionId: string,
    choice: { holder: Holder; key: string } | 'receipt', active: () => boolean) {
    const record = this.remittances.get(key);
    if (!record || record.busy || !record.historyCurrent || history !== record.history || !active()
      || (choice !== 'receipt' && history.lines.find(line => line.collectionId === collectionId)?.count !== null))
      throw remittanceConflict();
    const { bound, reader } = record.lookup;
    const { stationId, courierId } = reader;
    const prior = record.statements.get(collectionId);
    if (choice !== 'receipt' && prior) throw remittanceConflict();
    const statement = choice === 'receipt' ? prior : Object.freeze({ ...choice, stationId, courierId, origin: reader.origin,
      shift: record.shift, requestId: history.requestId, collectionId });
    if (!statement) throw remittanceConflict();
    record.busy = true;
    try {
      const result = await this.withCodScope(courierId, stationId, token => {
        bound(reader, key);
        if (!active()) throw remittanceConflict();
        const action = record.statements.has(collectionId) ? 'receipt' : 'declare';
        record.statements.set(collectionId, statement);
        return this.api.remittanceCommands!(token).holder(statement, action);
      });
      bound(reader, key);
      if (!active()) throw remittanceConflict();
      return result;
    } finally { record.busy = false; }
  }

  hasHolderCommand(key: string, collectionId: string) {
    return this.remittances.get(key)?.statements.has(collectionId) === true;
  }

  onRemittanceContextChange(reset: () => void) {
    let revision = this.session.getCredentialRevision?.();
    let context = scope(this.session.getSnapshot());
    return this.session.subscribe(snapshot => {
      const next = this.session.getCredentialRevision?.();
      const current = scope(snapshot);
      if (next === revision && context === current) return;
      revision = next;
      context = current;
      reset();
    });
  }

  // A cursor belongs to one authenticated selection. A refresh must start a new selection.
  remittancePages(courierId: string, stationId: string) {
    const load = this.api.remittanceSelection;
    const revision = this.session.getCredentialRevision?.();
    if (!load || !revision) throw new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' });
    const current = this.codGuard(courierId, stationId);
    let invalidated = false;
    return async (query: SelectionQuery, active: () => boolean) => {
      const check = () => {
        current();
        if (invalidated || revision !== this.session.getCredentialRevision?.() || !active())
          throw new CourierApiError({ status: 403, code: 'REMITTANCE_CONTEXT_CHANGED' });
      };
      try {
        const page = await this.withCodScope(courierId, stationId, token => {
          check();
          return load(token, stationId, query);
        });
        check();
        return page;
      } catch (error) {
        invalidated = true;
        throw error;
      }
    };
  }

  // Bind at the original command, never reconstruct it from a later selection or shift.
  bindRemittanceReceipt(key: string, review: OriginalArgs[2], admission: OriginalArgs[3], fresh: OriginalArgs[4]) {
    return this.readOriginal(this.bindOriginal(key, review, admission, fresh));
  }

  private bindOriginal(key: string, review: OriginalArgs[2], admission: OriginalArgs[3], fresh: OriginalArgs[4]) {
    const { origin, recoverRemittanceReceipt } = this.api;
    const { courierId, stationId } = review;
    if (!origin || !recoverRemittanceReceipt || !this.session.captureCurrentSession)
      throw new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' });
    const session = this.session.captureCurrentSession(courierId);
    const station = this.codGuard(courierId, stationId);
    const bound = bindRemittanceOriginal(origin, key, review, admission, fresh, () => {
      session();
      station();
      return this.api.origin === origin;
    });
    const reader = Object.freeze({ origin, courierId, stationId });
    return { bound, reader, key };
  }

  private readOriginal({ reader, bound, key }: ReceiptLookup) {
    const { courierId, stationId } = reader;
    const recoverRemittanceReceipt = this.api.recoverRemittanceReceipt!;
    let reading = false;
    return async (active: () => boolean) => {
      const check = () => {
        if (!active()) throw new CourierApiError({ status: 403, code: 'REMITTANCE_CONTEXT_CHANGED' });
        bound(reader, key);
      };
      if (reading) throw new CourierApiError({ status: 409, code: 'REMITTANCE_LOOKUP_IN_PROGRESS' });
      reading = true;
      try {
        check();
        const receipt = await this.withCodScope(courierId, stationId, token => {
          // A 401 can re-enter here with a refreshed token. Only /receipt may run again.
          check();
          return recoverRemittanceReceipt(token, { bound, reader, key });
        });
        check();
        return receipt;
      } finally {
        reading = false;
      }
    };
  }

  // Session memory only. Neither an uncertain failure nor a matched one may become a second report.
  private readonly failures = new Map<string, FailureCommand | FailureResult>();
  private readonly checking = new Set<string>();
  private readonly handbackRequests = new Map<string, { original: HandbackRequestCommand; receipt?: HandbackSelection }>();
  private readonly requestingHandback = new Set<string>();

  get routesHandbackRequests() { return !!this.api.courierHandbackRequest && this.routesHandbacks && this.routesFailures; }

  handbackRequestStatus(load: CourierDeliveryLoad, selected: CourierCodQuery['selected']) {
    const { slot } = this.failureScope(load, selected);
    const saved = this.handbackRequests.get(slot);
    return saved ? saved.receipt ?? 'unknown' as const : null;
  }

  async requestHandback(load: CourierDeliveryLoad, selected: CourierCodQuery['selected'],
    input: { key: string; confirmed: true } | 'receipt', active: () => boolean) {
    const { current, courierId, siteId, origin, slot } = this.failureScope(load, selected);
    const { station } = this.handbackScope(siteId);
    const failed = this.failures.get(slot);
    const saved = this.handbackRequests.get(slot);
    const conflict = () => new CourierApiError({ status: 409, code: 'HANDBACK_RECEIPT_REQUIRED' });
    if (!this.routesHandbackRequests || this.requestingHandback.has(slot)
      || (input === 'receipt' ? !saved : !!saved || !failed || !('attemptId' in failed) || input.confirmed !== true)) throw conflict();
    const original = input === 'receipt' ? saved!.original : Object.freeze({ origin, courierId, siteId,
      selected: Object.freeze({ ...selected }), key: input.key });
    handbackRequestEnvelope(original);
    this.requestingHandback.add(slot);
    try {
      const result = await this.read(token => {
        current();
        if (!active()) throw conflict();
        const lookup = input === 'receipt' || this.handbackRequests.has(slot);
        if (!lookup) this.handbackRequests.set(slot, { original });
        return this.api.courierHandbackRequest!(token, original, station.version, lookup ? 'receipt' : 'request');
      }, () => [{ courierId, siteId }]);
      current();
      if (saved?.receipt && JSON.stringify(saved.receipt) !== JSON.stringify(result))
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      this.handbackRequests.set(slot, { original, receipt: result });
      return result;
    } finally { this.requestingHandback.delete(slot); }
  }

  private failureScope(load: CourierDeliveryLoad, selected: CourierCodQuery['selected']) {
    const { courierId, siteId, id, version, items } = load.assignment;
    const { origin } = this.api;
    if (!this.api.courierFailure || !this.api.getCourierCollectionMode || !origin || id !== selected.assignmentId
      || version !== selected.assignmentVersion || !items.some(({ binding }) =>
        binding.shipmentId === selected.shipmentId && binding.parcelId === selected.parcelId))
      throw new CourierApiError({ status: 403, code: 'FAILURE_CONTEXT_CHANGED' });
    const current = this.codGuard(courierId, siteId);
    current();
    return { current, courierId, siteId, origin,
      slot: JSON.stringify([origin, courierId, siteId, id, version, selected.shipmentId, selected.parcelId]) };
  }

  get routesFailures() { return !!this.api.courierFailure && this.routesCollections; }

  failureStatus(load: CourierDeliveryLoad, selected: CourierCodQuery['selected']) {
    const { slot } = this.failureScope(load, selected);
    const saved = this.failures.get(slot);
    return !saved ? null : 'attemptId' in saved ? saved : 'unknown' as const;
  }

  async submitFailure(load: CourierDeliveryLoad, selected: CourierCodQuery['selected'],
    input: { observation: FailureObservation; key: string; confirmed: true } | 'receipt', active: () => boolean) {
    const { current, courierId, siteId, origin, slot } = this.failureScope(load, selected);
    const saved = this.failures.get(slot);
    if (this.checking.has(slot) || (input === 'receipt' ? !saved || 'attemptId' in saved : !!saved))
      throw new CourierApiError({ status: 409, code: 'FAILURE_RECEIPT_REQUIRED' });
    const original: FailureCommand = input === 'receipt' ? saved as FailureCommand : Object.freeze({
      courierId, siteId, origin, selected: Object.freeze({ ...selected }), key: input.key,
      observation: Object.freeze({ ...input.observation }), confirmed: input.confirmed,
    });
    failureEnvelope(original);
    let sent = false;
    const ensureActive = () => {
      current();
      if (!active() || sent) throw new CourierApiError({ status: 409, code: 'FAILURE_CONTEXT_CHANGED' });
    };
    this.checking.add(slot);
    try {
      const result = await this.read(async token => {
        // A refreshed session may re-enter this callback after 401. Never transmit twice.
        ensureActive();
        if (input !== 'receipt') {
          const mode = await this.api.getCourierCollectionMode!(token, original.selected);
          ensureActive();
          if (mode !== 'NON_COD') throw new CourierApiError({ status: 403, code: 'FAILURE_CONTEXT_CHANGED' });
          this.failures.set(slot, original);
        }
        sent = true;
        return this.api.courierFailure!(token, original, input === 'receipt' ? 'receipt' : 'report');
      }, () => [{ courierId, siteId }]);
      current();
      this.failures.set(slot, result);
      return result;
    } finally {
      this.checking.delete(slot);
    }
  }

  get routesCollections() { return !!this.api.getCourierCollectionMode; }

  async collectionMode(load: CourierDeliveryLoad, selected: CourierCodQuery['selected']) {
    const { courierId, siteId, id, version, items } = load.assignment;
    const origin = this.api.origin;
    if (!origin || !this.api.getCourierCollectionMode || selected.assignmentId !== id
      || selected.assignmentVersion !== version || !items.some(({ binding }) =>
        binding.parcelId === selected.parcelId && binding.shipmentId === selected.shipmentId))
      throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
    const mode = await this.withCodScope(courierId, siteId, token =>
      this.api.getCourierCollectionMode!(token, selected));
    if (mode !== 'COD' && mode !== 'NON_COD') throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    return { mode, origin };
  }

  async requireNoCodReceipt(owner: CodPartition, shipmentId: string) {
    const current = this.codGuard(owner.courierId, owner.siteId);
    current();
    if (owner.origin !== this.api.origin || !this.codStore || !this.canInspectCodReceipts)
      throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    if (this.submittedShipments.has(shipmentId)
      || (await this.codStore.pending(owner)).some(row => row.shipmentId === shipmentId))
      throw new CourierApiError({ status: 409, code: 'COD_RECEIPT_REQUIRED' });
    current();
  }

  codDetail(query: CourierCodQuery) {
    const { courierId, siteId } = query.release.load;
    const saved = Object.freeze({ ...query, selected: Object.freeze({ ...query.selected }) });
    return this.withCodScope(courierId, siteId, token => {
      if (!this.api.getCourierCodDetail)
        throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
      return this.api.getCourierCodDetail(token, saved, courierId, siteId);
    });
  }

  async collectCod(lookup: CourierCodLookup, query: CourierCodQuery,
    review?: { active(): boolean; sending(): void }) {
    const saved = Object.freeze({ ...lookup });
    const { courierId, siteId, shipmentId } = saved.requested.facts;
    const owner = { origin: saved.origin, courierId, siteId };
    const journal = this.codStore;
    if (!journal || !this.api.collectCourierCod || !this.api.getCourierCodDetail)
      throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    if (this.api.origin !== saved.origin || query.origin !== saved.origin || query.selected.shipmentId !== shipmentId)
      throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
    const original = originalCodRequest(saved);
    const result = await this.withCodScope(courierId, siteId, async (token, current) => {
      if (this.submittedShipments.has(shipmentId))
        throw new CourierApiError({ status: 409, code: 'COD_RECEIPT_REQUIRED' });
      const requireReview = () => {
        current();
        if (review && !review.active()) throw new CourierApiError({ status: 409, code: 'COD_CONTEXT_CHANGED' });
      };
      requireReview();
      this.submittedShipments.add(shipmentId);
      try {
        if (await journal.find(owner, shipmentId))
          throw new CourierApiError({ status: 409, code: 'COD_RECEIPT_REQUIRED' });
        requireReview();
        // Online only. A stale screen or a disconnected device cannot queue a collection.
        if (this.api.getCourierCollectionMode && await this.api.getCourierCollectionMode(token, query.selected) !== 'COD')
          throw new CourierApiError({ status: 409, code: 'COD_CONTEXT_CHANGED' });
        requireReview();
        const live = await this.api.getCourierCodDetail!(token, query, courierId, siteId);
        requireReview();
        const detail = parseCourierCodDetail(live.body, live.headers, query.release, courierId, siteId, shipmentId, query.details);
        if (!matchesCodDetail(saved, detail))
          throw new CourierApiError({ status: 409, code: 'COD_CONTEXT_CHANGED' });
        await journal.reserve(owner, original);
      } catch (error) {
        this.submittedShipments.delete(shipmentId);
        throw error;
      }
      // From this point even a lost response or a 401 permits only the read endpoint.
      current();
      if (review && !review.active()) throw new CourierApiError({ status: 409, code: 'COD_RECEIPT_REQUIRED' });
      review?.sending();
      return this.api.collectCourierCod!(token, saved, courierId, siteId);
    });
    if (result.state === 'MATCHED') await this.clearCod(journal, owner, original);
    return result;
  }

  private async clearCod(journal: CodReceiptStore, owner: CodPartition, original: ReturnType<typeof originalCodRequest>) {
    const generation = this.generation;
    await journal.clearMatched(owner, original);
    const current = this.session.getSnapshot();
    if (generation !== this.generation || current.status !== 'AUTHENTICATED'
      || current.accountId !== owner.courierId || current.subject?.accountId !== owner.courierId
      || !current.sites.some(site => site.id === owner.siteId && site.type === 'STATION'))
      throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' });
  }

  get canInspectCodReceipts() {
    return !!this.codStore && !!this.api.origin && !!this.api.recoverStoredCodReceipt;
  }

  // No network or financial details on mount. Bind an explicit check to the exact set shown.
  async pendingCod(courierId: string, siteId: string) {
    const current = this.codGuard(courierId, siteId);
    current();
    const origin = this.api.origin;
    if (!this.codStore || !origin || !this.api.recoverStoredCodReceipt)
      throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    const owner = { courierId, siteId, origin };
    const pending = await this.codStore.pending(owner);
    current();
    const batch = (start: number, prior: readonly MatchedCollection[]): CodReceiptBatch => ({
      count: pending.length - start,
      check: async active => {
        const receipts = [...prior];
        for (let index = start; index < pending.length; index++) {
          current();
          if (!active()) break;
          const item = pending[index];
          try {
            const result = await this.lookupCod(owner, item.shipmentId, item.fingerprint, active);
            current();
            if (result.state !== 'MATCHED') throw new CourierApiError({ status: 409, code: 'COD_RECEIPT_REQUIRED' });
            receipts.push({ collectionId: result.collectionId, collectedAt: result.collectedAt });
          } catch (error) {
            current();
            // Neither a missing route nor an unavailable source establishes absence.
            // Only an explicit new action may inspect the untouched suffix of this exact snapshot.
            if (!(error instanceof CourierApiError && error.fromHttpResponse
              && (error.status === 404 || error.status === 503))) throw error;
            const next = index + 1 < pending.length ? batch(index + 1, receipts) : undefined;
            return { receipts, unresolved: index + 1 - receipts.length, next };
          }
        }
        return { receipts, unresolved: pending.length - receipts.length };
      },
    });
    return batch(0, []);
  }

  // Explicit lookup only. A closed assignment may be absent from the current load list.
  recoverStoredCod(owner: CodPartition, shipmentId?: string) {
    return this.lookupCod(owner, shipmentId);
  }

  private async lookupCod(owner: CodPartition, shipmentId?: string, fingerprint?: string, active = () => true) {
    const scope = Object.freeze({ ...owner });
    const { courierId, siteId, origin } = scope;
    if (origin !== this.api.origin) throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
    const journal = this.codStore;
    if (!journal || !this.api.recoverStoredCodReceipt)
      throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    // runAuthenticated can call back again after a 401. A direct lookup, like a
    // batch lookup, must not follow a replacement command during that refresh.
    let first: string | undefined;
    const found = await this.withCodScope(courierId, siteId, async (token, current) => {
      const original = await journal.find(scope, shipmentId, fingerprint);
      if (!original || (shipmentId !== undefined && original.shipmentId !== shipmentId) || !active()) return null;
      const command = JSON.stringify(original);
      if (first !== undefined && first !== command) return null;
      first = command;
      current();
      const receipt = await this.api.recoverStoredCodReceipt!(token, origin, original);
      return { receipt, original };
    });
    if (!found) return { state: 'UNVERIFIED' as const };
    if (found.receipt.state !== 'MATCHED') throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
    await this.clearCod(journal, scope, found.original);
    this.submittedShipments.add(found.original.shipmentId);
    return found.receipt;
  }

  async recoverCodReceipt(lookup: CourierCodLookup) {
    const saved = Object.freeze({ ...lookup });
    const { courierId, siteId } = saved.requested.facts;
    const receipt = await this.withCodScope(courierId, siteId, token => {
      if (!this.api.recoverCourierCodReceipt)
        throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
      return this.api.recoverCourierCodReceipt(token, saved, courierId, siteId);
    });
    if (receipt.state === 'MATCHED' && this.codStore)
      await this.clearCod(this.codStore, { origin: saved.origin, courierId, siteId }, originalCodRequest(saved));
    return receipt;
  }
  list(params?: { after?: string; limit?: number }): Promise<CourierDeliveryPage> {
    const operation = this.api.getCourierDeliveryAssignments;
    return this.read(token => operation ? operation(token, params)
      : Promise.reject(new CourierApiError({ status: 503, code: 'ASSIGNMENT_UNAVAILABLE' })), value => value.items);
  }
  detail(id: string): Promise<CourierDeliveryLoad> {
    const operation = this.api.getCourierDeliveryLoad;
    return this.read(token => operation ? operation(token, id)
      : Promise.reject(new CourierApiError({ status: 503, code: 'ASSIGNMENT_UNAVAILABLE' })), value => [value.assignment]);
  }
}
