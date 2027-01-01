import { financeUuid } from './finance-charges-data';

// The isolated host selects the requested organization. Only the server can authorize a read.
const organization = import.meta.env.VITE_RECONCILIATION_ORGANIZATION_ID;
export const reconciliationTarget = import.meta.env.VITE_RECONCILIATION_READ === 'TEST'
  && window.location.protocol === 'https:' && financeUuid(organization) ? String(organization) : null;

// Beneficiary locators stay in memory. Only the authenticated duty can authorize them.
export const unifiedFinance = import.meta.env.VITE_UNIFIED_COD === 'TEST'
  && import.meta.env.VITE_RECONCILIATION_READ === 'TEST' && window.location.protocol === 'https:';
export const reconciliationEnabled = unifiedFinance || reconciliationTarget !== null;
