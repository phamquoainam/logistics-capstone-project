import { defineConfig } from '@playwright/test';
import existing from './playwright-onward-assignment-existing-runtime.config';
export default defineConfig({ ...existing, testMatch: 'e-assignment-existing-entry.spec.ts', retries: 0 });
