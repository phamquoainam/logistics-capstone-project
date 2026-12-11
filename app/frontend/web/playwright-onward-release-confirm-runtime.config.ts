import { defineConfig } from '@playwright/test';
import baseline from './playwright-linehaul-receiving-existing-runtime.config';
export default defineConfig({ ...baseline, testMatch: 'onward-release-confirm-existing-entry.spec.ts' });
