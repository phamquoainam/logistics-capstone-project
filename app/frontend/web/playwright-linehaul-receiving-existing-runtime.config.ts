import { defineConfig } from '@playwright/test';
import existing from './playwright-linehaul-incident-existing-runtime.config';
/** Actual existing packaged Main/PG; original timeout/TLS/reporting/cleanup. */
export default defineConfig({ ...existing, testMatch: 'linehaul-receiving-existing-entry.spec.ts' });
