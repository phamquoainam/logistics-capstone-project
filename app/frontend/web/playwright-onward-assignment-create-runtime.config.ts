import { defineConfig } from '@playwright/test';
import baseline from './playwright-linehaul-receiving-existing-runtime.config';
export default defineConfig({ ...baseline, testMatch: 'onward-assignment-create-existing-entry.spec.ts' });
