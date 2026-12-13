import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { EligibilityPage } from '../src/customer/destination-delivery-eligibility';
import type { InventoryItem, InventoryPage } from '../src/customer/station-inventory';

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
      await expect(row.getByRole('button', { name: 'Xem kiện ' + item.barcode, exact: true })).toBeInViewport({ ratio: 1 });
    }
    await page.screenshot({ path: info.outputPath('onward-final-' + width + '.png'), fullPage: true });
  }
  // Editing the next scan must not silently relabel the last verified decision.
  const field = page.getByLabel('Mã kiện', { exact: true });
  const check = page.getByRole('button', { name: 'Kiểm tra điều kiện phát', exact: true });
  const results = page.getByRole('table', { name: 'Điều kiện phát của kiện đang giữ' });
  for (const item of [...snapshot.items].reverse()) {
    await field.fill(item.barcode);
    await expect(field).toHaveAccessibleDescription(/Mã vừa nhập chưa được kiểm tra/);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const exactRead = page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === api);
    await check.click();
    const exactResponse = await exactRead;
    expect(exactResponse.status()).toBe(200);
    const query = new URL(exactResponse.url()).searchParams;
    expect(query.get('parcelId')).toBe(item.parcelId);
    expect(query.has('after')).toBe(false);
    const exact = await exactResponse.json() as EligibilityPage;
    expect(exact.site).toEqual(snapshot.site);
    expect(exact.totalHeld).toBe(1);
    expect(exact.nextAfter).toBeNull();
    expect(exact.items).toEqual([item]);
    await expect(results.getByRole('row')).toHaveCount(2);
    await expect(results.getByText(item.barcode, { exact: true })).toBeVisible();
    await expect(field).not.toHaveAccessibleDescription(/Mã vừa nhập chưa được kiểm tra/);
  }
  const selected = snapshot.items[0];
  const detail = page.waitForResponse(r => new URL(r.url()).pathname === api + '/' + selected.parcelId);
  const selectedAction = page.getByRole('button', { name: 'Xem kiện ' + selected.barcode, exact: true });
  await selectedAction.press('Enter');
  expect((await detail).status()).toBe(200);
  await expect(page.getByRole('region', { name: 'Chi tiết điều kiện phát' })).toContainText(selected.barcode);
  await expect(page.getByRole('heading', { name: 'Chi tiết điều kiện phát' })).toBeFocused();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('button', { name: 'Về danh sách', exact: true })).toBeFocused();
  const refreshed = page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === api);
  await page.keyboard.press('Enter');
  const refreshedResponse = await refreshed;
  expect(refreshedResponse.status()).toBe(200);
  expect(new URL(refreshedResponse.url()).searchParams.get('parcelId')).toBe(selected.parcelId);
  expect((await refreshedResponse.json() as EligibilityPage).items).toEqual([selected]);
  await expect(selectedAction).toBeFocused();
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.getByRole('link', { name: 'Tồn kho tại điểm', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Tồn kho tại điểm', exact: true })).toBeVisible();
  await page.getByLabel('Điểm giữ', { exact: true }).selectOption(input.siteCode);
  await page.setViewportSize({ width: 390, height: 844 });
  const inventoryPath = '/api/v1/ops/sites/' + input.siteId + '/inventory';
  const load = page.waitForResponse(r => new URL(r.url()).pathname === inventoryPath && r.request().method() === 'GET');
  await page.getByRole('button', { name: 'Xem tồn kho', exact: true }).click();
  const list = await load;
  expect(list.status()).toBe(200);
  const inventory = await list.json() as InventoryPage;
  expect(inventory.total).toBe(2);
  expect(inventory.items.map(item => item.parcelId).sort()).toEqual([...input.parcels].sort());
  const table = page.getByRole('table', { name: 'Kiện đang được điểm giữ', exact: true });
  await expect(table.getByRole('row')).toHaveCount(3);
  expect(await table.evaluate(node => {
    const container = node.parentElement!;
    const frame = container.getBoundingClientRect();
    return container.scrollLeft === 0 && [...node.querySelectorAll('tbody button')].every(button => {
      const action = button.getBoundingClientRect();
      return action.left >= Math.max(0, frame.left) && action.right <= Math.min(innerWidth, frame.right)
        && action.height >= 44;
    });
  })).toBe(true);
  const clippedCells = await table.locator('th, td:not(:last-child)').evaluateAll(cells =>
    cells.filter(cell => {
      const frame = cell.getBoundingClientRect();
      const range = document.createRange();
      range.selectNodeContents(cell.querySelector('code, time') ?? cell);
      return [...range.getClientRects()].some(rect => rect.left < frame.left - 1 || rect.right > frame.right + 1);
    }).length);
  expect(clippedCells).toBe(0);
  await page.screenshot({ path: info.outputPath('onward-inventory-390.png'), fullPage: true });
  const item = inventory.items[0];
  const read = page.waitForResponse(r => new URL(r.url()).pathname === inventoryPath + '/' + item.parcelId);
  const rowButton = table.getByRole('button', { name: 'Xem kiện ' + item.barcode, exact: true });
  await rowButton.click();
  const itemReply = await read;
  expect(itemReply.status()).toBe(200);
  const itemDetail = await itemReply.json() as InventoryItem;
  expect(itemDetail.parcelId).toBe(item.parcelId);
  expect(itemDetail.holder.stationCode).toBe(input.siteCode);
  await expect(page.getByRole('region', { name: 'Chi tiết kiện', exact: true })).toContainText(item.barcode);
  const heading = page.getByRole('heading', { name: 'Chi tiết kiện', exact: true });
  await expect(heading).toBeFocused();
  await expect(heading).toBeInViewport();
  await page.getByRole('button', { name: 'Đóng chi tiết' }).click();
  await expect(rowButton).toBeFocused();
  expect(mutations).toEqual([]);
});
