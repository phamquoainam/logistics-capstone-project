import { defineConfig } from '@playwright/test';
import customer from './playwright-customer-runtime.config';
/** Read the exact installed-Native/HTTP-created PG reports on the existing full-JAR Host. */
export default defineConfig({ ...customer, testMatch: 'linehaul-incident-existing-entry.spec.ts', timeout: 90000,
  use: { ...customer.use, ...(process.platform === 'win32' ? { channel: 'msedge' } : {}) },
});
