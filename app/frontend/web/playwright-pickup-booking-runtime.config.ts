import { defineConfig } from '@playwright/test';
import customer from './playwright-customer-runtime.config';
/** Genuine owned HTTPS/PG Pickup booking; no intercepted APIs or fabricated receipts. */
export default defineConfig({ ...customer, testMatch: 'pickup-booking-runtime.spec.ts', timeout: 90000,
  use: { ...customer.use, ...(process.platform === 'win32' ? { channel: 'msedge' } : {}) },
});
