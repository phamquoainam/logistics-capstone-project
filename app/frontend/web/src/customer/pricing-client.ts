import { createStaffClient } from './staff-client';
import { CustomerApiError } from './client';
import { equalRates, pricingDraft, pricingPage, pricingPreview, pricingReceipt, pricingUuid } from './pricing-data';
import type { PricingChange, PricingOperation, PricingScope, PricingService } from './pricing-data';
const session = createStaffClient({ fetch: (...args) => fetch(...args), now: () => Date.now(), lock: work => navigator.locks ? navigator.locks.request('argopost.pricing.session', work) : Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER')) }, 'PRICING');
function target(id: string) { if (!pricingUuid(id)) throw new CustomerApiError('VALIDATION_FAILED'); return 'pricing-operations/tariffs/' + id; }
function scoped(path: string, service: string = 'ROAD_STANDARD') {
  return service === 'ROAD_STANDARD' ? path : path + (path.includes('?') ? '&' : '?') + 'serviceCode=' + service;
}
function checked(draft: ReturnType<typeof pricingDraft>, service: PricingService = 'ROAD_STANDARD') {
  if (draft.catalog.routes[0].scope.serviceCode !== service) throw new CustomerApiError('RESPONSE_INVALID');
  return draft;
}
export type PricingPending = { service?: PricingService; operation: PricingOperation; key: string; id?: string; version?: number; change?: PricingChange };
export const pricingClient = {
  ...session,
  list: (page = 0, service: PricingService = 'ROAD_STANDARD') => { if (!Number.isInteger(page) || page < 0 || page > 1000) throw new CustomerApiError('VALIDATION_FAILED'); return session.pricingRequest(scoped('pricing-operations/tariffs?page=' + page, service), value => {
    const result = pricingPage(value);
    if (result.page !== page || result.catalog.routes[0].scope.serviceCode !== service) throw new CustomerApiError('RESPONSE_INVALID');
    result.items.forEach(row => checked(row, service));
    return result;
  }); },
  get: (id: string, service?: PricingService) => session.pricingRequest(scoped(target(id), service), v => { const draft = checked(pricingDraft(v), service); if (draft.id !== id) throw new CustomerApiError('RESPONSE_INVALID'); return draft; }),
  mutate: async (pending: PricingPending) => {
    const { operation, key, id, version, change } = pending;
    const path = operation === 'CREATE' ? 'pricing-operations/tariffs' : target(id ?? '') + (operation === 'PUBLISH' ? '/publication' : '');
    try { return await session.pricingRequest(scoped(path, pending.service), v => {
      const draft = checked(pricingDraft(v), pending.service);
      if (operation === 'CREATE' ? draft.version !== 1 || draft.createdBy !== session.getSnapshot().subject?.accountId : draft.id !== id || draft.version !== Number(version) + 1) throw new CustomerApiError('RESPONSE_INVALID');
      if (operation === 'PUBLISH') { if (!draft.publishedVersion) throw new CustomerApiError('RESPONSE_INVALID'); }
      else if (!change || draft.publishedVersion !== null || Date.parse(change.effectiveFrom) !== Date.parse(draft.change.effectiveFrom) || !equalRates(change.rates, draft.change.rates)) throw new CustomerApiError('RESPONSE_INVALID');
      return draft;
    }, operation === 'UPDATE' ? 'PATCH' : 'POST', operation === 'PUBLISH' ? {} : change, key, version); }
    catch (e) { if (e instanceof CustomerApiError && e.code === 'RESPONSE_INVALID') throw new CustomerApiError('OUTCOME_UNKNOWN'); throw e; }
  },
  recover: (pending: PricingPending) => session.pricingRequest(scoped('pricing-operations/tariff-receipts/' + pending.key + '?operation=' + pending.operation, pending.service), v => {
    const row = checked(pricingReceipt(v, pending.key, pending.operation, session.getSnapshot().subject?.accountId ?? ''), pending.service);
    if (pending.id && pending.id !== row.id || pending.version && pending.version + 1 !== row.version ||
        pending.change && (!equalRates(pending.change.rates, row.change.rates) || Date.parse(pending.change.effectiveFrom) !== Date.parse(row.change.effectiveFrom))) throw new CustomerApiError('RESPONSE_INVALID');
    return row;
  }),
  preview: (id: string, route: PricingScope, parcel: { weightGrams: number; lengthMm: number; widthMm: number; heightMm: number }) => session.pricingRequest(scoped(target(id) + '/preview', route.serviceCode), pricingPreview, 'POST', { route, parcels: [parcel] }, crypto.randomUUID()),
};
