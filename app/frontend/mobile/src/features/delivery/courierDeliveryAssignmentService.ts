import { CourierApiError, type CourierCodQuery, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { CourierAuthSessionManager, CourierAuthSnapshot } from '../auth/courierAuthSession';
import type { CourierDeliveryLoad, CourierDeliveryPage } from './courierDeliveryAssignments';
import type { CourierCodLookup } from './courierCodCollection';

type Session = Pick<CourierAuthSessionManager, 'getSnapshot' | 'subscribe' | 'runAuthenticated'>;

function scope(snapshot: CourierAuthSnapshot): string {
  return JSON.stringify([snapshot.status, snapshot.accountId, snapshot.subject?.securityVersion,
    snapshot.sites.map(site => [site.id, site.version]).sort((a, b) => String(a[0]).localeCompare(String(b[0])))]);
}

/** Original native session only. Late results cannot restore a prior account/scope. */
export class CourierDeliveryAssignmentService {
  private generation = 0;
  private currentScope: string;
  private unsubscribe?: () => void;
  constructor(private readonly api: CourierNativeApiClient, private readonly session: Session) {
    this.currentScope = scope(session.getSnapshot());
  }
  private watch(): void {
    if (this.unsubscribe) return;
    this.currentScope = scope(this.session.getSnapshot());
    this.unsubscribe = this.session.subscribe(snapshot => {
      const next = scope(snapshot);
      if (next !== this.currentScope) { this.currentScope = next; this.generation++; }
    });
  }
  dispose(): void { this.generation++; this.unsubscribe?.(); this.unsubscribe = undefined; }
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
  private readonly submittedShipments = new Set<string>();

  private withCodScope<T>(courierId: string, siteId: string, operation: (token: string) => Promise<T>) {
    this.watch();
    const generation = this.generation;
    // A session refresh may re-enter this callback. Recheck scope before every transmission.
    return this.read(token => {
      const current = this.session.getSnapshot();
      if (this.generation !== generation || current.status !== 'AUTHENTICATED'
        || current.accountId !== courierId || current.subject?.accountId !== courierId
        || !current.sites.some(site => site.id === siteId && site.type === 'STATION'))
        throw new CourierApiError({ status: 403, code: 'COD_CONTEXT_CHANGED' });
      return operation(token);
    }, () => [{ courierId, siteId }]);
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

  collectCod(lookup: CourierCodLookup) {
    const saved = Object.freeze({ ...lookup });
    const { courierId, siteId, shipmentId } = saved.requested.facts;
    return this.withCodScope(courierId, siteId, token => {
      if (!this.api.collectCourierCod)
        throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
      // Never retry cash during token refresh, concurrent taps, or an ambiguous response.
      // A durable original must be retained by the caller before enabling the UI.
      if (this.submittedShipments.has(shipmentId))
        throw new CourierApiError({ status: 409, code: 'COD_RECEIPT_REQUIRED' });
      this.submittedShipments.add(shipmentId);
      return this.api.collectCourierCod(token, saved, courierId, siteId);
    });
  }

  recoverCodReceipt(lookup: CourierCodLookup) {
    const saved = Object.freeze({ ...lookup });
    const { courierId, siteId } = saved.requested.facts;
    return this.withCodScope(courierId, siteId, token => {
      if (!this.api.recoverCourierCodReceipt)
        throw new CourierApiError({ status: 503, code: 'SOURCE_UNAVAILABLE' });
      return this.api.recoverCourierCodReceipt(token, saved, courierId, siteId);
    });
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
