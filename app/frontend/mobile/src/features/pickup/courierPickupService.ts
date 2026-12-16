import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import { parsePickupDetail, validPickupSelection, type PickupDetail, type PickupSelection } from './courierPickup';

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
  constructor(private readonly api: Pick<CourierNativeApiClient, 'getCourierPickupDetail'>,
    private readonly session: Session) {}

  dismiss(): void { this.generation++; }
  dispose(): void { this.disposed = true; this.dismiss(); }

  async detail(selection: PickupSelection): Promise<PickupDetail> {
    const turn = ++this.generation;
    if (!validPickupSelection(selection)) throw new CourierApiError({ status: 400, code: 'VALIDATION_FAILED' });
    const expected = { ...selection, slot: { ...selection.slot } };
    const original = stationScope(this.session.getSnapshot(), expected.stationId);
    if (this.disposed || !original) throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
    const read = this.api.getCourierPickupDetail;
    if (!read) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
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
        try { return await read(token, expected); }
        catch (failure) {
          if (failure instanceof CourierApiError && failure.status === 403 && failure.code === 'AUTHORITY_REQUIRED')
            throw new CourierApiError({ status: 403, code: 'PICKUP_TASK_FORBIDDEN' });
          throw failure;
        }
      });
      check();
      try { return parsePickupDetail(value, expected); }
      catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
    } finally { unsubscribe(); }
  }
}
