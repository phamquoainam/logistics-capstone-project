import { defineConfig } from '@playwright/test';
import baseline from './playwright-linehaul-receiving-existing-runtime.config';

export default defineConfig({ ...baseline, testMatch: 'manifest-custody-existing-entry.spec.ts' });
