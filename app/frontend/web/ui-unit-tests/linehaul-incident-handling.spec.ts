import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { incidentId as id, site, otherSite, actor, reportId, caseId, report, incidentCase, acknowledged, event, ackEvent, result } from '../unit-tests/fixtures/linehaul-incident-handling';

/** Intercepted presentation/recovery/privacy fixtures. Never genuine API/PG/UAT evidence. */
async function fixture(page: Page, ackOverdue = false) {
  const state = { phase: 1, handle: true, readStatus: 200, lose: '' as '' | 'BEFORE' | 'AFTER', laterAfterLoss: false, writes: [] as { key: string; match: string; body: { action: string; reason: string } }[], receipts: new Map<string, ReturnType<typeof result>>(), lookups: 0, detailReads: 0, unhandled: [] as string[] };
  const current = () => state.phase === 1 ? incidentCase() : state.phase === 2 ? acknowledged() : { ...acknowledged(), state: 'RESOLVED', version: 3, updatedAt: '2026-12-09T00:02:00Z' };
  const events = () => state.phase === 1 ? [event()] : state.phase === 2 ? [event(), state.receipts.values().next().value?.event ?? ackEvent()] : [event(), state.receipts.values().next().value?.event ?? ackEvent(), { ...ackEvent(), eventId: id(14), action: 'RESOLVE', version: 3, fromState: 'ACKNOWLEDGED', reason: 'Later persisted handling result', occurredAt: current().updatedAt, case: current() }];
  const observedAt = ackOverdue ? '2026-12-09T00:15:00.000001Z' : '2026-12-09T00:03:00Z';
  await page.route('**/api/v1/**', async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-incident-ops-challenge' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: actor, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: actor, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (path.endsWith('/logout')) return route.fulfill({ status: 204 });
    if (path === '/api/v1/ops/sites') return reply({ sites: [{ id: site, code: 'INCIDENT-ORIGIN', name: 'Synthetic origin', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }, { id: otherSite, code: 'INCIDENT-OTHER', name: 'Synthetic other end', type: 'HUB', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ'], effectiveFrom: '2026-01-01T00:00:00Z', effectiveTo: null }] });
    if (path.includes('/incident-case-commands/')) {state.lookups++;const key = path.split('/').at(-1)!;const original = state.receipts.get(key);return original ? reply({ ...original, receipt: { ...original.receipt, replayed: true } }) : reply({ code: 'RESOURCE_NOT_FOUND' }, 404);}
    if (request.method() === 'POST' && path.endsWith('/handling/commands')) {
      const body = request.postDataJSON(), key = request.headers()['idempotency-key'], match = request.headers()['if-match'];state.writes.push({ key, match, body });
      if (state.lose === 'BEFORE') {state.lose = '';return route.abort('failed');}
      const existing = state.receipts.get(key);if (existing) return reply({ ...existing, receipt: { ...existing.receipt, replayed: true } });
      state.phase = 2;const value = result();value.event.reason = body.reason;value.receipt.operationId = key;state.receipts.set(key, structuredClone(value));
      if (state.lose === 'AFTER') {state.lose = '';if (state.laterAfterLoss) state.phase = 3;return route.abort('failed');}return reply(value, 201);
    }
    if (state.readStatus !== 200 && path.includes('/ops/sites/')) return reply({ code: state.readStatus === 403 ? 'AUTHORITY_REQUIRED' : 'TRANSFER_UNAVAILABLE' }, state.readStatus);
    if (path.endsWith('/linehaul-incident-cases')) {
      const empty = path.includes(otherSite);
      return reply({ schemaVersion: 'LINEHAUL_INCIDENT_CASE_INBOX_2', siteId: empty ? otherSite : site, items: empty ? [] : [{ case: current(), ackOverdue, resolutionOverdue: false }], total: empty ? 0 : 1, nextAfter: null, observedAt });
    }
    if (path.endsWith('/handling/history')) return reply({ schemaVersion: 'LINEHAUL_INCIDENT_CASE_HISTORY_2', caseId, reportId, items: events(), total: state.phase, nextAfterVersion: null });
    if (path.endsWith('/handling')) {state.detailReads++;return reply({ schemaVersion: 'LINEHAUL_INCIDENT_CASE_DETAIL_2', case: current(), observedAt, ackOverdue, resolutionOverdue: false, allowedActions: !state.handle || state.phase === 3 ? [] : state.phase === 1 ? ['ACKNOWLEDGE', 'ESCALATE'] : ['RESOLVE', 'ESCALATE'] });}
    if (path.endsWith('/linehaul-incidents/' + reportId)) {expect(url.searchParams.get('view')).toBe('INCIDENT_HANDLING_2');return reply(report());}
    if (path.endsWith('/linehaul-incidents')) return reply({ code: 'TRANSFER_UNAVAILABLE' }, 503);
    state.unhandled.push(path);return reply({ code: 'UI_FIXTURE_UNSUPPORTED' }, 404);
  });
  await page.goto('/ops/linehaul-incidents');await page.getByRole('button', { name: 'Xử lý báo cáo', exact: true }).click();await expect(page.getByRole('heading', { name: 'Xử lý báo cáo chuyến', exact: true })).toBeVisible();await expect(page.getByRole('button', { name: 'Mở hồ sơ', exact: true })).toBeEnabled();
  return state;
}
async function open(page: Page) {await page.getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();await expect(page.locator('section[aria-labelledby="handling-case-detail"] > p').filter({ hasText: report().reason })).toBeVisible();}

test('current read-only actions, unavailable source and revoked READ never become an enabled or empty successful workflow', async ({ page }) => {
  const state = await fixture(page);state.handle = false;await open(page);await expect(page.getByRole('textbox', { name: 'Lý do', exact: true })).toHaveCount(0);await expect(page.getByText('Hiện không có thao tác được phép tại địa điểm này.')).toBeVisible();
  state.readStatus = 503;await page.getByRole('button', { name: 'Tải lại hàng đợi', exact: true }).click();await expect(page.getByRole('alert')).toContainText('chưa khả dụng');await expect(page.getByText('Chưa có hồ sơ trong hàng đợi đã kiểm tra.')).toHaveCount(0);
  state.readStatus = 200;await page.getByRole('button', { name: 'Tải lại hàng đợi', exact: true }).click();await open(page);state.readStatus = 403;await page.getByRole('button', { name: 'Tải lại hàng đợi', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('không còn đủ quyền');await expect(page.getByText(report().reason, { exact: true })).toHaveCount(0);await expect(page.getByRole('table')).toHaveCount(0);await expect(page.getByRole('button', { name: 'Kiểm tra lại địa điểm', exact: true })).toBeEnabled();expect(state.writes).toEqual([]);expect(state.unhandled).toEqual([]);
});
test('lost reply recovers original receipt without overwriting a later current case or duplicating intent', async ({ page }) => {
  const state = await fixture(page);await open(page);state.lose = 'AFTER';state.laterAfterLoss = true;await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Explicit original Ops reason');await page.getByRole('button', { name: 'Tiếp nhận xử lý', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true })).toBeEnabled();await expect(page.getByRole('textbox', { name: 'Lý do', exact: true })).toBeDisabled();await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true }).click();
  await expect(page.getByRole('status').filter({ hasText: 'Biên nhận yêu cầu trước' })).toContainText('phiên bản 2');await expect(page.getByText('Đã kết thúc xử lý · Phiên bản 3', { exact: true })).toBeVisible();expect(state.writes).toHaveLength(1);expect(state.writes[0].match).toBe('"i1"');expect(state.writes[0].body).toEqual({ action: 'ACKNOWLEDGE', reason: 'Explicit original Ops reason' });expect(state.lookups).toBe(1);expect(state.unhandled).toEqual([]);
});
test('unknown404 preserves original intent and explicit retry first revalidates current resource', async ({ page }) => {
  const state = await fixture(page);await open(page);state.lose = 'BEFORE';await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Original retry reason');await page.getByRole('button', { name: 'Tiếp nhận xử lý', exact: true }).click();await page.getByRole('button', { name: 'Tra cứu yêu cầu gốc', exact: true }).click();await expect(page.getByRole('alert')).toContainText('Chưa thấy biên nhận');
  await expect(page.getByRole('button', { name: 'Lịch sử báo cáo', exact: true })).toBeDisabled();await expect(page.getByRole('button', { name: 'Xử lý báo cáo', exact: true })).toBeDisabled();
  const reads = state.detailReads;await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();await expect(page.getByText('Đã tiếp nhận · Phiên bản 2', { exact: true })).toBeVisible();expect(state.writes).toHaveLength(2);expect(state.writes[1]).toEqual(state.writes[0]);expect(state.detailReads).toBeGreaterThan(reads);expect(state.receipts.size).toBe(1);expect(state.unhandled).toEqual([]);
});
test('site change and logout clear private decisions and the actual layout stays usable at390', async ({ page }, testInfo) => {
  const state = await fixture(page);await open(page);await page.screenshot({ path: testInfo.outputPath('incident-handling-desktop-fixture.png'), fullPage: false });await page.setViewportSize({ width: 390, height: 844 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.getByRole('textbox', { name: 'Lý do', exact: true }).scrollIntoViewIfNeeded();await page.screenshot({ path: testInfo.outputPath('incident-handling-narrow-fixture.png'), fullPage: false });await page.getByRole('combobox', { name: 'Địa điểm xử lý', exact: true }).selectOption('INCIDENT-OTHER');await expect(page.getByText('Chưa có hồ sơ trong hàng đợi đã kiểm tra.')).toBeVisible();await expect(page.getByText(report().reason, { exact: true })).toHaveCount(0);await expect(page.getByRole('textbox', { name: 'Lý do', exact: true })).toHaveCount(0);
  await page.getByRole('combobox', { name: 'Địa điểm xử lý', exact: true }).selectOption('INCIDENT-ORIGIN');await open(page);await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click();await expect(page).toHaveURL(/\/ops\/login$/);await expect(page.getByText(report().reason, { exact: true })).toHaveCount(0);expect(state.writes).toEqual([]);expect(state.unhandled).toEqual([]);
});

test('a parallel denial after a report outage clears the prior receipt and site', async ({ page }) => {
  const state = await fixture(page);
  await open(page);
  await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic incident response');
  await page.getByRole('button', { name: 'Tiếp nhận xử lý', exact: true }).click();
  const receipt = page.getByRole('heading', { name: 'Biên nhận yêu cầu', exact: true });
  await expect(receipt).toBeVisible();
  await expect(page.getByText('Đã tiếp nhận · Phiên bản 2', { exact: true })).toBeVisible();
  const failed = page.waitForResponse(r => r.status() === 503 && new URL(r.url()).pathname.endsWith('/linehaul-incidents/' + reportId));
  await page.route('**/linehaul-incidents/' + reportId + '?*', route =>
    route.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' } }));
  await page.route('**/handling/history*', async route => {
    await (await failed).finished();
    await route.fulfill({ status: 403, json: { code: 'AUTHORITY_REQUIRED' } });
  });
  await page.getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('không còn đủ quyền');
  await expect(receipt).toHaveCount(0);
  await expect(page.getByLabel('Mã yêu cầu gốc', { exact: true })).toHaveValue('');
  await expect(page.getByLabel('Địa điểm xử lý')).toHaveValue('');
  expect(state.writes).toHaveLength(1);
});

test('handling refuses an overlong receipt key without looking up its valid prefix', async ({ page }) => {
  const state = await fixture(page);
  const key = page.getByLabel('Mã yêu cầu gốc', { exact: true });
  await key.fill(id(28) + '1');
  await page.getByRole('button', { name: 'Tra cứu biên nhận', exact: true }).click();
  await expect(key).toHaveValue(id(28) + '1');
  await expect(page.getByRole('alert')).toContainText('mã yêu cầu gốc hợp lệ');
  await expect(key).toBeFocused();
  await expect(key).toHaveAttribute('aria-invalid', 'true');
  expect(state.lookups).toBe(0);
  await key.fill(id(28));
  await key.press('Enter');
  await expect(page.getByRole('alert')).toContainText('Chưa thấy biên nhận');
  expect(state.lookups).toBe(1);
  expect(state.writes).toEqual([]);
});

test('report history refuses an overlong trip UUID until corrected', async ({ page }) => {
  const state = await fixture(page);
  const filters: string[] = [];
  await page.route(url => url.pathname.endsWith('/linehaul-incidents'), route => {
    const filter = new URL(route.request().url()).searchParams.get('tripId');
    if (filter) filters.push(filter);
    return route.fulfill({ json: { schemaVersion: 'LINEHAUL_INCIDENT_INBOX_1', siteId: site, items: [], total: 0, nextAfter: null } });
  });
  await page.getByRole('button', { name: 'Lịch sử báo cáo', exact: true }).click();
  const input = page.getByLabel('ID chuyến', { exact: true });
  await expect(input).toBeEnabled();
  const tripId = report().tripId;
  await input.fill(tripId + '1');
  await input.press('Enter');
  await expect(input).toHaveValue(tripId + '1');
  await expect(page.getByRole('alert')).toContainText('ID chuyến chưa hợp lệ');
  await expect(input).toHaveAttribute('aria-invalid', 'true');
  expect(filters).toEqual([]);
  await page.route(url => url.pathname.endsWith('/linehaul-incidents') && url.searchParams.has('tripId'),
    route => route.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' } }), { times: 1 });
  await input.fill(tripId);
  await input.press('Enter');
  await expect(page.getByRole('alert')).toContainText('Nguồn báo cáo chưa khả dụng');
  const reload = page.getByRole('button', { name: 'Tải lại', exact: true });
  await reload.click();
  await expect.poll(() => filters).toEqual([tripId]);
  await expect(page.getByRole('alert')).toHaveCount(0);
  await page.route(url => url.pathname.endsWith('/linehaul-incidents'),
    route => route.fulfill({ status: 403, json: { code: 'AUTHORITY_REQUIRED' } }), { times: 1 });
  await reload.click();
  await expect(page.getByRole('alert')).toContainText('không có quyền');
  await expect(input).toHaveValue('');
  const directory = page.getByRole('combobox', { name: 'Địa điểm', exact: true });
  await expect(directory).toHaveValue('');
  await expect(directory).toBeDisabled();
  await page.route(url => url.pathname === '/api/v1/ops/sites',
    route => route.fulfill({ status: 503, json: { code: 'TRANSFER_UNAVAILABLE' } }), { times: 1 });
  await reload.click();
  await expect(page.getByRole('alert')).toContainText('Nguồn báo cáo chưa khả dụng');
  await reload.click();
  await expect(page.getByRole('table', { name: 'Báo cáo do tài xế gửi' })).toBeVisible();
  await expect(directory).toHaveValue('INCIDENT-ORIGIN');
  expect(filters).toEqual([tripId]);
  expect(state.writes).toEqual([]);
});

test('Ops can open an incident one microsecond after the acknowledgment deadline', async ({ page }) => {
  const state = await fixture(page, true);
  await expect(page.getByRole('cell').filter({ hasText: 'Quá hạn' })).toHaveCount(1);
  await open(page);
  await expect(page.locator('section[aria-labelledby="handling-case-detail"] dd').filter({ hasText: 'Quá hạn' })).toHaveCount(1);
  expect(state.writes).toEqual([]);
});

test('the handling site remains a stable tab stop from its first enabled state', async ({ page }) => {
  // Observe only the first directory → queue transition. Enabling the select for a
  // single render can divert Tab or drop focus before the first queue arrives.
  await page.addInitScript(() => {
    const observer = new MutationObserver(records => {
      for (const record of records) {
        const field = record.target;
        if (field instanceof HTMLSelectElement && field.closest('.li-handling') && record.oldValue === null) {
          field.dataset.relocked = 'true';
        }
      }
    });
    observer.observe(document, { subtree: true, attributes: true, attributeFilter: ['disabled'], attributeOldValue: true });
  });
  const state = await fixture(page);
  const mode = page.getByRole('button', { name: 'Xử lý báo cáo', exact: true });
  const siteField = page.getByRole('combobox', { name: /^Địa điểm xử lý/ });
  await mode.focus();
  await page.keyboard.press('Tab');
  await expect(siteField).toBeFocused();
  expect(await siteField.getAttribute('data-relocked')).toBeNull();
  expect(state.writes).toEqual([]);
});

test('dashboard queue links respect current site scope and never open a case or issue a command', async ({ page }) => {
  const state = await fixture(page);
  const reads: string[] = [];
  page.on('request', request => {
    if (request.url().includes('/linehaul-incident-cases?')) reads.push(request.url());
  });
  await page.goto('/ops/linehaul-incidents?site=INCIDENT-OTHER&view=queue');
  const selector = page.getByLabel('Địa điểm xử lý');
  await expect(selector).toHaveValue('INCIDENT-OTHER');
  await expect(page.getByText('Chưa có hồ sơ trong hàng đợi đã kiểm tra.')).toBeVisible();
  expect(reads.length).toBeGreaterThan(0);
  expect(reads.every(path => path.includes('/' + otherSite + '/'))).toBe(true);
  reads.length = 0;
  await page.goto('/ops/linehaul-incidents?site=OUTSIDE&view=queue');
  await expect(selector).toBeEnabled();
  await expect(selector).toHaveValue('');
  expect(reads).toEqual([]);
  await selector.selectOption('INCIDENT-ORIGIN');
  await expect(page.getByRole('button', { name: 'Mở hồ sơ' })).toBeEnabled();
  expect(state.detailReads).toBe(0);
  expect(state.writes).toEqual([]);
});
