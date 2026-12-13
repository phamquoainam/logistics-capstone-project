import { defineConfig } from '@playwright/test';
import existing from './playwright-linehaul-receiving-existing-runtime.config';
export default defineConfig({ ...existing, testMatch: 'release-reassignment-existing-entry.spec.ts' });
