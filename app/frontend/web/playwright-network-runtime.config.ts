import { defineConfig } from '@playwright/test';
import baseline from './playwright-iam-runtime.config';
export default defineConfig({ ...baseline, testMatch: 'network.spec.ts', globalTimeout: 165000, timeout: 120000, use: { ...baseline.use, timezoneId: 'Asia/Ho_Chi_Minh', viewport: { width: 1440, height: 1000 } } });
