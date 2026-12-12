import { defineConfig } from '@playwright/test';
import customer from './playwright-customer-runtime.config';
/** Same genuine completed cohort/HTTPS/PG18 as the owning acceptance; no intercepted APIs. */
export default defineConfig({ ...customer, testMatch: 'delivery-customer.spec.ts', timeout: 90000,
  use: { ...customer.use, ...(process.platform === 'win32' ? { channel: 'msedge' } : {}) },
});
