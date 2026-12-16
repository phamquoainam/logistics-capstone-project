import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { parsePickupDetail, validPickupSelection, pickupCommand, pickupLookup, parsePickupReceipt,
  type PickupDetail, type PickupSelection, type PickupLookup, type PickupCommand, type PickupReceipt } from './courierPickup';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;

function stationScope(snapshot: CourierAuthSnapshot, stationId: string): string | null {
  const sites = snapshot.sites.filter(site => site.id === stationId);
  if (snapshot.status !== 'AUTHENTICATED' || !snapshot.accountId || snapshot.subject?.accountId !== snapshot.accountId
    || sites.length !== 1 || sites[0].type !== 'STATION') return null;
  return JSON.stringify([snapshot.accountId, snapshot.subject.securityVersion, stationId, sites[0].version]);
}

/** The caller owns the transient detail. No address cache, command journal or automatic background read. */
export class CourierPickupService {
  private generation = 0;
  private disposed = false;
  constructor(private readonly api: Pick<CourierNativeApiClient, 'getCourierPickupDetail' | 'commandCourierPickup' | 'recoverCourierPickup'>,
    private readonly session: Session) {}

  dismiss(): void { this.generation++; }
  dispose(): void { this.disposed = true; this.dismiss(); }

  async detail(selection: PickupSelection): Promise<PickupDetail> {
    const read = this.api.getCourierPickupDetail;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    return this.scoped(selection, async (token, expected) => {
      const value = await read(token, expected);
      try { return parsePickupDetail(value, expected); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    });
  }

  /** Caller retains the original lookup through any unknown outcome. Never generate or rotate a key here. */
  async submit(selection: PickupSelection, detail: PickupDetail, lookup: PickupLookup,
    input: PickupCommand): Promise<PickupReceipt> {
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
    return this.receipt(selection, ref, token => write(token, ref, command));
  }

  async recover(selection: PickupSelection, lookup: PickupLookup): Promise<PickupReceipt> {
    const read = this.api.recoverCourierPickup;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
    let ref: PickupLookup;
    try { ref = pickupLookup(lookup); }
    catch { throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' }); }
    return this.receipt(selection, ref, async token => {
      try { return await read(token, ref); }
      catch (error) {
        if (error instanceof CourierApiError && error.status === 404)
          throw new CourierApiError({ status: 404, code: 'PICKUP_OUTCOME_UNKNOWN' });
        throw error;
      }
    });
  }

  private receipt(selection: PickupSelection, ref: PickupLookup, run: (token: string) => Promise<PickupReceipt>) {
    return this.scoped(selection, async (token, expected) => {
      if (ref.assignmentId !== expected.assignmentId || ref.assignmentVersion !== expected.assignmentVersion)
        throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
      const value = await run(token);
      try { return parsePickupReceipt(value, ref); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    });
  }

  private async scoped<T>(selection: PickupSelection, run: (token: string, expected: PickupSelection) => Promise<T>): Promise<T> {
    const turn = ++this.generation;
    if (!validPickupSelection(selection)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    const expected = { ...selection, slot: { ...selection.slot } };
    const original = stationScope(this.session.getSnapshot(), expected.stationId);
    if (this.disposed || !original) throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
    let revoked = false;
    const unsubscribe = this.session.subscribe(snapshot => {
      if (original !== stationScope(snapshot, expected.stationId)) revoked = true;
    });
    const check = () => {
      if (revoked || turn !== this.generation || original !== stationScope(this.session.getSnapshot(), expected.stationId))
        throw new CourierApiError({ status: 409, code: 'PICKUP_SELECTION_CHANGED' });
    };
    try {
      const value = await this.session.runAuthenticated(async token => {
        check();
        try { return await run(token, expected); }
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
