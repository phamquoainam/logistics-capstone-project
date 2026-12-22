import { financeUuid } from './finance-charges-data';

// The isolated host selects the requested organization. Only the server can authorize a read.
const organization = import.meta.env.VITE_RECONCILIATION_ORGANIZATION_ID;
export const reconciliationTarget = import.meta.env.VITE_RECONCILIATION_READ === 'TEST'
  && window.location.protocol === 'https:' && financeUuid(organization) ? String(organization) : null;
