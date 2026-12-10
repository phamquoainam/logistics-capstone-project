import { test, expect } from '@playwright/test';
import { readFileSync, writeFileSync, appendFileSync, existsSync } from 'node:fs';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';

test('native Driver report and scoped Ops inbox use genuine HTTPS PG facts and clear unavailable source', async ({ page, context }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!, origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const input = JSON.parse(readFileSync(resolve(directory, 'incident-browser-private.json'), 'utf8')) as { email: string; driverEmail: string; password: string; siteId: string; siteCode: string; tripId: string; version: number; assignmentId: string; assignmentVersion: number };
  const secrets = resolve(directory, '..', 'native-http-secrets.txt');
  const json = async (path: string, body?: unknown, access?: string, extra: Record<string, string> = {}) => fetch(origin + path, { method: body === undefined ? 'GET' : 'POST', headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...(access ? { Authorization: 'Bearer ' + access } : {}), ...extra }, ...(body === undefined ? {} : { body: JSON.stringify(body) }), signal: AbortSignal.timeout(10000) });
  const login = await json('/api/v1/courier-auth/login', { email: input.driverEmail, password: input.password });expect(login.status).toBe(200);expect(login.headers.get('set-cookie')).toBeNull();
  const native = await login.json() as { accessToken: string; refreshToken: string };appendFileSync(secrets, native.accessToken + '\n' + native.refreshToken + '\n');
  const key = randomUUID(), path = '/api/v1/courier/trips/' + input.tripId + '/incidents';
  const body = { assignmentId: input.assignmentId, assignmentVersion: input.assignmentVersion, type: 'DELAY', reason: 'Synthetic HTTPS report declaration; no verified accident claimed' };
  const headers = { 'Idempotency-Key': key, 'If-Match': '"i' + input.version + '"' };
  try {
    const created = await json(path, body, native.accessToken, headers);expect(created.status).toBe(201);expect(created.headers.get('cache-control')).toBe('no-store');
    const result = await created.json() as { report: { reportId: string; tripId: string; reason: string; evidence: { lifecycleState: string; arrivalEventId: string }; handlingPolicyStatus: string }; receipt: { operationId: string; replayed: boolean } };
    expect(result.report.tripId).toBe(input.tripId);expect(result.report.reason).toBe(body.reason);expect(result.report.evidence.lifecycleState).toBe('ARRIVED');expect(result.report.evidence.arrivalEventId).toMatch(/^[a-f0-9-]{36}$/);expect(result.report.handlingPolicyStatus).toBe('NOT_CONFIGURED');expect(result.receipt.replayed).toBe(false);expect(new Set([key, result.report.reportId, result.receipt.operationId]).size).toBe(3);
    const retry = await json(path, body, native.accessToken, headers);expect(retry.status).toBe(200);expect((await retry.json()).report).toEqual(result.report);
    const recovery = await json('/api/v1/courier/incident-commands/' + key, undefined, native.accessToken);expect(recovery.status).toBe(200);expect((await recovery.json()).receipt.replayed).toBe(true);
    expect((await json(path, { ...body, reason: 'Different intent' }, native.accessToken, headers)).status).toBe(409);
    expect((await json(path, body, native.accessToken, { ...headers, 'Idempotency-Key': randomUUID(), 'If-Match': '"i' + (input.version - 1) + '"' })).status).toBe(412);
    expect((await json(path, { ...body, actorId: randomUUID() }, native.accessToken, { ...headers, 'Idempotency-Key': randomUUID() })).status).toBe(400);
    let ops = '';
    page.on('response', response => {if (new URL(response.url()).pathname === '/api/v1/ops-auth/login' && response.ok()) void response.json().then((value: { accessToken: string }) => {ops = value.accessToken;appendFileSync(secrets, ops + '\n');});});
    await page.goto('/ops/login');await page.getByLabel('Email nhân viên').fill(input.email);await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();await expect.poll(() => ops.length > 100).toBe(true);
    await page.getByRole('link', { name: 'Báo cáo chuyến', exact: true }).click();await expect(page.getByRole('heading', { name: 'Báo cáo chuyến', exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeEnabled();await page.getByRole('combobox', { name: 'Địa điểm', exact: true }).selectOption(input.siteCode);await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeEnabled();
    await page.getByLabel('ID chuyến', { exact: true }).fill(input.tripId);const filtered = page.waitForResponse(response => {const url = new URL(response.url());return response.request().method() === 'GET' && url.pathname === '/api/v1/ops/sites/' + input.siteId + '/linehaul-incidents' && url.searchParams.get('tripId') === input.tripId;});await page.getByRole('button', { name: 'Lọc', exact: true }).click();expect((await filtered).status()).toBe(200);
    const table = page.getByRole('table', { name: 'Báo cáo do tài xế gửi', exact: true });await expect(table.locator('tbody tr')).toHaveCount(4);await expect(table.getByText(body.reason, { exact: true })).toBeVisible();
    const row = table.locator('tbody tr').filter({ hasText: body.reason });await row.getByRole('button').click();await expect(page.getByText('Đây là lời báo của tài xế.', { exact: false })).toBeVisible();
    await page.reload();await expect(table.locator('tbody tr')).toHaveCount(4);await expect(page.getByRole('button', { name: 'Tải lại', exact: true })).toBeEnabled();
    expect((await page.request.get('/api/v1/ops/sites/' + randomUUID() + '/linehaul-incidents', { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(403);
    expect((await page.request.get('/api/v1/ops/sites/' + input.siteId + '/linehaul-incidents/' + randomUUID(), { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(404);
    expect((await page.request.get('/api/v1/ops/sites/' + input.siteId + '/linehaul-incidents?actorId=' + randomUUID(), { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(400);
    expect((await json(path, undefined, ops)).status).toBe(401);
    expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
    await page.screenshot({ path: resolve(directory, 'incident-real-desktop.png'), fullPage: true });await page.setViewportSize({ width: 390, height: 844 });await expect(table.locator('tbody tr')).toHaveCount(4);await page.screenshot({ path: resolve(directory, 'incident-real-mobile-web.png'), fullPage: true });
    writeFileSync(resolve(directory, 'incident-disable-request'), 'REQUEST', { flag: 'wx' });await expect.poll(() => existsSync(resolve(directory, 'incident-disabled-ack'))).toBe(true);
    await page.getByRole('button', { name: 'Tải lại', exact: true }).click();await expect(page.getByRole('alert')).toContainText('Nguồn báo cáo chưa khả dụng');await expect(table).toHaveCount(0);await expect(page.getByText('Chưa có báo cáo phù hợp', { exact: false })).toHaveCount(0);
    await page.setViewportSize({ width: 1280, height: 900 });await page.getByRole('button', { name: /Đăng xuất/ }).click();await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible();
    expect((await context.cookies()).some(cookie => cookie.name === '__Host-argopost.ops.refresh')).toBe(false);
    writeFileSync(resolve(directory, 'incident-http-browser-safe.json'), JSON.stringify({ sourceComposition: 'REAL_OWNED_HTTPS_NATIVE_JWT_OPS_WEB_PG18', reports: 4, originalKeyReplay: true, unavailableClearsPrivateTable: true, androidAcceptance: false, sharedTarget: false }));
  } finally {expect((await json('/api/v1/courier-auth/logout', { refreshToken: native.refreshToken })).status).toBe(204);native.accessToken = '';native.refreshToken = '';input.password = '';}
});
