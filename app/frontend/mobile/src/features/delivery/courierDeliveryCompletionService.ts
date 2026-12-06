import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import type { CourierDeliveryLoad, CourierDeliveryItem } from './courierDeliveryAssignments';
import { parseCourierCompletionDetail, type CourierCompletionDetail, type CourierCompletionReference } from './courierDeliveryCompletion';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;
const scope = (value: CourierAuthSnapshot) => JSON.stringify([value.status,value.accountId,value.subject?.securityVersion,value.sites.map(site => [site.id,site.version]).sort()]);
/** Current own-assignment reads only. No captured photo or local state creates a completion. */
export class CourierDeliveryCompletionService {
  private generation = 0;
  private observed: string;
  private stopped = false;
  private unsubscribe?: () => void;
  constructor(private readonly api: CourierNativeApiClient, private readonly session: Session) { this.observed = scope(session.getSnapshot()); }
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
    if (assignment.state !== 'ASSIGNED' || assignment.courierId !== value.accountId || !value.sites.some(site => site.id === assignment.siteId)
      || !assignment.items.some(item => item.binding.parcelId === binding.parcelId && item.binding.shipmentId === binding.shipmentId))
      throw new CourierApiError({ status: 403, code: 'DELIVERY_COMPLETION_FORBIDDEN' });
    return { assignmentId: assignment.id, assignmentVersion: assignment.version, ...binding };
  }
  async detail(load: CourierDeliveryLoad, binding: CourierDeliveryItem['binding']): Promise<CourierCompletionDetail> {
    const reference = this.own(load,binding), captured = scope(this.current()), turn = this.generation;
    const current = () => { if (turn !== this.generation || captured !== scope(this.current())) throw new CourierApiError({ status: 401, code: 'SESSION_CHANGED' }); this.own(load,binding); };
    const value = await this.session.runAuthenticated(async token => {
      current();
      try {
        if (!this.api.getCourierDeliveryCompletion) throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
        return await this.api.getCourierDeliveryCompletion(token,reference);
      } catch (failure) {
        if (failure instanceof CourierApiError && failure.status === 403 && failure.code === 'AUTHORITY_REQUIRED')
          throw new CourierApiError({ status: 403, code: 'DELIVERY_COMPLETION_FORBIDDEN' });
        throw failure;
      }
    });
    current();
    try { return parseCourierCompletionDetail(value,reference); }
    catch { throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' }); }
  }
}
