import { test, expect } from '@playwright/test';
import { readFileSync, appendFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
import type { CaseInbox, CaseDetail, CaseResult } from '../src/customer/linehaul-incident-handling';

test('genuine Ops handles original v2 Native reports through both actual queues and preserves original receipts after reload', async ({ page, context }) => {
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!, origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const input = JSON.parse(readFileSync(resolve(directory, 'incident-handling-existing-private.json'), 'utf8')) as { actorId: string; email: string; password: string; originId: string; originCode: string; destinationId: string; destinationCode: string; tripId: string; reportIds: string[] };
  const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
  expect([input.actorId, input.originId, input.destinationId, input.tripId, ...input.reportIds].every(v => uuid.test(v))).toBe(true);
  expect(input.reportIds.length).toBeGreaterThan(0);expect(input.reportIds.length).toBeLessThanOrEqual(25);expect(new Set(input.reportIds).size).toBe(input.reportIds.length);
  const trace = { phase: 'STARTED', actorId: input.actorId, tripId: input.tripId, reportIds: input.reportIds, commands: [] as { siteId: string; key: string; action: string; expectedVersion: number; version: number; caseId: string; reportId: string }[], postCount: 0 };
  const save = (phase: string) => {trace.phase = phase;writeFileSync(resolve(directory, 'handling-existing-browser-safe.json'), JSON.stringify(trace));};
  let ops = '', csrf = '';
  page.on('response', response => {if (new URL(response.url()).pathname === '/api/v1/ops-auth/login' && response.ok()) void response.json().then((v: { accessToken: string }) => {ops = v.accessToken;appendFileSync(resolve(process.env.TASK_C_PRIVATE_DIRECTORY!, 'native-http-secrets.txt'), ops + '\n');});});
  page.on('request', request => {if (request.method() === 'POST' && /\/handling\/commands$/.test(new URL(request.url()).pathname)) trace.postCount++;});
  const heading = page.getByRole('heading', { name: 'Xử lý báo cáo chuyến', exact: true }), table = page.getByRole('table', { name: 'Hàng đợi xử lý báo cáo', exact: true });
  const detail = page.locator('section[aria-labelledby="handling-case-detail"]'), reload = page.getByRole('button', { name: 'Tải lại hàng đợi', exact: true });
  let current: CaseInbox, site = input.originId;
  const casePrefix = (id: string) => '/api/v1/ops/sites/' + id;
  async function selectSite(id: string, code: string) {
    await expect(reload).toBeEnabled();await page.getByRole('combobox', { name: /^Địa điểm xử lý/ }).selectOption(code);await expect(reload).toBeEnabled();site = id;
    const response = page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === casePrefix(id) + '/linehaul-incident-cases');
    await reload.click();const reply = await response;expect(reply.status()).toBe(200);current = await reply.json() as CaseInbox;
    expect(current.siteId).toBe(id);expect(current.nextAfter).toBeNull();await expect(table.locator('tbody tr')).toHaveCount(current.items.length);await expect(reload).toBeEnabled();return current;
  }
  async function open(id: string) {
    const index = current.items.findIndex(r => r.case.reportId === id);expect(index).toBeGreaterThanOrEqual(0);
    const response = page.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === casePrefix(site) + '/linehaul-incidents/' + id + '/handling');
    await table.locator('tbody tr').nth(index).getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();const reply = await response;expect(reply.status()).toBe(200);
    const value = await reply.json() as CaseDetail;expect(value.case.reportId).toBe(id);await expect(detail).toBeVisible();await expect(reload).toBeEnabled();return value;
  }
  async function command(id: string, action: 'ACKNOWLEDGE' | 'ESCALATE' | 'RESOLVE', version: number, reason: string) {
    await detail.getByRole('combobox', { name: /^Thao tác/ }).selectOption(action);await detail.getByRole('textbox', { name: /^Lý do/ }).fill(reason);
    const response = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === casePrefix(site) + '/linehaul-incidents/' + id + '/handling/commands');
    await detail.getByRole('button', { name: action === 'ACKNOWLEDGE' ? 'Tiếp nhận xử lý' : action === 'ESCALATE' ? 'Chuyển đầu kia của chuyến' : 'Kết thúc xử lý báo cáo', exact: true }).click();
    const reply = await response;expect(reply.status()).toBe(201);const request = reply.request(), key = request.headers()['idempotency-key'];csrf = request.headers()['x-csrf-token'];
    expect(uuid.test(key)).toBe(true);expect(request.headers()['if-match']).toBe('"i' + version + '"');expect(request.postDataJSON()).toEqual({ action, reason });
    const result = await reply.json() as CaseResult;expect(result.receipt).toMatchObject({ operationId: key, operation: 'LINEHAUL_INCIDENT_HANDLE', committedVersion: version + 1, outcome: 'COMMITTED', replayed: false });
    expect(result.event).toMatchObject({ actorId: input.actorId, siteId: site, action, reason, version: version + 1 });expect(result.case.reportId).toBe(id);expect(result.case.version).toBe(version + 1);
    trace.commands.push({ siteId: site, key, action, expectedVersion: version, version: result.case.version, caseId: result.case.caseId, reportId: id });save(action);
    await expect(page.getByRole('status').filter({ hasText: 'Đã ghi nhận' })).toContainText('phiên bản ' + (version + 1));await expect(reload).toBeEnabled();return result;
  }
  try {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.goto('/ops/login');await page.getByLabel('Email nhân viên').fill(input.email);await page.getByLabel('Mật khẩu', { exact: true }).fill(input.password);await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();await expect.poll(() => ops.length > 100).toBe(true);
    await page.getByRole('link', { name: 'Báo cáo chuyến', exact: true }).click();await page.getByRole('button', { name: 'Xử lý báo cáo', exact: true }).click();await expect(heading).toBeVisible();
    const mode = page.getByRole('button', { name: 'Xử lý báo cáo', exact: true });await expect(mode).toHaveAttribute('aria-pressed', 'true');await expect(mode).toHaveCSS('border-bottom-color', 'rgb(255, 122, 0)');await expect(reload).toBeEnabled();await expect(mode).toBeEnabled();await mode.focus();await expect(mode).toBeFocused();await page.keyboard.press('Tab');await expect(page.getByRole('combobox', { name: /^Địa điểm xử lý/ })).toBeFocused();
    let firstAck: CaseResult | undefined;
    for (const id of input.reportIds) {
      await selectSite(input.originId, input.originCode);const original = await open(id);expect(original.case.state).toBe('NEW');expect(original.case.version).toBe(1);
      expect(original.allowedActions).toEqual(['ACKNOWLEDGE', 'ESCALATE']);const ack = await command(id, 'ACKNOWLEDGE', 1, 'Origin acknowledges the actual Driver report');firstAck ??= ack;
      expect(ack.case.firstAcknowledgedAt).not.toBeNull();
      const stale = await page.request.post(casePrefix(site) + '/linehaul-incidents/' + id + '/handling/commands', { headers: { Authorization: 'Bearer ' + ops, Origin: origin, 'X-CSRF-Token': csrf, 'Idempotency-Key': randomUUID(), 'If-Match': '"i1"' }, data: { action: 'RESOLVE', reason: 'Stale version must not mutate the case' } });expect(stale.status()).toBe(412);
      const moved = await command(id, 'ESCALATE', 2, 'Forward to the genuine other Trip endpoint');expect(moved.case.queueSiteId).toBe(input.destinationId);expect(moved.case.firstAcknowledgedAt).toBe(ack.case.firstAcknowledgedAt);expect(moved.case.queueAcknowledgedAt).toBeNull();
      await selectSite(input.destinationId, input.destinationCode);const receiver = await open(id);expect(receiver.case.state).toBe('ESCALATED');expect(receiver.allowedActions).toEqual(['ACKNOWLEDGE']);
      const received = await command(id, 'ACKNOWLEDGE', 3, 'Destination explicitly acknowledges its queue');expect(received.case.firstAcknowledgedAt).toBe(ack.case.firstAcknowledgedAt);
      const ended = await command(id, 'RESOLVE', 4, 'Report handling concluded without a physical reroute');expect(ended.case.state).toBe('RESOLVED');expect(ended.case.ackDueAt).toBe(original.case.ackDueAt);expect(ended.case.resolutionDueAt).toBe(original.case.resolutionDueAt);
      await expect(detail).toContainText('Phiên bản 5');await expect(detail.getByRole('combobox')).toHaveCount(0);
    }
    expect(firstAck).toBeDefined();const originalKey = firstAck!.receipt.operationId;
    await page.reload();
    const tripField = page.getByLabel('ID chuyến', { exact: true });
    await expect(tripField).toBeEnabled();
    let filteredReads = 0, receiptReads = 0;
    page.on('request', request => {
      const url = new URL(request.url());
      if (url.pathname.endsWith('/linehaul-incidents') && url.searchParams.has('tripId')) filteredReads++;
      if (url.pathname.includes('/incident-case-commands/')) receiptReads++;
    });
    // Both prefixes are genuine identifiers. An extra character must not trigger a scoped lookup.
    await tripField.fill(input.tripId + '0');
    await tripField.press('Enter');
    await expect(tripField).toHaveValue(input.tripId + '0');
    await expect(tripField).toHaveAttribute('aria-invalid', 'true');
    await page.getByRole('button', { name: 'Xử lý báo cáo', exact: true }).click();
    await selectSite(input.originId, input.originCode);
    const keyField = page.getByRole('textbox', { name: /^Mã yêu cầu gốc/ });
    await keyField.fill(originalKey + '0');
    await page.getByRole('button', { name: 'Tra cứu biên nhận', exact: true }).click();
    await expect(keyField).toHaveValue(originalKey + '0');
    await expect(keyField).toHaveAttribute('aria-invalid', 'true');
    await expect(keyField).toBeFocused();
    expect(filteredReads).toBe(0);
    expect(receiptReads).toBe(0);
    await page.getByRole('textbox', { name: /^Mã yêu cầu gốc/ }).fill(originalKey);await page.getByRole('button', { name: 'Tra cứu biên nhận', exact: true }).click();
    await expect(page.getByRole('status').filter({ hasText: 'Đã ghi nhận' })).toContainText('phiên bản 2');await expect(detail).toContainText('Phiên bản 5');await expect(reload).toBeEnabled();
    expect(receiptReads).toBe(1);
    const beforeUnknown = trace.postCount;await page.getByRole('textbox', { name: /^Mã yêu cầu gốc/ }).fill(randomUUID());await page.getByRole('button', { name: 'Tra cứu biên nhận', exact: true }).click();await expect(page.getByRole('alert')).toContainText('Chưa thấy biên nhận');await expect(page.getByRole('alert')).toContainText('Thông báo này chỉ áp dụng cho việc tra cứu biên nhận');await expect(detail).toContainText('Đã kết thúc xử lý · Phiên bản 5');expect(trace.postCount).toBe(beforeUnknown);
    const receipt = page.locator('section[aria-labelledby="incident-command-receipt"]');await expect(receipt).toContainText('Đây là kết quả của yêu cầu gốc');await expect(receipt.getByRole('status')).toContainText('phiên bản 2');await receipt.getByText('Chi tiết biên nhận', { exact: true }).click();await expect(receipt.locator('code')).toHaveText(originalKey);
    const queueRegion = page.getByRole('region', { name: 'Hàng đợi xử lý báo cáo', exact: true });await queueRegion.focus();await page.keyboard.press('ArrowRight');await expect(queueRegion).toBeFocused();
    expect((await page.request.get('/api/v1/ops/sites/' + randomUUID() + '/linehaul-incident-cases', { headers: { Authorization: 'Bearer ' + ops, Origin: origin } })).status()).toBe(403);
    expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);await page.screenshot({ path: resolve(directory, 'handling-existing-desktop.png'), fullPage: true });
    await page.setViewportSize({ width: 1024, height: 768 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);await expect(detail).toContainText('Phiên bản 5');await page.screenshot({ path: resolve(directory, 'handling-existing-tablet.png'), fullPage: true });
    await page.setViewportSize({ width: 390, height: 844 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);await expect(detail).toContainText('Phiên bản 5');await page.screenshot({ path: resolve(directory, 'handling-existing-narrow.png'), fullPage: true });
    await page.getByRole('button', { name: /Đăng xuất/ }).click();await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible();expect((await context.cookies()).some(c => c.name === '__Host-argopost.ops.refresh')).toBe(false);
    expect(trace.commands.length).toBe(input.reportIds.length * 4);expect(trace.postCount).toBe(trace.commands.length);save('ACTUAL_MAIN_JAR_WEB_ACK_ESCALATE_RECEIVER_ACK_RESOLVE_RELOAD_RECOVERY_PRIVACY_PASS');
  } finally {input.password = '';ops = '';csrf = '';}
});
