import { defineConfig } from '@playwright/test';
import existing from './playwright-linehaul-receiving-existing-runtime.config';
export default defineConfig({ ...existing, testMatch: 'onward-assignment-existing-entry.spec.ts' });
