import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { ReleaseWorkspace } from '../src/customer/station-delivery-release';

test('Final Ops reopens the exact released load and movement on the assigned Courier', async ({ page }, info) => {
  const file = resolve(process.env.S003_BROWSER_PRIVATE_DIRECTORY!, 'onward-release-private.json');
  const input: { email: string; password: string; siteId: string; siteCode: string; parcels: string[];
    assignment: string; movement: string; courier: string } = JSON.parse(readFileSync(file, 'utf8'));
  const base = '/api/v1/ops/sites/' + input.siteId + '/delivery-assignments';
  const writes: string[] = [];
  page.on('request', request => {
    if (new URL(request.url()).pathname.startsWith('/api/v1/ops/') && request.method() !== 'GET') writes.push(request.method());
  });
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Phân công giao hàng', exact: true }).click();
  const select = page.getByLabel('Station', { exact: true });
  await expect(select).toBeEnabled();
  await expect(select.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  const list = page.waitForResponse(r => new URL(r.url()).pathname === base && r.request().method() === 'GET');
  if (await select.inputValue() === input.siteCode) await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  else await select.selectOption(input.siteCode);
  expect((await list).status()).toBe(200);
  const detailUrl = base + '/' + input.assignment;
  const detail = page.waitForResponse(r => new URL(r.url()).pathname === detailUrl);
  await page.getByRole('button', { name: 'Xem ' + input.assignment.slice(-8), exact: true }).click();
  expect((await detail).status()).toBe(200);
  const receipt = page.waitForResponse(r => new URL(r.url()).pathname === detailUrl + '/release');
  await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
  const result = await receipt;
  expect(result.status()).toBe(200);
  const snapshot = await result.json() as ReleaseWorkspace;
  expect(snapshot.completed?.movementId).toBe(input.movement);
  expect(snapshot.load.reference.assignmentId).toBe(input.assignment);
  expect(snapshot.load.siteId).toBe(input.siteId);
  expect(snapshot.load.courierId).toBe(input.courier);
  expect(snapshot.load.items.map(i => i.binding.parcelId).sort()).toEqual(input.parcels);
  expect(snapshot.courierConfirmed && snapshot.opsConfirmed).toBe(true);
  expect(snapshot.canConfirm).toBe(false);
  await expect(page.getByText(/Đã bàn giao toàn bộ tải cho Courier lúc/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Xác nhận bàn giao toàn bộ tải', exact: true })).toHaveCount(0);
  await page.screenshot({ path: info.outputPath('final-released-load.png'), fullPage: true });
  const rows = page.getByRole('table', { name: `Kiện đã bàn giao (${input.parcels.length})` });
  await expect(rows.getByRole('cell', { name: 'Đã bàn giao', exact: true })).toHaveCount(input.parcels.length);
  await expect(page.getByText('Chưa quét', { exact: true })).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 900 });
  const assignments = page.getByRole('table', { name: 'Phân công tại ' + input.siteCode, exact: true });
  const reopen = page.getByRole('button', { name: 'Xem ' + input.assignment.slice(-8), exact: true });
  const assignedRow = assignments.getByRole('row').filter({ has: reopen });
  await expect(assignedRow.getByRole('cell', { name: 'Đã phân công', exact: true })).toBeVisible();
  await expect(reopen).toBeEnabled();
  expect(await assignments.evaluate(table => {
    const region = table.parentElement!;
    const { left, right } = region.getBoundingClientRect();
    return left >= 0 && right <= innerWidth + 1 && region.scrollWidth <= region.clientWidth + 1;
  })).toBe(true);
  expect((await reopen.boundingBox())?.height).toBeGreaterThanOrEqual(44);
  await rows.scrollIntoViewIfNeeded();
  // Check every line of barcode and status text inside both the scroll region and the viewport.
  const clippedText = await rows.getByRole('cell').evaluateAll(cells => cells.flatMap(cell => {
    const region = cell.closest('.da-release-items')!.getBoundingClientRect();
    const text = document.createRange();
    text.selectNodeContents(cell.querySelector('code') ?? cell);
    return Array.from(text.getClientRects()).some(rect =>
      rect.left < Math.max(0, region.left) || rect.right > Math.min(innerWidth, region.right)
      || rect.top < Math.max(0, region.top) || rect.bottom > Math.min(innerHeight, region.bottom))
      ? [cell.textContent] : [];
  }));
  expect(clippedText).toEqual([]);
  await page.screenshot({ path: info.outputPath('final-released-load-390.png'), fullPage: true });
  const eligibilityPath = '/api/v1/ops/sites/' + input.siteId + '/delivery-eligibility';
  await page.getByRole('button', { name: 'Mở menu nội bộ', exact: true }).click();
  await page.getByRole('link', { name: 'Điều kiện phát', exact: true }).click();
  await page.getByLabel('Điểm giữ', { exact: true }).selectOption(input.siteCode);
  const heldResponse = page.waitForResponse(response =>
    new URL(response.url()).pathname === eligibilityPath && response.request().method() === 'GET');
  await page.getByRole('button', { name: 'Kiểm tra điều kiện phát', exact: true }).click();
  const held = await heldResponse;
  expect(held.status()).toBe(200);
  expect(await held.json()).toMatchObject({ site: { id: input.siteId }, items: [], totalHeld: 0, nextAfter: null });
  await expect(page.getByText('Không có kiện đang được điểm giữ trong phạm vi tìm kiếm đã xác minh.', { exact: true })).toBeVisible();

  // Reuse the owned browser session in memory to read the same released parcels directly.
  const authorization = await held.request().headerValue('authorization');
  if (!authorization?.startsWith('Bearer ')) throw new Error('OWNED_OPS_AUTHORIZATION_REQUIRED');
  for (const parcelId of input.parcels) {
    const denied = await page.evaluate(async ({ path, authorization }) => {
      const response = await fetch(path, { headers: { Authorization: authorization } });
      const problem = await response.json() as { code?: string };
      return { status: response.status, code: problem.code };
    }, { path: eligibilityPath + '/' + parcelId, authorization });
    expect(denied).toEqual({ status: 404, code: 'RESOURCE_NOT_FOUND' });
  }
  expect(writes).toEqual([]);
});
