import { defineConfig } from '@playwright/test';
import customer from './playwright-customer-runtime.config';
/** Genuine owned native API/HTTPS/Ops browser/PG; no API fulfilment or shared target. */
export default defineConfig({ ...customer, testMatch: 'linehaul-incident-entry.spec.ts', timeout: 90000,
  use: { ...customer.use, ...(process.platform === 'win32' ? { channel: 'msedge' } : {}) },
});
