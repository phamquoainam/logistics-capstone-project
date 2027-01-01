import type { BusinessContext } from './business-data';

export function showStatements(context: BusinessContext) {
  return import.meta.env.VITE_MERCHANT_STATEMENTS === 'TEST'
    && window.location.protocol === 'https:' && context.statementRead === true;
}

export function unifiedCod() {
  return import.meta.env?.VITE_UNIFIED_COD === 'TEST'
    && import.meta.env.VITE_MERCHANT_STATEMENTS === 'TEST' && window.location.protocol === 'https:';
}
