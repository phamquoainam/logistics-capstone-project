import { createStaffClient, financePorts } from './staff-client';
import { CustomerApiError } from './client';
import { financeChargeDetail, financeChargePage, financeChargeQuery, financeUuid } from './finance-charges-data';
import type { FinanceChargeFilter } from './finance-charges-data';

const session = createStaffClient(financePorts, 'FINANCE');
export const financeChargesClient = {
  ...session,
  list: (filter: FinanceChargeFilter, cursor?: string) => session.financeRequest('finance-operations/charges?' + financeChargeQuery(filter, cursor), value => financeChargePage(value, filter.size)),
  get: (id: string) => {
    if (!financeUuid(id)) throw new CustomerApiError('VALIDATION_FAILED');
    return session.financeRequest('finance-operations/charges/' + id + '?balance=current', value => financeChargeDetail(value, id));
  },
};
