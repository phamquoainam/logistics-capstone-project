import { createStaffClient } from './staff-client';
import { CustomerApiError } from './client';
import { financeChargeDetail, financeChargePage, financeChargeQuery, financeUuid } from './finance-charges-data';
import type { FinanceChargeFilter } from './finance-charges-data';

const session = createStaffClient({ fetch: (...args) => fetch(...args), now: () => Date.now(),
  lock: work => navigator.locks ? navigator.locks.request('argopost.finance.session', work) : Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER')) }, 'FINANCE');
export const financeChargesClient = {
  ...session,
  list: (filter: FinanceChargeFilter, cursor?: string) => session.financeRequest('finance-operations/charges?' + financeChargeQuery(filter, cursor), value => financeChargePage(value, filter.size)),
  get: (id: string) => {
    if (!financeUuid(id)) throw new CustomerApiError('VALIDATION_FAILED');
    return session.financeRequest('finance-operations/charges/' + id, value => financeChargeDetail(value, id));
  },
};
