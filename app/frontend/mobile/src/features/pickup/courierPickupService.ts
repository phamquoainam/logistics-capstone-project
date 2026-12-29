import * as Crypto from 'expo-crypto';
import type { PickupScanQueue } from './pickupScanQueue';
import { siteAllows, CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import { clearPickup, pendingPickup, pickupIntent, reserveQueuedScan, savePickup,
  type PendingPickup } from '../../platform/secure-storage/courierPickupStorage';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { parsePickupDetail, validPickupSelection, pickupCommand, pickupLookup, parsePickupReceipt,
  parsePickupPage, validPickupCursor, type PickupPage, parsePickupTeam,
  parsePickupHandovers, validHandoverQuery, type HandoverState,
  type PickupDetail, type PickupSelection, type PickupLookup, type PickupCommand, type PickupReceipt } from './courierPickup';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;

function canConfirm(snapshot: CourierAuthSnapshot, stationId: string) {
  return snapshot.sites.some(site => site.id === stationId && site.type === 'STATION'
    && siteAllows(site, 'PICKUP_TASK_READ') && siteAllows(site, 'PICKUP_CONFIRM'));
}

function stationScope(snapshot: CourierAuthSnapshot, stationId?: string): string | null {
  const sites = snapshot.sites.filter(site => site.type === 'STATION' && siteAllows(site, 'PICKUP_TASK_READ') && (stationId === undefined || site.id === stationId));
  if (snapshot.status !== 'AUTHENTICATED' || !snapshot.accountId || snapshot.subject?.accountId !== snapshot.accountId
    || !sites.length || new Set(snapshot.sites.map(site => site.id)).size !== snapshot.sites.length) return null;
  return JSON.stringify([snapshot.accountId, snapshot.subject.securityVersion, sites.map(site => [site.id,site.version,site.permissions]).sort()]);
}

/** Never persist the open detail. Bind offline scans to a successful read in this screen. */
export class CourierPickupService {
  private generation = 0;
  private disposed = false;
  private unknown?: PendingPickup;
  // The original online command stores no slot on disk. After restart the
  // server checks the historical assignment, even if the task is now closed.
  private issuedSlot?: { pending: PendingPickup; slot: PickupSelection['slot'] };
  private opened?: { turn: number; scope: string | null; detail: PickupDetail };
  constructor(private readonly api: Pick<CourierNativeApiClient, 'origin' | 'getCourierPickupAssignments'
    | 'getCourierPickupDetail' | 'commandCourierPickup' | 'recoverCourierPickup' | 'getCourierPickupHandovers' | 'getPickupTeam'>,
    private readonly session: Session, readonly showCommands = false, private readonly queue?: PickupScanQueue,
    readonly showHandovers = false, readonly showTeam = false, readonly showPersonal = true) {}

  dismiss(): void { this.generation++; this.unknown = undefined; this.opened = undefined; }
  dispose(): void { this.disposed = true; this.issuedSlot = undefined; this.dismiss(); }

  // Observe every transition. React can batch a revocation and restoration
  // into a single render with the same account and Station props.
  onScopeChange(invalidate: () => void) {
    let scope = stationScope(this.session.getSnapshot());
    return this.session.subscribe(snapshot => {
      const next = stationScope(snapshot);
      if (scope === next) return;
      scope = next;
      invalidate();
    });
  }

  async list(after?: string, limit = 25): Promise<PickupPage> {
    this.opened = undefined;
    const read = this.api.getCourierPickupAssignments;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    if (!validPickupCursor(after, limit)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    return this.atStation(++this.generation, undefined, async (token, check) => {
      const value = await read(token, after, limit);
      check();
      let page: PickupPage;
      try { page = parsePickupPage(value, limit, after); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
      const stations = new Set(this.session.getSnapshot().sites.filter(site => site.type === 'STATION' && siteAllows(site, 'PICKUP_TASK_READ')).map(site => site.id));
      if (page.items.some(item => !stations.has(item.stationId)))
        throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
      return page;
    });
  }

  async team(stationId: string) {
    this.opened = undefined;
    const read = this.api.getPickupTeam;
    if (!this.showTeam || !read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    return this.atStation(++this.generation, stationId, async (token, check) => {
      const result = await read(token, stationId);
      check();
      try { return parsePickupTeam(result); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    });
  }

  async handovers(stationId: string, state: HandoverState, after?: string, limit = 10) {
    this.opened = undefined;
    const read = this.api.getCourierPickupHandovers;
    if (!this.showHandovers || !read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    if (!validHandoverQuery(stationId, state, limit, after))
      throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    return this.atStation(++this.generation, stationId, async (token, check) => {
      const page = await read(token, stationId, state, limit, after);
      check();
      try { return parsePickupHandovers(page, stationId, state, limit, after); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    });
  }

  async detail(selection: PickupSelection): Promise<PickupDetail> {
    const read = this.api.getCourierPickupDetail;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    this.opened = undefined;
    const turn = this.generation + 1;
    const result = await this.scoped(selection, async (token, expected) => {
      const value = await read(token, expected);
      try { return parsePickupDetail(value, expected); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    });
    if (this.showQueue && this.generation === turn)
      this.opened = { turn, scope: stationScope(this.session.getSnapshot(), result.stationId), detail: parsePickupDetail(result, selection) };
    return result;
  }

  get showQueue() { return this.showCommands && !!this.queue; }

  // Storage can resolve after the Station was revoked and restored. Retire
  // only this turn, even when no panel is mounted to observe the transition.
  private watchLocalScope(turn: number) {
    return this.onScopeChange(() => {
      if (turn === this.generation) this.dismiss();
    });
  }

  async queued() {
    const owner = this.owner();
    const scope = stationScope(this.session.getSnapshot());
    if (!this.queue || !this.showQueue || !scope) throw new Error('PICKUP_QUEUE_DISABLED');
    const turn = this.generation;
    const unsubscribe = this.watchLocalScope(turn);
    try {
      const rows = await this.queue.list(owner);
      const now = this.session.getSnapshot();
      if (this.disposed || turn !== this.generation || scope !== stationScope(now))
        throw new CourierApiError({ status: 409, code: 'PICKUP_SELECTION_CHANGED' });
      return rows.filter(row => canConfirm(now, row.stationId));
    } finally { unsubscribe(); }
  }

  private requireConfirmation(stationId: string) {
    if (!canConfirm(this.session.getSnapshot(), stationId))
      throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
  }

  async queueScan(task: PickupSelection, input: PickupCommand) {
    this.requireConfirmation(task.stationId);
    const opened = this.opened;
    const owner = this.owner();
    const queue = this.queue;
    if (!queue || !this.showQueue || !opened || !opened.scope) throw new Error('PICKUP_QUEUE_DISABLED');
    const check = () => {
      if (opened.turn !== this.generation || opened.scope !== stationScope(this.session.getSnapshot(), task.stationId))
        throw new Error('PICKUP_SELECTION_CHANGED');
    };
    check();
    const unsubscribe = this.watchLocalScope(opened.turn);
    try {
      const saved = await reserveQueuedScan(owner, () => queue.enqueue(owner, task, opened.detail, input, check));
      check();
      return saved;
    } finally { unsubscribe(); }
  }

  async syncScan(stationId: string, key: string) {
    const queue = this.queue;
    if (!queue || !this.showQueue) throw new Error('PICKUP_QUEUE_DISABLED');
    const owner = this.owner();
    this.requireConfirmation(stationId);
    const reconcile = queue.beginSync(owner, stationId, key, this.api);
    return this.atStation(++this.generation, stationId, async (token, check) => {
      if (await pendingPickup(owner)) throw new Error('PICKUP_RECOVERY_REQUIRED');
      check();
      return reconcile(token, check);
    });
  }

  private owner() {
    const { accountId, subject, status } = this.session.getSnapshot();
    if (this.disposed || status !== 'AUTHENTICATED' || !accountId || subject?.accountId !== accountId)
      throw new CourierApiError({ status: 401, code: 'SESSION_INVALID' });
    if (!this.api.origin) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    return { accountId, origin: this.api.origin };
  }

  /** The panel must resolve an earlier key before offering a new action, including after restart. */
  async resume() {
    try { return { receipt: await this.recoverPending(), unresolved: null }; }
    catch (error) {
      const saved = this.unknown;
      if (!saved || !(error instanceof CourierApiError) || error.code !== 'PICKUP_OUTCOME_UNKNOWN') throw error;
      return { receipt: null, unresolved: { stationId: saved.stationId, lookup: pickupLookup(saved.lookup) } };
    }
  }

  async perform(selection: PickupSelection, detail: PickupDetail, command: PickupCommand, retry: boolean) {
    if (!this.showCommands) throw new Error('PICKUP_COMMAND_DISABLED');
    if (retry) return this.retry(selection, detail, command);
    const ref = { operationKey: Crypto.randomUUID().toLowerCase(), assignmentId: selection.assignmentId,
      assignmentVersion: selection.assignmentVersion };
    const lookup: PickupLookup = command.kind === 'SCAN' ? { ...ref, kind: 'SCAN', parcelId: command.body.parcelId }
      : command.kind === 'FAIL' ? { ...ref, kind: 'FAIL', reason: command.body.reason } : { ...ref, kind: 'COLLECT' };
    return this.submit(selection, detail, lookup, command);
  }

  submit(selection: PickupSelection, detail: PickupDetail, lookup: PickupLookup, input: PickupCommand) {
    return this.send(selection, detail, lookup, input, false);
  }

  /** Only an explicit user retry after an unresolved lookup can reuse the original key. */
  async retry(selection: PickupSelection, detail: PickupDetail, input: PickupCommand) {
    const pending = this.unknown;
    this.unknown = undefined;
    const owner = this.owner();
    if (!pending || pending.origin !== owner.origin || pending.accountId !== owner.accountId
      || pending.stationId !== selection.stationId) throw new Error('PICKUP_RECOVERY_REQUIRED');
    return this.send(selection, detail, pending.lookup, input, true);
  }

  private async send(selection: PickupSelection, detail: PickupDetail, lookup: PickupLookup,
    input: PickupCommand, retry: boolean): Promise<PickupReceipt> {
    const write = this.api.commandCourierPickup;
    if (!write) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    let ref: PickupLookup, command: PickupCommand;
    try {
      ref = pickupLookup(lookup);
      command = pickupCommand(ref, input);
      const current = parsePickupDetail(detail, selection);
      if (command.kind === 'SCAN') {
        const { shipmentId, parcelId } = command.body;
        if (shipmentId !== current.shipmentId || !current.parcels.some(item => item.parcelId === parcelId && item.scanId === null))
          throw new Error('INVALID_SCAN');
      }
      if (command.kind === 'COLLECT') {
        const scans = new Set(command.body.scanIds);
        if (scans.size !== current.parcelCount || current.parcels.some(item => !item.scanId || !scans.has(item.scanId)))
          throw new Error('INVALID_SCAN_SET');
      }
    } catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
    if (selection.assignmentId !== ref.assignmentId || selection.assignmentVersion !== ref.assignmentVersion)
      throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    this.requireConfirmation(selection.stationId);
    const owner = this.owner();
    let stored: PendingPickup | undefined;
    return this.scoped(selection, async (token, expected, check) => {
      const beforeCreate = async () => {
        check();
        if (this.showQueue && (await this.queued()).some(row =>
          row.lookup.assignmentId === ref.assignmentId && row.outcome.state !== 'ACK'
          && (ref.kind !== 'SCAN' || row.lookup.parcelId === ref.parcelId)))
          throw new Error('PICKUP_RECOVERY_REQUIRED');
        check();
      };
      if (!stored) {
        const intent = await pickupIntent(command);
        check();
        const pending = { ...owner, stationId: expected.stationId, lookup: ref, intent };
        await savePickup(pending, retry, beforeCreate);
        stored = pending;
        this.issuedSlot = { pending, slot: expected.slot };
      } else {
        // Re-entry after token rotation is read-only. Compare the pending
        // intent under the storage lock before looking up this exact key.
        await savePickup(stored, true, beforeCreate);
        check();
        return this.reconcile(token, stored, check);
      }
      check();
      let value: PickupReceipt;
      try { value = await write(token, ref, command); }
      catch (error) {
        check();
        if (error instanceof CourierApiError && error.fromHttpResponse
          && ((error.status === 409 && error.code === 'STATE_CONFLICT')
            || (error.status === 412 && error.code === 'PRECONDITION_STALE'))) await this.clear(stored);
        throw error;
      }
      check();
      const result = this.checked(value, ref, expected.slot);
      await this.clear(stored);
      return result;
    });
  }

  /** Does not require the original assignment to remain open after COLLECT or FAIL. */
  async recoverPending(): Promise<PickupReceipt | null> {
    this.opened = undefined;
    this.unknown = undefined;
    const turn = ++this.generation;
    const owner = this.owner();
    const unsubscribe = this.watchLocalScope(turn);
    let pending: PendingPickup | null;
    try { pending = await pendingPickup(owner); }
    finally { unsubscribe(); }
    const current = this.owner();
    if (turn !== this.generation || current.accountId !== owner.accountId || current.origin !== owner.origin)
      throw new CourierApiError({ status: 409, code: 'PICKUP_SELECTION_CHANGED' });
    if (!pending) return null;
    this.requireConfirmation(pending.stationId);
    return this.atStation(turn, pending.stationId, async (token, check) => {
      try { return await this.reconcile(token, pending, check); }
      catch (error) {
        check();
        // Only explicit recovery can offer the original intent for review.
        if (error instanceof CourierApiError && !error.fromHttpResponse
          && error.status === 404 && error.code === 'PICKUP_OUTCOME_UNKNOWN')
          this.unknown = pending;
        throw error;
      }
    });
  }

  private slotFor(pending: PendingPickup) {
    const issued = this.issuedSlot;
    return issued && JSON.stringify(issued.pending) === JSON.stringify(pending) ? issued.slot : undefined;
  }

  private async clear(pending: PendingPickup) {
    await clearPickup(pending);
    if (this.slotFor(pending)) this.issuedSlot = undefined;
  }

  private async reconcile(token: string, pending: PendingPickup, check: () => void) {
    let receipt: PickupReceipt;
    try { receipt = await this.lookup(token, pending.lookup, this.slotFor(pending)); }
    catch (error) {
      check();
      if (error instanceof CourierApiError && error.fromHttpResponse
        && error.status === 409 && error.code === 'STATE_CONFLICT') {
        await this.clear(pending);
        throw new CourierApiError({ status: 409, code: 'PICKUP_COMMAND_CLOSED' });
      }
      throw error;
    }
    check();
    await this.clear(pending);
    return receipt;
  }

  async recover(selection: PickupSelection, lookup: PickupLookup): Promise<PickupReceipt> {
    this.requireConfirmation(selection.stationId);
    let ref: PickupLookup;
    try { ref = pickupLookup(lookup); }
    catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
    return this.scoped(selection, async (token, expected) => {
      if (ref.assignmentId !== expected.assignmentId || ref.assignmentVersion !== expected.assignmentVersion)
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      return this.lookup(token, ref, expected.slot);
    });
  }

  private async lookup(token: string, ref: PickupLookup, slot?: PickupSelection['slot']) {
    const read = this.api.recoverCourierPickup;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    try { return this.checked(await read(token, ref), ref, slot); }
    catch (error) {
      if (error instanceof CourierApiError && error.fromHttpResponse
        && error.status === 404 && error.code === 'RESOURCE_NOT_FOUND')
        throw new CourierApiError({ status: 404, code: 'PICKUP_OUTCOME_UNKNOWN' });
      throw error;
    }
  }

  private checked(value: PickupReceipt, ref: PickupLookup, slot?: PickupSelection['slot']) {
    try { return parsePickupReceipt(value, ref, slot); }
    catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
  }

  private async scoped<T>(selection: PickupSelection,
    run: (token: string, expected: PickupSelection, check: () => void) => Promise<T>): Promise<T> {
    const turn = ++this.generation;
    if (!validPickupSelection(selection)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    const expected = { ...selection, slot: { ...selection.slot } };
    return this.atStation(turn, expected.stationId, (token, check) => run(token, expected, check));
  }

  private async atStation<T>(turn: number, stationId: string | undefined, run: (token: string, check: () => void) => Promise<T>): Promise<T> {
    const original = stationScope(this.session.getSnapshot(), stationId);
    if (this.disposed || !original) throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
    let revoked = false;
    const unsubscribe = this.session.subscribe(snapshot => {
      if (original !== stationScope(snapshot, stationId)) revoked = true;
    });
    const check = () => {
      if (revoked || turn !== this.generation || original !== stationScope(this.session.getSnapshot(), stationId))
        throw new CourierApiError({ status: 409, code: 'PICKUP_SELECTION_CHANGED' });
    };
    try {
      const value = await this.session.runAuthenticated(async token => {
        check();
        try { return await run(token, check); }
        catch (failure) {
          if (failure instanceof CourierApiError && failure.status === 403 && failure.code === 'AUTHORITY_REQUIRED')
            throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
          throw failure;
        }
      });
      check();
      return value;
    } finally { unsubscribe(); }
  }
}
