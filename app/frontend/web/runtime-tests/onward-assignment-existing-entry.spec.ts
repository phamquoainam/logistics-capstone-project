import { expect, test } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { AssignmentLoad, AssignmentResult } from '../src/customer/delivery-assignments';

test('Dispatcher creates one exact two-parcel assignment at the Final Station', async ({ page }) => {
  const privateDirectory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: { email: string; password: string; siteId: string; siteCode: string; courier: string;
    labels: { parcelId: string; shipmentId: string; barcode: string }[] } =
    JSON.parse(readFileSync(resolve(privateDirectory, 'onward-assignment-private.json'), 'utf8'));
  const expectedItems = input.labels.map(({ parcelId, shipmentId }) => ({ binding: { parcelId, shipmentId }, custodyVersion: 5 }));
  expect(expectedItems).toHaveLength(2);
  const path = '/api/v1/ops/sites/' + input.siteId + '/delivery-assignments';
  const writes: string[] = [];
  page.on('request', request => {
    const target = new URL(request.url()).pathname;
    if (target.startsWith('/api/v1/ops/sites/') && request.method() !== 'GET') writes.push(target);
  });
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  const station = page.getByLabel('Station', { exact: true });
  await expect(station.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await station.inputValue() !== input.siteCode) await station.selectOption(input.siteCode);
  await page.getByRole('button', { name: 'Phân công mới', exact: true }).click();

  const parcels = page.getByRole('table', { name: 'Kiện tại Station', exact: true });
  await expect(parcels.getByRole('checkbox', { checked: false })).toHaveCount(2);
  for (const label of input.labels) {
    const row = parcels.getByRole('row').filter({ has: page.getByRole('cell', { name: label.barcode, exact: true }) });
    await expect(row.getByRole('cell', { name: 'Đủ điều kiện', exact: true })).toBeVisible();
    await row.getByRole('checkbox', { name: 'Chọn ' + label.barcode, exact: true }).check();
  }
  const confirmation = page.getByRole('button', { name: 'Xác nhận phân công', exact: true });
  await expect(confirmation).toBeDisabled();
  await page.getByLabel('Courier đủ quyền', { exact: true }).selectOption(input.courier);
  await expect(confirmation).toBeDisabled();
  await page.getByRole('checkbox', { name: 'Tôi đã kiểm tra Courier và toàn bộ danh sách kiện.', exact: true }).check();

  const creation = page.waitForResponse(response =>
    new URL(response.url()).pathname === path && response.request().method() === 'POST');
  await confirmation.click();
  const response = await creation;
  expect(response.status()).toBe(201);
  expect(await response.headerValue('etag')).toBe('"1"');
  const created = await response.json() as AssignmentResult;
  expect(created.assignment).toMatchObject({ siteId: input.siteId, courierId: input.courier, state: 'ASSIGNED', version: 1 });
  expect(created.assignment.items).toEqual(expectedItems);
  expect(created.receipt).toMatchObject({ operation: 'CREATE', committedVersion: 1, assignmentId: created.assignment.id, replayed: false });
  expect(created.receipt.operationKey).toBe(await response.request().headerValue('idempotency-key'));
  await expect(page.getByText('Đã lưu phân công phiên bản 1. Người giữ kiện không thay đổi.', { exact: true })).toBeVisible();

  await page.reload();
  const reloadedStation = page.getByLabel('Station', { exact: true });
  await expect(reloadedStation.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  const list = page.waitForResponse(r => new URL(r.url()).pathname === path && r.request().method() === 'GET');
  if (await reloadedStation.inputValue() === input.siteCode) await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  else await reloadedStation.selectOption(input.siteCode);
  expect((await list).status()).toBe(200);
  const readBack = page.waitForResponse(r =>
    new URL(r.url()).pathname === path + '/' + created.assignment.id && r.request().method() === 'GET');
  await page.getByRole('button', { name: 'Xem ' + created.assignment.id.slice(-8), exact: true }).click();
  const detail = await readBack;
  expect(detail.status()).toBe(200);
  const load = await detail.json() as AssignmentLoad;
  expect(load.assignment).toEqual(created.assignment);
  expect(load.labels).toEqual(input.labels);
  await expect(page.getByRole('heading', { name: 'Toàn bộ 2 kiện · phiên bản 1', exact: true })).toBeVisible();
  expect(writes).toEqual([path]);

  writeFileSync(resolve(privateDirectory, 'onward-assignment-result.json'),
    JSON.stringify({ assignmentId: created.assignment.id, operationKey: created.receipt.operationKey }), { flag: 'wx' });
});
