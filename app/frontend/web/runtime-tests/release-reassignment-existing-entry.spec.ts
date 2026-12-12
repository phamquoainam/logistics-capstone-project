import { expect, test } from '@playwright/test';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import type { AssignmentLoad } from '../src/customer/delivery-assignments';
import type { ReleaseResult, ReleaseWorkspace } from '../src/customer/station-delivery-release';

test('an old Station scan cannot carry over to a reassigned load', async ({ page }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const input: { email: string; password: string; siteId: string; siteCode: string; assignment: string;
    courier: string; replacement: string; labels: { parcelId: string; barcode: string }[] } =
    JSON.parse(readFileSync(resolve(directory, 'release-reassignment-private.json'), 'utf8'));
  const { assignment, siteId, courier, replacement, labels } = input;
  expect(labels).toHaveLength(2);
  expect(replacement).not.toBe(courier);
  const detail = `/api/v1/ops/sites/${siteId}/delivery-assignments/${assignment}`;
  const release = detail + '/release';
  const writes: string[] = [];
  page.on('request', request => {
    const path = new URL(request.url()).pathname;
    if (path.startsWith('/api/v1/ops/sites/') && request.method() !== 'GET') writes.push(path);
  });
  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(input.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);
  const profile = async () => {
    const response = await page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/ops-auth/me' && r.request().method() === 'GET');
    expect(response.status()).toBe(200);
    const subject = await response.json() as { accountId: string; purpose: string; environment: string };
    expect(subject.purpose).toBe('OPERATIONS');
    expect(['LOCAL', 'TEST']).toContain(subject.environment);
    expect(subject.accountId).toMatch(/^[0-9a-f-]{36}$/);
    return { accountId: subject.accountId, environment: subject.environment };
  };
  const signedIn = profile();
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  const operator = await signedIn;
  const assignments = page.getByRole('link', { name: 'Phân công giao hàng', exact: true });
  await expect(assignments).toBeVisible();
  // Exercise the actual rotating refresh cookie and profile before the first
  // assignment read. No injected access token or replacement Station command.
  const renewal = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/ops-auth/refresh' && r.request().method() === 'POST');
  const restored = profile();
  await page.reload();
  expect((await renewal).status()).toBe(200);
  expect(await restored).toEqual(operator);
  expect(writes).toHaveLength(0);
  await assignments.click();
  const site = page.getByLabel('Station', { exact: true });
  await expect(site.locator('option', { hasText: input.siteCode })).toHaveCount(1);
  if (await site.inputValue() !== input.siteCode) await site.selectOption(input.siteCode);
  else await page.getByRole('button', { name: 'Tải lại', exact: true }).click();

  const barcode = page.getByLabel('Quét hoặc nhập mã kiện', { exact: true });
  async function open(version: number, courierId: string) {
    await page.getByRole('button', { name: 'Xem ' + assignment.slice(-8), exact: true }).click();
    const read = page.waitForResponse(r => new URL(r.url()).pathname === release && r.request().method() === 'GET');
    await page.getByRole('button', { name: 'Bàn giao cho Courier', exact: true }).click();
    const response = await read;
    expect(response.status()).toBe(200);
    const current = await response.json() as ReleaseWorkspace;
    expect(current).toMatchObject({ load: { reference: { assignmentId: assignment, assignmentVersion: version }, siteId, courierId },
      scans: { parcelIds: [] }, courierConfirmed: false, opsConfirmed: false, completed: null, canConfirm: false });
    await expect(barcode).toHaveValue('');
  }
  async function scan(value: string) {
    const recorded = page.waitForResponse(r => new URL(r.url()).pathname === release + '/scans' && r.request().method() === 'POST');
    await barcode.fill(value);
    await barcode.press('Enter');
    const response = await recorded;
    expect(await response.request().headerValue('if-match')).toBe('"1"');
    return response;
  }

  await open(1, courier);
  const first = await scan(labels[0].barcode);
  expect(first.status()).toBe(200);
  const result = await first.json() as ReleaseResult;
  expect(result.receipt).toMatchObject({ assignmentId: assignment, assignmentVersion: 1, operation: 'SCAN', replayed: false });
  expect(result.workspace.scans.parcelIds).toEqual([labels[0].parcelId]);
  expect(result.workspace.completed).toBeNull();
  const receipt = page.getByText(result.receipt.operationId, { exact: false });
  await expect(receipt).toBeVisible();
  await expect(barcode).toBeEnabled();
  // The JUnit fixture issues its existing authorized reassignment only after the first readback.
  writeFileSync(resolve(directory, 'release-scan-observed'), '', { flag: 'wx' });
  await expect.poll(() => existsSync(resolve(directory, 'release-reassigned'))).toBe(true);
  const refreshed = page.waitForResponse(r => new URL(r.url()).pathname === detail && r.request().method() === 'GET');
  const stale = await scan(labels[1].barcode);
  expect(stale.status()).toBe(412);
  const read = await refreshed;
  expect(read.status()).toBe(200);
  const latest = await read.json() as AssignmentLoad;
  expect(latest.assignment).toMatchObject({ id: assignment, version: 2, courierId: replacement });
  await expect(page.getByRole('alert')).toContainText('phân công đã thay đổi');
  await expect(receipt).toHaveCount(0);
  await expect(page.getByLabel('Toàn bộ mã kiện trong phân công')).toHaveCount(0);
  await expect(barcode).toHaveCount(0);
  await page.getByRole('button', { name: 'Tải lại', exact: true }).click();
  await open(2, replacement);
  await expect(receipt).toHaveCount(0);
  await page.getByRole('button', { name: /Đăng xuất/ }).click();
  await expect(page.getByLabel('Email nhân viên', { exact: true })).toBeVisible();
  await expect(barcode).toHaveCount(0);
  await expect(receipt).toHaveCount(0);
  expect((await page.context().cookies()).some(cookie => cookie.name === '__Host-argopost.ops.refresh')).toBe(false);
  expect(writes).toEqual([release + '/scans', release + '/scans']);
});
