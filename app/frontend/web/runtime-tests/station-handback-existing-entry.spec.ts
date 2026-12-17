import { test, expect } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

test('Station reviews committed two-parcel handback using scoped Operations HTTPS', async ({ page }) => {
  const root = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: {email: string; password: string; site: string; confirmation: string; shipment: string} = JSON.parse(readFileSync(join(root, 'station-handback-private.json'), 'utf8'));
  const record = (stage: string) => writeFileSync(join(root,'phase.txt'), stage);
  const origin = process.env.S003_BROWSER_ORIGIN!;
  const path = '/api/v1/ops/sites/' + input.site + '/handbacks';
  const errors: number[] = [];
  let reads = 0, details = 0;
  page.on('pageerror', () => errors.push(1));
  page.on('response', r => {
    const url = new URL(r.url());
    if (!url.pathname.includes('/handbacks') || !url.pathname.startsWith('/api/')) return;
    if (url.origin !== origin || r.request().method() !== 'GET' || r.status() !== 200 ||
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
    expect(data.parcels.every((p: {scan:unknown}) => p.scan === null)).toBeTruthy();
    await expect(page.getByRole('heading',{name:'Kiện trong lô'})).toBeFocused();
    await expect(page.getByText(/Bạn đã quét 0\/2/)).toBeVisible();
    await expect(page.getByText('Chưa quét',{exact:true})).toHaveCount(2);
    await page.getByRole('button',{name:'Đóng chi tiết'}).click();
    await expect(view).toBeFocused();
    expect(reads).toBeGreaterThanOrEqual(1);
    expect(details).toBe(1);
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
