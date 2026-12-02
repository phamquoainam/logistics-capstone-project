import { defineConfig } from '@playwright/test';
import baseline from './playwright-iam-runtime.config';
export default defineConfig({ ...baseline, testMatch: 'workforce.spec.ts', globalTimeout: 165000, timeout: 120000, use: { ...baseline.use, viewport: { width: 1440, height: 900 } } });
