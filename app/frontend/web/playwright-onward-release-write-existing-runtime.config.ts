import { defineConfig } from '@playwright/test';
import existing from './playwright-linehaul-receiving-existing-runtime.config';
export default defineConfig({ ...existing, testMatch: 'onward-release-write-existing-entry.spec.ts' });
