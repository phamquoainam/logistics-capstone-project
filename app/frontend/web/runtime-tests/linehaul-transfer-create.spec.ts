import { expect, test } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { TripResult } from '../src/customer/linehaul-planning';
import { loseCommittedResponse } from './lost-command-response';

test('Ops recovers a committed Hub trip after response loss without posting twice', async ({ page }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input = JSON.parse(readFileSync(resolve(directory, 'transfer-create-private.json'), 'utf8')) as {
    email: string; password: string; siteId: string; siteCode: string;
    manifestId: string; sealId: string; driverId: string; barcodes: string[];
  };
  const base = '/api/v1/ops/sites/' + input.siteId;
  const trips = base + '/transfers';
  let writes = 0;
  page.on('request', request => {
    if (request.method() !== 'GET' && new URL(request.url()).pathname.startsWith('/api/v1/ops/sites/')) writes++;
  });
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();
  await page.goto('/ops/transfers');
  const site = page.getByRole('combobox', { name: 'Station', exact: true });
  await expect(site.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await site.inputValue() !== input.siteCode) await site.selectOption(input.siteCode);
  await expect(site).toHaveValue(input.siteCode);
  await page.getByRole('button', { name: 'Lập chuyến', exact: true }).click();
  await page.getByLabel('Manifest đã niêm phong').selectOption(input.manifestId);
  await page.getByRole('combobox', { name: 'Tài xế', exact: true }).selectOption(input.driverId);
  await loseCommittedResponse(page, trips, 201);
  const saved = page.waitForResponse(r => new URL(r.url()).pathname === trips && r.request().method() === 'POST');
  await page.getByRole('button', { name: 'Tạo và phân công chuyến', exact: true }).click();
  const response = await saved;
  expect(response.status()).toBe(201);
  const original = await response.json() as TripResult;
  const key = await response.request().headerValue('idempotency-key');
  expect(await response.request().headerValue('if-match')).toBe('"i0"');
  expect(original.receipt).toMatchObject({ operationId: key, targetId: original.trip.id, operation: 'TRIP_CREATE',
    committedVersion: 1, outcome: 'COMMITTED', replayed: false });
  expect(original.trip).toMatchObject({ manifestId: input.manifestId, state: 'ASSIGNED', version: 1,
    seal: { id: input.sealId }, assignment: { driverId: input.driverId } });
  expect(original.trip.items.map(i => i.barcode).sort()).toEqual([...input.barcodes].sort());
  const recover = page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true });
  await expect(recover).toBeFocused();
  await expect(page.getByLabel('Manifest đã niêm phong')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Tạo và phân công chuyến' })).toHaveCount(0);
  await expect(site).toBeDisabled();
  const read = page.waitForResponse(r => new URL(r.url()).pathname === base + '/transfer-commands/' + key
    && r.request().method() === 'GET');
  await recover.press('Enter');
  const receipt = await read;
  expect(receipt.status()).toBe(200);
  expect(await receipt.json()).toEqual(original);
  await expect(page.getByText(/Đã lưu chuyến, phiên bản 1 · Biên nhận yêu cầu trước/)).toBeFocused();
  await expect(page.getByRole('heading', { name: original.trip.code, exact: true })).toBeVisible();
  for (const barcode of input.barcodes) await expect(page.getByRole('cell', { name: barcode, exact: true })).toBeVisible();
  await expect(recover).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu' })).toHaveCount(0);
  expect(writes).toBe(1);
  writeFileSync(resolve(directory, 'transfer-create-safe.json'), JSON.stringify({
    create: response.status(), receipt: receipt.status(), writes, originalReceipt: true, sameTrip: true,
    parcelCount: original.trip.items.length,
  }), { flag: 'wx' });
});
