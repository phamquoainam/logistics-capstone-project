import { defineConfig } from '@playwright/test';
import delivery from './playwright-delivery-runtime.config';

export default defineConfig({ ...delivery, testMatch: 'released-customer.spec.ts' });
