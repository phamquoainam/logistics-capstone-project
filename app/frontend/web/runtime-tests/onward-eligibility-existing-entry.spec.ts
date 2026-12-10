import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { EligibilityPage } from '../src/customer/destination-delivery-eligibility';

test('Final operator reads both rerouted parcels and their decisions on desktop and narrow screens', async ({ page }, info) => {
  const dir = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: { email: string; password: string; siteId: string; siteCode: string; parcels: string[] } =
    JSON.parse(readFileSync(resolve(dir, 'onward-final-private.json'), 'utf8'));
  const api = '/api/v1/ops/sites/' + input.siteId + '/delivery-eligibility';
  const mutations: string[] = [];
  page.on('request', request => {
    if (new URL(request.url()).pathname.startsWith('/api/v1/ops/') && request.method() !== 'GET') mutations.push(request.method());
  });
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Điều kiện phát', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Điều kiện phát tại điểm đích' })).toBeVisible();
  await page.getByLabel('Điểm giữ', { exact: true }).selectOption(input.siteCode);
  const response = page.waitForResponse(r => new URL(r.url()).pathname === api && r.request().method() === 'GET');
  await page.getByRole('button', { name: 'Kiểm tra điều kiện phát', exact: true }).click();
  const result = await response;
  expect(result.status()).toBe(200);
  const snapshot = await result.json() as EligibilityPage;
  expect(snapshot.schemaVersion).toBe('DESTINATION_DELIVERY_ELIGIBILITY_1');
  expect(snapshot.site.id).toBe(input.siteId);
  expect(snapshot.totalHeld).toBe(2);
  expect(snapshot.items.map(i => i.parcelId)).toEqual(input.parcels);
  await expect(page.getByRole('status')).toContainText('2 kiện đang được ' + input.siteCode + ' giữ');
  for (const width of [1280, 390]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    for (const item of snapshot.items) {
      expect(item).toMatchObject({ custodyVersion: 5, status: 'ELIGIBLE', reasons: [] });
      const row = page.getByRole('row').filter({ hasText: item.barcode });
      await expect(row.getByText(item.barcode, { exact: true })).toBeInViewport({ ratio: 1 });
      await expect(row.getByText('Đủ điều kiện phát', { exact: true })).toBeInViewport({ ratio: 1 });
      if (width === 1280) await expect(row.getByRole('button', { name: 'Xem kiện ' + item.barcode, exact: true })).toBeInViewport({ ratio: 1 });
    }
    await page.screenshot({ path: info.outputPath('onward-final-' + width + '.png'), fullPage: true });
  }
  const selected = snapshot.items[0];
  const detail = page.waitForResponse(r => new URL(r.url()).pathname === api + '/' + selected.parcelId);
  await page.getByRole('button', { name: 'Xem kiện ' + selected.barcode, exact: true }).click();
  expect((await detail).status()).toBe(200);
  await expect(page.getByRole('region', { name: 'Chi tiết điều kiện phát' })).toContainText(selected.barcode);
  expect(mutations).toEqual([]);
});
