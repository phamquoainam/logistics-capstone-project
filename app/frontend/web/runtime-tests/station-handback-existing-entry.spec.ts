import { test, expect } from '@playwright/test';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

test('Station reviews committed two-parcel handback using scoped Operations HTTPS', async ({ page }) => {
  const root = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: {email: string; password: string; site: string; confirmation: string; shipment: string; scannedParcel?: string} = JSON.parse(readFileSync(join(root, 'station-handback-private.json'), 'utf8'));
  const record = (stage: string) => writeFileSync(join(root,'phase.txt'), stage);
  const origin = process.env.S003_BROWSER_ORIGIN!;
  const path = '/api/v1/ops/sites/' + input.site + '/handbacks';
  const errors: number[] = [];
  let reads = 0, details = 0, received = false;
  page.on('pageerror', () => errors.push(1));
  page.on('response', r => {
    const url = new URL(r.url());
    if (!url.pathname.includes('/handbacks') || !url.pathname.startsWith('/api/')) return;
    if (url.origin !== origin || r.request().method() !== 'GET' || r.status() !== (received && url.pathname === path + '/' + input.confirmation ? 404 : 200) ||
       !r.headers()['cache-control']?.includes('no-store')) errors.push(r.status());
    if (url.pathname === path) reads++;
    if (url.pathname === path + '/' + input.confirmation) details++;
  });
  const wait = (route: string) => page.waitForResponse(r => r.url() === origin + route, { timeout: 15000 });
  record('LOGIN');
  await page.goto('/ops/login');
  await page.locator('#staff-email').fill(input.email);
  await page.locator('#staff-password').fill(input.password);
  const login = wait('/api/v1/ops-auth/login');
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  expect((await login).status()).toBe(200);
  try {
    record('DIRECTORY');
    const queue = page.getByRole('link', {name:'Nhận lại kiện',exact:true});
    await expect(queue).toBeVisible();
    const sites = wait('/api/v1/ops/sites');
    await queue.click();
    const response = await sites;
    expect(response.status()).toBe(200);
    const site = (await response.json()).sites.find((s: {id:string}) => s.id === input.site);
    expect(Boolean(site)).toBeTruthy();
    record('STATION');
    const selector = page.getByLabel('Trạm nhận');
    await expect(selector).toBeEnabled();
    if (await selector.inputValue() !== site.code) await selector.selectOption({label:site.code});
    record('PENDING');
    const view = page.getByRole('button',{name:'Xem kiện của lô ' + input.shipment, exact:true});
    await expect(view).toBeVisible();
    const incoming = wait(path + '/' + input.confirmation);
    record('DETAIL');
    await view.click();
    const detail = await incoming;
    expect(detail.status()).toBe(200);
    const data = await detail.json();
    expect(data.summary.shipment === input.shipment).toBeTruthy();
    expect(data.parcels).toHaveLength(2);
    const scanned = input.scannedParcel ? 1 : 0;
    expect(data.parcels.every((p: {parcel: string; scan: unknown}) =>
      p.parcel === input.scannedParcel ? typeof p.scan === 'string' : p.scan === null)).toBeTruthy();
    expect(data.parcels.filter((p: {scan: unknown}) => p.scan !== null)).toHaveLength(scanned);
    await expect(page.getByRole('heading',{name:'Kiện trong lô'})).toBeFocused();
    await expect(page.getByText(`Bạn đã quét ${scanned}/2`)).toBeVisible();
    await expect(page.getByText('Chưa quét',{exact:true})).toHaveCount(2 - scanned);
    await page.getByRole('button',{name:'Đóng chi tiết'}).click();
    await expect(view).toBeFocused();
    expect(reads).toBeGreaterThanOrEqual(1);
    expect(details).toBe(1);
    if (input.scannedParcel) {
      record('PARTIAL');
      writeFileSync(join(root, 'partial-read'), 'ok', {flag: 'wx'});
      await expect.poll(() => existsSync(join(root, 'receipt-committed')), {timeout: 45000}).toBe(true);
      received = true;
      const removed = wait(path + '/' + input.confirmation);
      await view.click();
      expect((await removed).status()).toBe(404);
      await expect(page.getByRole('alert')).toContainText('Hồ sơ không còn trong danh sách chờ');
      await expect(page.getByText(input.shipment)).toHaveCount(0);
      await expect(page.getByText(input.scannedParcel)).toHaveCount(0);
      await expect(view).toHaveCount(0);
      record('RELOAD');
      await page.getByRole('button', {name: 'Tải lại danh sách'}).click();
      await expect(page.getByText('Không có hồ sơ chờ nhận tại trạm này.')).toBeVisible();
      await expect(page.getByRole('alert')).toHaveCount(0);
      expect(reads).toBeGreaterThanOrEqual(2);
      expect(details).toBe(2);
    }
    expect(errors).toHaveLength(0);
    record('CHECKED');
  } finally {
    const logout = wait('/api/v1/ops-auth/logout');
    await page.getByRole('button',{name:'Đăng xuất',exact:true}).first().click();
    expect((await logout).status()).toBe(204);
    await expect(page).toHaveURL(/\/ops\/login$/);
  }
  record('LOGGED_OUT');
});
