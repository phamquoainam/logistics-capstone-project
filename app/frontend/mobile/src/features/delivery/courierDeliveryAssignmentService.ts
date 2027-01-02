import { CourierApiError, siteAllows, type CourierSite, type CourierCodQuery, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { deliveryUuid, type CourierDeliveryLoad, type CourierDeliveryPage } from './courierDeliveryAssignments';
import { matchesCodDetail, originalCodRequest, parseCourierCodDetail, type CourierCodLookup } from './courierCodCollection';
import { paymentReason, type FailureObservation } from './courierFailureObservation';
import type { CourierDeliveryCompletionService } from './courierDeliveryCompletionService';
import { handbackEnvelope, type HandbackCommand, type HandbackConfirmation,
  handbackRequestEnvelope, type HandbackRequestCommand, type HandbackSelection } from '../returns/courierHandbacks';
import { failureEnvelope, type FailureCommand, type FailureResult } from './courierFailureReport';
import { remittanceInstant, type RemittanceShift, type SelectionQuery } from './courierRemittanceSelection';
import type { CorrectionCommand, CorrectionOffer, Holder, HolderStatement, remittanceCommands } from './courierRemittanceSubmission';
import type { ReceiptLookup, lookupRemittanceReceipt } from './courierRemittanceHistory';
import { reviewCourierRemittance } from './courierRemittanceReview';
import { bindRemittanceOriginal } from './courierRemittanceOriginal';
import type { CodPartition, CodReceiptStore } from './courierCodReceiptStore';
import type { DeliveryJournal } from '../../platform/secure-storage/deliveryReceiptJournal';
import { parseCourierCompletionDetail, sameCompletionReference } from './courierDeliveryCompletion';

export function canReadRemittance(site: CourierSite) {
  return site.type === 'STATION' && siteAllows(site, 'COD_REMITTANCE_READ');
}

export function canSelectCollections(site: CourierSite) {
  return canReadRemittance(site) && siteAllows(site, 'COD_REMITTANCE_SUBMIT');
}

function canReadAssignment(site: CourierSite) {
  return site.type === 'STATION' && siteAllows(site, 'DELIVERY_ASSIGNMENT_READ');
}

export function canReceiveLoad(site: CourierSite) {
  return canReadAssignment(site) && siteAllows(site, 'DELIVERY_LOAD_CONFIRM');
}

export function canConfirmDelivery(site: CourierSite) {
  return canReadAssignment(site) && siteAllows(site, 'DELIVERY_CONFIRM');
}

function canReportFailure(site: CourierSite) {
  return canReadAssignment(site) && siteAllows(site, 'DELIVERY_FAILURE_CONFIRM');
}

function canReadCollection(site: CourierSite) {
  return canConfirmDelivery(site) && siteAllows(site, 'COD_COLLECTION_READ');
}

export function canConfirmCollection(site: CourierSite) {
  return canReadCollection(site) && siteAllows(site, 'COD_COLLECTION_CONFIRM');
}

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>
  & Partial<Pick<CourierAuthSessionManager, 'getCredentialRevision' | 'captureCurrentSession'>>;
type OriginalArgs = Parameters<typeof bindRemittanceOriginal>;
type Quote = Awaited<ReturnType<ReturnType<typeof remittanceCommands>['review']>>;
type History = Awaited<ReturnType<typeof lookupRemittanceReceipt>>;
type Remittance = {
  lookup: ReceiptLookup; shift: RemittanceShift; requestId?: string; busy: boolean;
  statements: Map<string, HolderStatement>; history?: History; historyCurrent: boolean;
  corrections?: CorrectionCommand[]; preview?: { item: CorrectionOffer; revision?: symbol };
};
const remittanceConflict = () => new CourierApiError({ status: 409, code: 'REMITTANCE_CONTEXT_CHANGED' });

function countedDifference({ declaredVnd, dueVnd, count }: History['lines'][number]) {
  return declaredVnd === dueVnd && count?.discrepancy && (count.outstandingVnd > 0 || count.excessVnd > 0);
}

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
    snapshot.sites.map(site => [site.id, site.type, site.version, site.permissions]).sort((a, b) => String(a[0]).localeCompare(String(b[0])))]);
}

/** Original native session only. Late results cannot restore a prior account/scope. */
export class CourierDeliveryAssignmentService {
  private generation = 0;
  private currentScope: string;
  private readonly scopeListeners = new Set<() => void>();
  private unsubscribe?: () => void;
  constructor(private readonly api: CourierNativeApiClient, private readonly session: Session,
    private readonly codStore?: CodReceiptStore, private readonly journal?: DeliveryJournal) {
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
    if (!this.routesHandbacks || !station || !siteAllows(station, 'DELIVERY_HANDBACK_CONFIRM') || !courierId || !origin || snapshot.status !== 'AUTHENTICATED'
      || snapshot.subject?.accountId !== courierId) throw denied();
    const initial = scope(snapshot);
    const current = () => {
      if (generation !== this.generation || this.api.origin !== origin || initial !== scope(this.session.getSnapshot()))
        throw denied();
    };
    return { origin, station, courierId, current, generation };
  }

  async pendingHandbacks(siteId: string, after: string | null = null) {
    const { station, courierId, current, generation, origin } = this.handbackScope(siteId);
    if (this.journal) {
      const persisted = await this.journal({ courierId, origin, siteId }, rows =>
        rows.filter(row => row.kind === 'confirmation'), true);
      current();
      for (const { original } of persisted) {
        handbackEnvelope(original);
        const { selection } = original;
        if (original.origin !== origin || original.courierId !== courierId || selection.stationId !== siteId)
          throw new Error('INVALID_HANDBACK');
        const slot = [origin, courierId, siteId, selection.requestId].join('|');
        if (!this.handbacks.has(slot)) {
          this.offered.set(selection, generation);
          this.handbacks.set(slot, { original });
        }
      }
    }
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
      const result = await this.read(async token => {
        current();
        if (!active()) throw conflict();
        // Authentication refresh may invoke this callback twice. Once sent,
        // only the same read-only lookup may run, even on the refreshed token.
        const lookup = input === 'receipt' || this.handbacks.has(slot);
        if (!lookup) {
          if (this.journal) {
            await this.journal({ origin, courierId, siteId }, rows => {
              if (rows.some(row => row.original.key === original.key
                || (row.kind === 'confirmation' && row.original.selection.requestId === requestId))) throw conflict();
              rows.push({ kind: 'confirmation', original });
            });
            current();
          }
          this.handbacks.set(slot, { original });
          if (!active()) throw conflict();
        }
        return this.api.courierHandback!(token, original, lookup ? 'receipt' : 'confirm');
      }, () => [{ siteId, courierId }]);
      current();
      if (saved?.receipt && (saved.receipt.confirmationId !== result.confirmationId
        || saved.receipt.confirmedAt !== result.confirmedAt))
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      if (active() && this.journal) {
        await this.journal({ origin, courierId, siteId }, rows => {
          for (let index = rows.length - 1; index >= 0; index--) {
            const row = rows[index];
            if (row.kind === 'confirmation' && row.original.key === original.key) rows.splice(index, 1);
            else if (row.kind === 'request' || row.kind === 'failure') {
              const ref = row.original.selected;
              if (selection.parcels.some(p => p.parcelId === ref.parcelId && p.assignmentId === ref.assignmentId
                && p.assignmentVersion === ref.assignmentVersion)) rows.splice(index, 1);
            }
          }
        });
        current();
      }
      if (active()) this.handbacks.set(slot, { original, receipt: result });
      return result;
    } finally {
      this.confirming.delete(slot);
    }
  }

  private readonly submittedShipments = new Set<string>();

  private codGuard(courierId: string, siteId: string, allowed?: (site: CourierSite) => boolean) {
    this.watch();
    const generation = this.generation;
    // A session refresh may re-enter this callback. Recheck scope before every transmission.
    return () => {
      const current = this.session.getSnapshot();
      if (this.generation !== generation || current.status !== 'AUTHENTICATED'
        || current.accountId !== courierId || current.subject?.accountId !== courierId
        || !current.sites.some(site => site.id === siteId && site.type === 'STATION' && (!allowed || allowed(site))))
        throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
    };
  }

  private withCodScope<T>(courierId: string, siteId: string, operation: (token: string, current: () => void) => Promise<T>,
    allowed?: (site: CourierSite) => boolean) {
    const requireCurrent = this.codGuard(courierId, siteId, allowed);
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

  get durableReceipts() { return !!this.journal; }

  async restoreRemittances(courierId: string, stationId: string) {
    const origin = this.api.origin;
    if (!this.journal || !this.canSubmitRemittance || !origin) throw remittanceConflict();
    const current = this.codGuard(courierId, stationId, canReadRemittance);
    current();
    const saved = await this.journal({ origin, courierId, siteId: stationId },
      rows => rows.filter(row => row.kind === 'fund'), true);
    current();
    for (const { original: { key, quote, entries }, holders, corrections } of saved) {
      if (quote.stationId !== stationId || quote.courierId !== courierId) throw remittanceConflict();
      if (this.remittances.has(key)) continue;
      // The historical review binds a receipt only. It is never offered for submission.
      const lookup = this.bindOriginal(key, reviewCourierRemittance(quote, quote, entries), quote, quote);
      const statements = new Map<string, HolderStatement>();
      for (const statement of holders) {
        if (statement.origin !== origin || statement.courierId !== courierId || statement.stationId !== stationId
          || statements.has(statement.collectionId) || !entries.some(row => row.collectionId === statement.collectionId))
          throw remittanceConflict();
        statements.set(statement.collectionId, statement);
      }
      const { shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, startsAt, endsAt } = quote;
      const shift = { shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, startsAt, endsAt };
      this.remittances.set(key, { lookup, shift, busy: false, statements, corrections, historyCurrent: false });
    }
  }

  async reviewRemittance(courierId: string, stationId: string, shift: RemittanceShift,
    ids: readonly string[], active: () => boolean) {
    if (!this.canSubmitRemittance) throw remittanceConflict();
    const revision = this.session.getCredentialRevision!();
    const requireStation = this.codGuard(courierId, stationId, canSelectCollections);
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
      || snapshot.subject?.accountId !== courierId || !snapshot.sites.some(s => s.id === stationId && canReadRemittance(s))) return [];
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
        if (this.journal) {
          const { origin } = lookup.reader;
          const submitted = lookup.bound(lookup.reader, key).submitted;
          await this.journal({ origin, courierId, siteId: stationId }, rows => {
            if (rows.some(row => row.original.key === key || (row.kind === 'fund'
              && row.original.entries.some(entry => ids.includes(entry.collectionId))))) throw remittanceConflict();
            rows.push({ kind: 'fund', original: { key, quote: fresh, entries: submitted }, holders: [] });
          });
          check();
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
    record.preview = undefined;
    try {
      const history = await this.readOriginal(record.lookup)(active);
      if (record.requestId && history.requestId !== record.requestId) throw remittanceConflict();
      if (record.history && !consistentHistory(record.history, history)) throw remittanceConflict();
      if ([...record.statements.values()].some(statement => statement.requestId !== history.requestId))
        throw remittanceConflict();
      if (this.journal && history.lines.every(row => row.count && !countedDifference(row))) {
        const { reader, bound } = record.lookup;
        await this.journal({ origin: reader.origin, courierId: reader.courierId, siteId: reader.stationId }, rows => {
          const index = rows.findIndex(row => row.kind === 'fund' && row.original.key === key);
          if (index !== -1) rows.splice(index, 1);
        });
        bound(reader, key);
        if (!active()) throw remittanceConflict();
      }
      record.requestId = history.requestId;
      const receipt = Object.freeze({ ...history, shiftId: record.shift.shiftId });
      record.history = receipt;
      record.historyCurrent = true;
      return receipt;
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
    const requireSubmit = this.codGuard(courierId, stationId, canSelectCollections);
    requireSubmit();
    const prior = record.statements.get(collectionId);
    if (choice !== 'receipt' && prior) throw remittanceConflict();
    const statement = choice === 'receipt' ? prior : Object.freeze({ ...choice, stationId, courierId, origin: reader.origin,
      shift: record.shift, requestId: history.requestId, collectionId });
    if (!statement) throw remittanceConflict();
    record.busy = true;
    try {
      const result = await this.withCodScope(courierId, stationId, async token => {
        bound(reader, key);
        if (!active()) throw remittanceConflict();
        const action = record.statements.has(collectionId) ? 'receipt' : 'declare';
        if (this.journal && action === 'declare') {
          await this.journal({ origin: reader.origin, courierId, siteId: stationId }, rows => {
            const row = rows.find(row => row.kind === 'fund' && row.original.key === key);
            if (row?.kind !== 'fund' || row.holders.some(old => old.collectionId === collectionId || old.key === statement.key))
              throw remittanceConflict();
            row.holders.push(statement);
          });
          bound(reader, key);
          if (!active()) throw remittanceConflict();
        }
        requireSubmit();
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

  correctionAction(key: string, line: History['lines'][number]) {
    const record = this.remittances.get(key);
    if (!this.journal || !countedDifference(line) || !record?.historyCurrent || !record.history?.lines.includes(line)
      || !this.session.getSnapshot().sites.some(s => s.id === record.lookup.reader.stationId
        && s.type === 'STATION' && s.permissions?.includes('COD_REMITTANCE_READ'))) return null;
    return record.corrections?.some(c => c.item.collectionId === line.collectionId)
      ? 'receipt' as const : 'preview' as const;
  }

  async remittanceCorrection(key: string, history: History, collectionId: string,
    action: 'preview' | 'receipt' | { item: CorrectionOffer; key: string }, active: () => boolean) {
    const record = this.remittances.get(key);
    const line = history.lines.find(row => row.collectionId === collectionId);
    if (!this.journal || !record || record.busy || !record.historyCurrent || record.history !== history
      || !line?.count || !this.correctionAction(key, line)) throw remittanceConflict();
    const { bound, reader } = record.lookup;
    const { origin, courierId, stationId } = reader;
    const count = line.count;
    const check = () => {
      bound(reader, key);
      if (!active() || this.remittances.get(key) !== record) throw remittanceConflict();
    };
    const verify = (item: CorrectionOffer) => {
      if (item.collectionId !== collectionId || item.differenceVnd !==
        (item.step === 'SUBMIT_SHORTAGE' ? count.outstandingVnd : count.excessVnd)) throw remittanceConflict();
    };
    let original = record.corrections?.find(c => c.item.collectionId === collectionId);
    if ((action === 'receipt') !== !!original || (typeof action === 'object'
      && (record.preview?.item !== action.item || record.preview.revision !== this.session.getCredentialRevision?.()
        || !deliveryUuid(action.key)))) throw remittanceConflict();
    check();
    record.busy = true;
    record.preview = undefined;
    try {
      const result = await this.withCodScope(courierId, stationId, async token => {
        check();
        const commands = this.api.remittanceCommands!(token);
        if (action === 'preview') return commands.previewCorrection(stationId, collectionId);
        // A session refresh or lost response can only read the original receipt.
        const lookup = !!original;
        if (!original && typeof action === 'object') {
          verify(action.item);
          const command = Object.freeze({ ...action, requestId: history.requestId, countId: count.receiptId });
          await this.journal!({ origin, courierId, siteId: stationId }, rows => {
            const row = rows.find(entry => entry.kind === 'fund' && entry.original.key === key);
            if (row?.kind !== 'fund' || rows.some(entry => entry.original.key === command.key)
              || row.holders.some(holder => holder.key === command.key)
              || row.corrections?.some(c => c.item.collectionId === collectionId || c.key === command.key))
              throw remittanceConflict();
            (row.corrections ??= []).push(command);
          });
          original = command;
          (record.corrections ??= []).push(command);
          check();
        }
        if (!original || original.requestId !== history.requestId || original.countId !== count.receiptId)
          throw remittanceConflict();
        verify(original.item);
        return commands.correction(stationId, original, lookup ? 'receipt' : 'confirm');
      }, canReadRemittance);
      check();
      if ('receiptId' in result) {
        if (remittanceInstant(result.recordedAt)! < remittanceInstant(count.countedAt)!) throw remittanceConflict();
      } else {
        verify(result);
        record.preview = { item: result, revision: this.session.getCredentialRevision?.() };
      }
      return result;
    } finally { record.busy = false; }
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
    const current = this.codGuard(courierId, stationId, canSelectCollections);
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
    const station = this.codGuard(courierId, stationId, canReadRemittance);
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

  // Recovery always re-reads a receipt. Never trust a result cached by a previous session.
  private readonly failures = new Map<string, FailureCommand | (FailureResult & Pick<FailureCommand, 'cod' | 'codParcelIds'>)>();
  private readonly checking = new Set<string>();
  private readonly handbackRequests = new Map<string, { original: HandbackRequestCommand; receipt?: HandbackSelection }>();
  private readonly requestingHandback = new Set<string>();

  get routesHandbackRequests() { return !!this.api.courierHandbackRequest && this.routesHandbacks && this.routesFailures; }

  canRequestHandback(siteId: string) {
    return this.routesHandbackRequests && this.session.getSnapshot().sites.some(site =>
      site.id === siteId && site.type === 'STATION' && siteAllows(site, 'DELIVERY_HANDBACK_CONFIRM'));
  }

  handbackRequestStatus(load: CourierDeliveryLoad, selected: CourierCodQuery['selected']) {
    const { slot, siteId } = this.failureScope(load, selected);
    this.handbackScope(siteId);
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
      selected: Object.freeze({ ...selected }), key: input.key,
      ...(failed?.cod && { codParcelIds: failed.codParcelIds }),
    });
    if (failed?.cod || original.codParcelIds) this.requireCodGroup(load, selected.shipmentId, original.codParcelIds);
    handbackRequestEnvelope(original);
    this.requestingHandback.add(slot);
    try {
      const result = await this.read(async token => {
        current();
        if (!active()) throw conflict();
        const lookup = input === 'receipt' || this.handbackRequests.has(slot);
        if (!lookup) {
          if (this.journal) {
            await this.journal({ courierId, origin, siteId }, rows => {
              if (rows.some(row => row.original.key === original.key || (row.kind === 'request'
                && sameCompletionReference(row.original.selected, selected)))) throw conflict();
              rows.push({ kind: 'request', original });
            });
            current();
          }
          this.handbackRequests.set(slot, { original });
          if (!active()) throw conflict();
        }
        return this.api.courierHandbackRequest!(token, original, station.version, lookup ? 'receipt' : 'request');
      }, () => [{ courierId, siteId }]);
      current();
      if (saved?.receipt && JSON.stringify(saved.receipt) !== JSON.stringify(result))
        throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
      this.handbackRequests.set(slot, { original, receipt: result });
      return result;
    } finally { this.requestingHandback.delete(slot); }
  }

  private requireCodGroup(load: CourierDeliveryLoad, shipmentId: string, ids?: readonly string[]) {
    const members = load.assignment.items.filter(item => item.binding.shipmentId === shipmentId);
    if (!Array.isArray(ids) || ids.length !== members.length || new Set(ids).size !== ids.length
      || members.some(({ binding }) => !ids.includes(binding.parcelId)))
      throw new CourierApiError({ status: 409, code: 'FAILURE_CONTEXT_CHANGED' });
  }

  private failureScope(load: CourierDeliveryLoad, selected: CourierCodQuery['selected'], allowed?: (site: CourierSite) => boolean) {
    const { courierId, siteId, id, version, items } = load.assignment;
    const { origin } = this.api;
    if (!this.api.courierFailure || !this.api.getCourierCollectionMode || !origin || id !== selected.assignmentId
      || version !== selected.assignmentVersion || !items.some(({ binding }) =>
        binding.shipmentId === selected.shipmentId && binding.parcelId === selected.parcelId))
      throw new CourierApiError({ status: 403, code: 'FAILURE_CONTEXT_CHANGED' });
    const current = this.codGuard(courierId, siteId, allowed);
    current();
    return { current, courierId, siteId, origin,
      slot: JSON.stringify([origin, courierId, siteId, id, version, selected.shipmentId, selected.parcelId]) };
  }

  get routesFailures() { return !!this.api.courierFailure && this.routesCollections; }

  canReportFailure(siteId: string) {
    return this.routesFailures && this.session.getSnapshot().sites.some(site => site.id === siteId && canReportFailure(site));
  }

  async restoreFailure(load: CourierDeliveryLoad, selected: CourierCodQuery['selected']) {
    if (!this.journal) return;
    const { current, courierId, origin, siteId, slot } = this.failureScope(load, selected);
    const persisted = await this.journal({ courierId, origin, siteId }, rows =>
      rows.filter(row => row.kind === 'failure' || row.kind === 'request'), true);
    current();
    for (const row of persisted) {
      const command = row.original;
      if (command.courierId !== courierId || command.origin !== origin || command.siteId !== siteId)
        throw new Error('INVALID_DELIVERY_SCOPE');
      if (row.kind === 'failure' && row.original.cod && command.selected.shipmentId === selected.shipmentId
        && command.selected.assignmentId === selected.assignmentId && !sameCompletionReference(command.selected, selected))
        throw new CourierApiError({ status: 409, code: 'COD_FAILURE_RECEIPT_REQUIRED' });
      if (!sameCompletionReference(command.selected, selected)) continue;
      if (command.codParcelIds) this.requireCodGroup(load, selected.shipmentId, command.codParcelIds);
      if (row.kind === 'failure') {
        // An unresolved command still blocks a second outcome after a grant is revoked.
        if (!this.canReportFailure(siteId)) throw new CourierApiError({ status: 403, code: 'FAILURE_CONTEXT_CHANGED' });
        failureEnvelope(row.original);
        if (!this.failures.has(slot)) this.failures.set(slot, row.original);
      } else if (this.canRequestHandback(siteId)) {
        handbackRequestEnvelope(row.original);
        if (!this.handbackRequests.has(slot)) this.handbackRequests.set(slot, { original: row.original });
      }
    }
  }

  failureStatus(load: CourierDeliveryLoad, selected: CourierCodQuery['selected']) {
    const { slot, siteId } = this.failureScope(load, selected);
    const saved = this.failures.get(slot);
    if (saved && !this.canReportFailure(siteId)) throw new CourierApiError({ status: 403, code: 'FAILURE_CONTEXT_CHANGED' });
    return !saved ? null : 'attemptId' in saved ? saved : 'unknown' as const;
  }

  async submitFailure(load: CourierDeliveryLoad, selected: CourierCodQuery['selected'],
    input: { observation: FailureObservation; key: string; confirmed: true;
      cod?: { query: CourierCodQuery; service: CourierDeliveryCompletionService } } | 'receipt', active: () => boolean) {
    const { current, courierId, siteId, origin, slot } = this.failureScope(load, selected, canReportFailure);
    const saved = this.failures.get(slot);
    if (this.checking.has(slot) || (input === 'receipt' ? !saved || 'attemptId' in saved : !!saved))
      throw new CourierApiError({ status: 409, code: 'FAILURE_RECEIPT_REQUIRED' });
    let original: FailureCommand = input === 'receipt' ? saved as FailureCommand : Object.freeze({
      courierId, siteId, origin, selected: Object.freeze({ ...selected }), key: input.key,
      observation: Object.freeze({ ...input.observation }), confirmed: input.confirmed,
      ...(input.cod && { cod: true as const }),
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
          const blocked = () => new CourierApiError({ status: 409, code: 'FAILURE_CONTEXT_CHANGED' });
          if (mode !== (input.cod ? 'COD' : 'NON_COD') || (!input.cod && paymentReason(input.observation.reason)))
            throw new CourierApiError({ status: 403, code: 'FAILURE_CONTEXT_CHANGED' });
          if (input.cod) {
            const { query, service } = input.cod;
            if (!this.journal || query.origin !== origin || !sameCompletionReference(query.selected, selected)) throw blocked();
            await this.requireNoCodReceipt({ origin, courierId, siteId }, selected.shipmentId);
            ensureActive();
            if (await service.pending()) throw blocked();
            const details = [];
            for (const { binding } of load.assignment.items) {
              if (binding.shipmentId !== selected.shipmentId) continue;
              ensureActive();
              const detail = parseCourierCompletionDetail(await service.detail(load, binding), { ...selected, ...binding });
              if (detail.state !== 'NONE' || detail.acceptedPodId) throw blocked();
              details.push(detail);
            }
            ensureActive();
            const { body, headers } = await this.codDetail({ ...query, details });
            const live = parseCourierCodDetail(body, headers, query.release, courierId, siteId, selected.shipmentId, details);
            if (live.state !== 'AWAITING_POD') throw blocked();
            const { bookedParcelIds } = live.pending.terms;
            this.requireCodGroup(load, selected.shipmentId, bookedParcelIds);
            original = Object.freeze({ ...original, codParcelIds: bookedParcelIds });
            ensureActive();
          }
          if (original.observation.proposedAt) {
            const wait = Date.parse(original.observation.proposedAt) - Date.now();
            if (wait <= 0 || wait >= 86400000) throw blocked();
          }
          if (this.journal) {
            await this.journal({ courierId, origin, siteId }, rows => {
              if (rows.some(row => row.original.key === original.key || (row.kind === 'failure'
                && (sameCompletionReference(row.original.selected, selected) || (original.cod
                  && row.original.selected.assignmentId === selected.assignmentId
                  && row.original.selected.shipmentId === selected.shipmentId)))))
                throw new CourierApiError({ status: 409, code: 'FAILURE_RECEIPT_REQUIRED' });
              rows.push({ kind: 'failure', original });
            });
            ensureActive();
          }
          this.failures.set(slot, original);
        }
        sent = true;
        return this.api.courierFailure!(token, original, input === 'receipt' ? 'receipt' : 'report');
      }, () => [{ courierId, siteId }]);
      current();
      const receipt = original.cod ? { ...result, cod: true as const, codParcelIds: original.codParcelIds } : result;
      this.failures.set(slot, receipt);
      return receipt;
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

  canConfirmCollection(siteId: string) {
    return this.session.getSnapshot().sites.some(site => site.id === siteId && canConfirmCollection(site));
  }

  async requireNoCodReceipt(owner: CodPartition, shipmentId: string) {
    const current = this.codGuard(owner.courierId, owner.siteId, canReadCollection);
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
    }, canReadCollection);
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
    }, canConfirmCollection);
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
    const current = this.codGuard(courierId, siteId, canConfirmCollection);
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
    }, canConfirmCollection);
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
    }, canConfirmCollection);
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
