import { defineConfig } from '@playwright/test';
import existing from './playwright-linehaul-incident-existing-runtime.config';

export default defineConfig({ ...existing, testMatch: 'linehaul-transfer-create.spec.ts' });
