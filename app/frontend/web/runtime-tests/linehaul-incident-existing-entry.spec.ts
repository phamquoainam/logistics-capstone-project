import { test, expect } from '@playwright/test';
import { readFileSync, appendFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';

test('Ops browser reads the exact existing Native-created report IDs from the same full JAR and PG', async ({ page, context }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!, origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const input = JSON.parse(readFileSync(resolve(directory, 'incident-existing-private.json'), 'utf8')) as { actorId: string; email: string; password: string; siteId: string; siteCode: string; tripId: string; reportIds: string[] };
  const uuid = /^[a-f0-9-]{36}$/;
  expect(uuid.test(input.actorId) && uuid.test(input.siteId) && uuid.test(input.tripId)).toBe(true);
  expect(input.reportIds.length).toBeGreaterThan(0);expect(input.reportIds.length).toBeLessThanOrEqual(25);
  expect(new Set(input.reportIds).size).toBe(input.reportIds.length);expect(input.reportIds.every(id => uuid.test(id))).toBe(true);
  const expectedIds = [...input.reportIds].sort(), prefix = '/api/v1/ops/sites/' + input.siteId + '/linehaul-incidents';
  const secrets = resolve(directory, 'native-http-secrets.txt');let ops = '';
  page.on('response', response => {if (new URL(response.url()).pathname === '/api/v1/ops-auth/login' && response.ok()) void response.json().then((value: { accessToken: string }) => {ops = value.accessToken;appendFileSync(secrets, ops + '\n');});});
  try {
    await page.goto('/ops/login');await page.getByLabel('Email nhân viên').fill(input.email);await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();await expect.poll(() => ops.length > 100).toBe(true);
    await page.getByRole('link', { name: 'Báo cáo chuyến', exact: true }).click();await expect(page.getByRole('heading', { name: 'Báo cáo chuyến', exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeEnabled();await page.getByRole('combobox', { name: 'Địa điểm', exact: true }).selectOption(input.siteCode);
    await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeEnabled();await page.getByLabel('ID chuyến', { exact: true }).fill(input.tripId);
    const filtered = page.waitForResponse(response => {const url = new URL(response.url());return response.request().method() === 'GET' && url.pathname === prefix && url.searchParams.get('tripId') === input.tripId;});
    await page.getByRole('button', { name: 'Lọc', exact: true }).click();const reply = await filtered;expect(reply.status()).toBe(200);
    const inbox = await reply.json() as { items: { reportId: string; tripId: string; reason: string; reportSequence: number }[]; total: number; nextAfter: string | null };
    expect(inbox.total).toBe(expectedIds.length);expect(inbox.nextAfter).toBeNull();expect(inbox.items.map(row => row.reportId).sort()).toEqual(expectedIds);
    expect(inbox.items.every(row => row.tripId === input.tripId)).toBe(true);
    const table = page.getByRole('table', { name: 'Báo cáo do tài xế gửi', exact: true });await expect(table.locator('tbody tr')).toHaveCount(expectedIds.length);
    for (const row of inbox.items) {
      const detail = page.waitForResponse(response => response.request().method() === 'GET' && new URL(response.url()).pathname === prefix + '/' + row.reportId);
      await page.getByRole('button', { name: 'Xem báo cáo ' + row.reportSequence, exact: true }).click();const response = await detail;expect(response.status()).toBe(200);
      const report = await response.json() as { reportId: string; tripId: string; reason: string };
      expect(report.reportId).toBe(row.reportId);expect(report.tripId).toBe(input.tripId);expect(report.reason).toBe(row.reason);
      await expect(page.getByText('Đây là lời báo của tài xế.', { exact: false })).toBeVisible();
    }
    await page.reload();
    await page.getByRole('combobox', { name: 'Địa điểm', exact: true }).selectOption(input.siteCode);
    await expect(table.locator('tbody tr')).toHaveCount(expectedIds.length);
    expect((await page.request.get('/api/v1/ops/sites/' + randomUUID() + '/linehaul-incidents', { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(403);
    expect((await page.request.get(prefix + '/' + randomUUID(), { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(404);
    expect((await page.request.get(prefix + '?actorId=' + randomUUID(), { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(400);
    expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
    await page.screenshot({ path: resolve(directory, 'incident-existing-ops-desktop.png'), fullPage: true });await page.setViewportSize({ width: 390, height: 844 });await expect(table.locator('tbody tr')).toHaveCount(expectedIds.length);
    await page.screenshot({ path: resolve(directory, 'incident-existing-ops-mobile-web.png'), fullPage: true });
    await page.setViewportSize({ width: 1280, height: 900 });await page.getByRole('button', { name: /Đăng xuất/ }).click();await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible();
    expect((await context.cookies()).some(cookie => cookie.name === '__Host-argopost.ops.refresh')).toBe(false);
    writeFileSync(resolve(directory, 'incident-existing-browser-safe.json'), JSON.stringify({ sourceComposition: 'EXISTING_FULL_MAIN_JAR_NATIVE_REPORT_OPS_BROWSER_SAME_PG', reports: expectedIds.length, exactOwningPgIds: true, nativeWritesByThisBrowser: 0, androidAcceptanceByThisBrowser: false, sharedTarget: false }));
  } finally {input.password = '';ops = '';}
});
