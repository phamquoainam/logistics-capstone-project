import { defineConfig } from '@playwright/test';
import operations from './playwright-operations-runtime.config';

export default defineConfig({ ...operations, testMatch: 'station-counter-entry.spec.ts' });
