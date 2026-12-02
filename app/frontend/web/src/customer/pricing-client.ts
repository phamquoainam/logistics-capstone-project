import { createStaffClient } from './staff-client';
import { CustomerApiError } from './client';
import { pricingDraft, pricingPage, pricingPreview, pricingReceipt, pricingUuid } from './pricing-data';
import type { PricingChange, PricingOperation, PricingScope } from './pricing-data';
const session = createStaffClient({ fetch: (...args) => fetch(...args), now: () => Date.now(), lock: work => navigator.locks ? navigator.locks.request('argopost.pricing.session', work) : Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER')) }, 'PRICING');
function target(id: string) { if (!pricingUuid(id)) throw new CustomerApiError('VALIDATION_FAILED'); return 'pricing-operations/tariffs/' + id; }
export type PricingPending = { operation: PricingOperation; key: string; id?: string; version?: number; change?: PricingChange };
export const pricingClient = {
  ...session,
  list: (page = 0) => { if (!Number.isInteger(page) || page < 0 || page > 1000) throw new CustomerApiError('VALIDATION_FAILED'); return session.pricingRequest('pricing-operations/tariffs?page=' + page, pricingPage); },
  get: (id: string) => session.pricingRequest(target(id), v => { const draft = pricingDraft(v); if (draft.id !== id) throw new CustomerApiError('RESPONSE_INVALID'); return draft; }),
  mutate: async (pending: PricingPending) => {
    const { operation, key, id, version, change } = pending;
    const path = operation === 'CREATE' ? 'pricing-operations/tariffs' : target(id ?? '') + (operation === 'PUBLISH' ? '/publication' : '');
    try { return await session.pricingRequest(path, v => {
      const draft = pricingDraft(v);
      if (operation === 'CREATE' ? draft.version !== 1 || draft.createdBy !== session.getSnapshot().subject?.accountId : draft.id !== id || draft.version !== Number(version) + 1) throw new CustomerApiError('RESPONSE_INVALID');
      if (operation === 'PUBLISH') { if (!draft.publishedVersion) throw new CustomerApiError('RESPONSE_INVALID'); }
      else if (!change || draft.publishedVersion !== null || Date.parse(change.effectiveFrom) !== Date.parse(draft.change.effectiveFrom) || (Object.keys(change.rates) as (keyof typeof change.rates)[]).some(k => change.rates[k] !== draft.change.rates[k])) throw new CustomerApiError('RESPONSE_INVALID');
      return draft;
    }, operation === 'UPDATE' ? 'PATCH' : 'POST', operation === 'PUBLISH' ? {} : change, key, version); }
    catch (e) { if (e instanceof CustomerApiError && e.code === 'RESPONSE_INVALID') throw new CustomerApiError('OUTCOME_UNKNOWN'); throw e; }
  },
  recover: (pending: PricingPending) => session.pricingRequest('pricing-operations/tariff-receipts/' + pending.key + '?operation=' + pending.operation, v => pricingReceipt(v, pending.key, pending.operation, session.getSnapshot().subject?.accountId ?? '')),
  preview: (id: string, route: PricingScope, parcel: { weightGrams: number; lengthMm: number; widthMm: number; heightMm: number }) => session.pricingRequest(target(id) + '/preview', pricingPreview, 'POST', { route, parcels: [parcel] }, crypto.randomUUID()),
};
