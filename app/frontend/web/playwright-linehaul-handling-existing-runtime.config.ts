import { defineConfig } from '@playwright/test';
import existing from './playwright-linehaul-incident-existing-runtime.config';
/** Same full packaged JAR and original Native report IDs; no API fulfilment or timeout relaxation. */
export default defineConfig({ ...existing, testMatch: 'linehaul-handling-existing-entry.spec.ts' });
