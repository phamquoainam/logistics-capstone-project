import { defineConfig } from '@playwright/test';
import existing from './playwright-linehaul-incident-existing-runtime.config';

export default defineConfig({ ...existing, testMatch: 'linehaul-transfer-driver-outage.spec.ts' });
