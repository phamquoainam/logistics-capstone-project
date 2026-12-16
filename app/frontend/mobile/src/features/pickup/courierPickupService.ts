import * as Crypto from 'expo-crypto';
import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import { clearPickup, pendingPickup, pickupIntent, savePickup, type PendingPickup } from '../../platform/secure-storage/courierPickupStorage';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { parsePickupDetail, validPickupSelection, pickupCommand, pickupLookup, parsePickupReceipt,
  parsePickupPage, validPickupCursor, type PickupPage,
  type PickupDetail, type PickupSelection, type PickupLookup, type PickupCommand, type PickupReceipt } from './courierPickup';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;

function stationScope(snapshot: CourierAuthSnapshot, stationId?: string): string | null {
  const sites = snapshot.sites.filter(site => site.type === 'STATION' && (stationId === undefined || site.id === stationId));
  if (snapshot.status !== 'AUTHENTICATED' || !snapshot.accountId || snapshot.subject?.accountId !== snapshot.accountId
    || !sites.length || new Set(snapshot.sites.map(site => site.id)).size !== snapshot.sites.length) return null;
  return JSON.stringify([snapshot.accountId, snapshot.subject.securityVersion, sites.map(site => [site.id,site.version]).sort()]);
}

/** Open detail is transient. Only a bounded recovery reference survives a restart. */
export class CourierPickupService {
  private generation = 0;
  private disposed = false;
  private unknown?: PendingPickup;
  constructor(private readonly api: Pick<CourierNativeApiClient, 'origin' | 'getCourierPickupAssignments'
    | 'getCourierPickupDetail' | 'commandCourierPickup' | 'recoverCourierPickup'>,
    private readonly session: Session, readonly showCommands = false) {}

  dismiss(): void { this.generation++; this.unknown = undefined; }
  dispose(): void { this.disposed = true; this.dismiss(); }

  async list(after?: string, limit = 25): Promise<PickupPage> {
    const read = this.api.getCourierPickupAssignments;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    if (!validPickupCursor(after, limit)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    return this.atStation(++this.generation, undefined, async (token, check) => {
      const value = await read(token, after, limit);
      check();
      let page: PickupPage;
      try { page = parsePickupPage(value, limit, after); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
      const stations = new Set(this.session.getSnapshot().sites.filter(site => site.type === 'STATION').map(site => site.id));
      if (page.items.some(item => !stations.has(item.stationId)))
        throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
      return page;
    });
  }

  async detail(selection: PickupSelection): Promise<PickupDetail> {
    const read = this.api.getCourierPickupDetail;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    return this.scoped(selection, async (token, expected) => {
      const value = await read(token, expected);
      try { return parsePickupDetail(value, expected); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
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
    const owner = this.owner();
    let stored: PendingPickup | undefined;
    return this.scoped(selection, async (token, expected, check) => {
      if (!stored) {
        const intent = await pickupIntent(command);
        check();
        const pending = { ...owner, stationId: expected.stationId, lookup: ref, intent };
        await savePickup(pending, retry);
        stored = pending;
      } else {
        // The session manager may refresh once on 401. Do not start a second operation.
        await savePickup(stored, true);
      }
      check();
      let value: PickupReceipt;
      try { value = await write(token, ref, command); }
      catch (error) {
        check();
        if (error instanceof CourierApiError && error.fromHttpResponse
          && ((error.status === 409 && error.code === 'STATE_CONFLICT')
            || (error.status === 412 && error.code === 'PRECONDITION_STALE'))) await clearPickup(stored);
        throw error;
      }
      check();
      const result = this.checked(value, ref);
      await clearPickup(stored);
      return result;
    });
  }

  /** Does not require the original assignment to remain open after COLLECT or FAIL. */
  async recoverPending(): Promise<PickupReceipt | null> {
    this.unknown = undefined;
    const turn = ++this.generation;
    const owner = this.owner();
    const pending = await pendingPickup(owner);
    const current = this.owner();
    if (turn !== this.generation || current.accountId !== owner.accountId || current.origin !== owner.origin)
      throw new CourierApiError({ status: 409, code: 'PICKUP_SELECTION_CHANGED' });
    if (!pending) return null;
    return this.atStation(turn, pending.stationId, async (token, check) => {
      let receipt: PickupReceipt;
      try { receipt = await this.lookup(token, pending.lookup); }
      catch (error) {
        check();
        if (error instanceof CourierApiError && error.status === 404 && error.code === 'PICKUP_OUTCOME_UNKNOWN')
          this.unknown = pending;
        if (error instanceof CourierApiError && error.fromHttpResponse
          && error.status === 409 && error.code === 'STATE_CONFLICT') {
          await clearPickup(pending);
          throw new CourierApiError({ status: 409, code: 'PICKUP_COMMAND_CLOSED' });
        }
        throw error;
      }
      check();
      await clearPickup(pending);
      return receipt;
    });
  }

  async recover(selection: PickupSelection, lookup: PickupLookup): Promise<PickupReceipt> {
    let ref: PickupLookup;
    try { ref = pickupLookup(lookup); }
    catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
    return this.scoped(selection, async (token, expected) => {
      if (ref.assignmentId !== expected.assignmentId || ref.assignmentVersion !== expected.assignmentVersion)
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      return this.lookup(token, ref);
    });
  }

  private async lookup(token: string, ref: PickupLookup) {
    const read = this.api.recoverCourierPickup;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    try { return this.checked(await read(token, ref), ref); }
    catch (error) {
      if (error instanceof CourierApiError && error.status === 404)
        throw new CourierApiError({ status: 404, code: 'PICKUP_OUTCOME_UNKNOWN' });
      throw error;
    }
  }

  private checked(value: PickupReceipt, ref: PickupLookup) {
    try { return parsePickupReceipt(value, ref); }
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
