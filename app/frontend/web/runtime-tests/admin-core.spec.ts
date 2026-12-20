import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY;
if (!directory) throw new Error('OWNED_ADMIN_CORE_CONTEXT_REQUIRED');
test('Customer submission through independent review activates real Organization and reconciles Dashboard Work and Audit', async ({ browser, page }, testInfo) => {
  page.setDefaultTimeout(15000);
  const mark = (stage: string) => writeFile(resolve(directory!, 'safe-core-stage.json'), JSON.stringify({ stage }));
  type ReviewStep = 'REVIEW_LOGIN' | 'REVIEW_OPEN' | 'REVIEW_BEGIN' | 'REVIEW_DISCLOSE' | 'REVIEW_CHECKLIST' | 'REVIEW_COMPLETE' | 'REVIEW_REPLAY' | 'REVIEW_LOGOUT' | 'REVIEW_DONE' | 'APPROVAL_OPEN' | 'APPROVAL_STEPUP' | 'APPROVAL_COMMAND' | 'APPROVAL_DONE';
  type ReviewAssertion = 'NONE' | 'REVIEW_COMPLETE_HTTP' | 'REVIEW_HELD_HTTP' | 'REVIEW_REPLAY_HTTP' | 'APPROVAL_STEPUP_HTTP' | 'APPROVAL_HTTP';
  const correlation = process.env.BIA_DIAGNOSTIC_REF;
  const reviewDiagnostic = { schema: 1, correlation: correlation && /^diag_[a-f0-9]{32}$/.test(correlation) ? correlation : 'diag_' + randomUUID().replaceAll('-', ''), step: 'REVIEW_LOGIN' as ReviewStep,
    assertion: 'NONE' as ReviewAssertion, expected: null as number | null, actual: null as number | null,
    cleanup: 'NOT_STARTED', events: [] as { step: ReviewStep; operation: string; status: number; code: string; state: string; version: number | null }[] };
  let reviewStarted = false, diagnosticWrites = Promise.resolve();
  const pendingDiagnostics = new Set<Promise<void>>();
  const persistDiagnostic = () => {
    const snapshot = JSON.stringify(reviewDiagnostic);
    diagnosticWrites = diagnosticWrites.then(() => writeFile(resolve(directory!, 'safe-core-review.json'), snapshot)).catch(() => undefined);
  };
  const reviewStep = (step: ReviewStep) => { reviewStarted = true;reviewDiagnostic.step = step;persistDiagnostic(); };
  const reviewAssertion = (assertion: ReviewAssertion, expected: number, actual: number) => {
    reviewDiagnostic.assertion = assertion;reviewDiagnostic.expected = expected;reviewDiagnostic.actual = actual;persistDiagnostic();
  };
  await mark('CUSTOMER_LOGIN');
  const fixture = JSON.parse(await readFile(resolve(directory!, 'fixture-login.json'), 'utf8')) as { password: string; customerEmail: string; reviewer: string; decider: string; reviewerId: string; inboxOrigin: string; inboxNonce: string; businessIntake?: boolean };
  if (fixture.businessIntake) test.setTimeout(180000);
  const login = async (target: Page, username: string) => { await target.goto('/admin/login');await target.getByLabel('Tên đăng nhập', { exact: true }).fill(username);await target.getByLabel('Mật khẩu', { exact: true }).fill(fixture.password);await target.getByRole('button', { name: 'Đăng nhập', exact: true }).click();await expect(target.getByRole('heading', { name: 'Tổng quan điều hành', exact: true })).toBeVisible();await target.waitForLoadState('networkidle'); };
  const navigateAdmin = async (target: Page, path: '/admin' | '/admin/account' | '/admin/audit' | '/admin/merchants/applications') => {
    const link = target.getByRole('navigation', { name: 'Menu phân hệ', exact: true }).locator('a[href="' + path + '"]');
    await expect(link).toBeAttached();
    const group = link.locator('xpath=ancestor::details[1]');
    if (await group.getAttribute('open') === null) await group.locator('summary').click();
    await link.click();
    await target.waitForLoadState('networkidle');
  };
  const openApplication = async (target: Page) => {
    await navigateAdmin(target, '/admin/merchants/applications');
    await target.getByLabel('Application ID', { exact: true }).fill(application);
    await target.getByRole('button', { name: 'Mở theo mã hồ sơ', exact: true }).click();
  };
  const openWorkApplication = async (target: Page, kind: 'MERCHANT_REVIEW' | 'MERCHANT_DECISION', action: 'BEGIN' | 'APPROVE') => {
    // Await this navigation's authoritative queue, rather than treating generic
    // network-idle or an unrelated link as proof that the work item is ready.
    const response = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === '/api/v1/admin/work-items');
    await navigateAdmin(target, '/admin/account');
    const queue = await response;
    expect(queue.status()).toBe(200);
    const body = await queue.json() as { items: { applicationId: string; kind: string; allowedActions: string[] }[] };
    const item = body.items.find(row => row.applicationId === application);
    expect(item?.kind).toBe(kind);
    expect(item?.allowedActions).toContain(action);
    const row = target.getByRole('region', { name: 'Hộp công việc Merchant', exact: true }).locator('tbody tr').filter({ has: target.getByText(application, { exact: true }) });
    const detail = target.waitForResponse(r => r.request().method() === 'GET' && new URL(r.url()).pathname === '/api/v1/admin/merchant-applications/' + application);
    await row.getByRole('link', { name: 'Mở hồ sơ', exact: true }).click();
    expect((await detail).status()).toBe(200);
  };
  await page.goto('/login');await page.getByLabel('Email đã xác minh').fill(fixture.customerEmail);await page.getByLabel('Mật khẩu', { exact: true }).fill(fixture.password);await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();await expect(page).toHaveURL(new RegExp('/personal$'));
  await mark('APPLICATION_DRAFT');
  await page.goto('/personal/applications');await page.getByRole('button', { name: 'Tạo bản nháp Merchant', exact: true }).click();await expect(page).toHaveURL(new RegExp('/personal/applications/[a-f0-9-]{36}$'));const application = new URL(page.url()).pathname.split('/').at(-1)!;
  await page.locator('#application-entity').selectOption('COMPANY');
  for (const [key, value] of Object.entries({ registeredName: 'Synthetic Browser Merchant', jurisdiction: 'SYNTHETIC-J1', legalIdentifier: 'SYNTHETIC-CORE-1', representativeName: 'Synthetic Representative', representativeEmail: 'business-contact@example.invalid', representativeRelationship: 'Authorized representative' })) await page.locator('#application-' + key).fill(value);
  for (const prefix of ['registered', 'operating']) { await page.getByRole('checkbox', { name: prefix === 'registered' ? 'Bổ sung địa chỉ đăng ký' : 'Bổ sung địa chỉ hoạt động', exact: true }).check();for (const [key, value] of Object.entries({ country: 'VN', administrativeArea: 'Synthetic area', locality: 'Synthetic locality', addressLine: 'Synthetic test-only address' })) await page.locator('#' + prefix + '-' + key).fill(value); }
  const saved = page.waitForResponse(r => r.request().method() === 'PUT' && new URL(r.url()).pathname.endsWith('/' + application));await page.getByRole('button', { name: 'Lưu bản nháp', exact: true }).click();expect((await saved).status()).toBe(200);
  await page.getByRole('button', { name: 'Gửi email xác minh liên hệ', exact: true }).click();
  await mark('CONTACT_VERIFICATION');
  let contact = '';await expect.poll(async () => { const r = await page.request.get(fixture.inboxOrigin + '/contact', { headers: { 'X-Test-Nonce': fixture.inboxNonce } });if (r.status() !== 200) return false;contact = (await r.json() as { link: string }).link;return !!contact; }).toBe(true);
  await page.goto(contact);await page.getByRole('button', { name: 'Xác nhận email liên hệ', exact: true }).click();await expect(page).toHaveURL(new RegExp('/personal/applications/' + application + '$'));contact = '';
  await mark('EVIDENCE');
  for (const purpose of ['REGISTRATION', 'REPRESENTATIVE_AUTHORIZATION']) {
    await page.locator('#application-evidence-purpose').selectOption(purpose);await page.locator('#application-evidence-file').setInputFiles({ name: 'synthetic-evidence.png', mimeType: 'image/png', buffer: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAFklEQVR4nGP4X8Xwv4qBgVs3mls3GgAkXgQZvgJAbwAAAABJRU5ErkJggg==', 'base64') });
    const uploaded = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/evidence'));await page.getByRole('button', { name: 'Tải lên & lưu tài liệu', exact: true }).click();expect((await uploaded).status()).toBe(201);await page.waitForLoadState('networkidle');
  }
  await mark('SUBMISSION');
  await page.locator('#application-display-name').fill('Synthetic Core Merchant');await page.getByRole('checkbox', { name: 'Synthetic accuracy statement', exact: true }).check();await page.getByRole('checkbox', { name: 'Synthetic representation statement', exact: true }).check();const submitted = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/submit'));await page.getByRole('button', { name: 'Nộp hồ sơ xét duyệt', exact: true }).click();expect((await submitted).status()).toBe(200);await page.waitForLoadState('networkidle');
  const decisionContext = await browser.newContext({ baseURL: new URL(page.url()).origin }), reviewerContext = await browser.newContext({ baseURL: new URL(page.url()).origin });
  decisionContext.setDefaultTimeout(15000);reviewerContext.setDefaultTimeout(15000);
  // Diagnostic observation only: no extra requests, retries or altered outcomes.
  for (const context of [decisionContext, reviewerContext]) context.on('response', response => {
    if (!reviewStarted) return;
    const step = reviewDiagnostic.step, path = new URL(response.url()).pathname;
    const base = '/api/v1/admin/merchant-applications/' + application;
    const operation = path === base ? 'DETAIL' : path === base + '/revisions' ? 'REVISIONS'
      : path === base + '/review-data' ? 'DISCLOSE' : path === base + '/review' ? step === 'REVIEW_BEGIN' ? 'BEGIN' : 'REVIEW'
        : path === base + '/approval' ? 'APPROVAL' : path === '/api/v1/admin/governance-reauthentications' ? 'STEPUP'
          : path === '/api/v1/admin/merchant-governance/context' ? 'CONTEXT' : null;
    if (!operation) return;
    const event = { step, operation, status: response.status(), code: 'NONE', state: 'UNKNOWN', version: null as number | null };
    const pending = response.json().then((body: unknown) => {
      if (!body || typeof body !== 'object' || Array.isArray(body)) { event.code = 'OTHER';return; }
      const value = body as Record<string, unknown>;
      if ('code' in value) event.code = typeof value.code === 'string' && ['SERVICE_UNAVAILABLE', 'ACCESS_DENIED', 'STATE_CONFLICT', 'PRECONDITION_STALE', 'SESSION_INVALID', 'RESPONSE_INVALID', 'RESOURCE_NOT_FOUND'].includes(value.code) ? value.code : 'OTHER';
      const candidate = 'application' in value ? value.application : value;
      if (response.ok() && candidate && typeof candidate === 'object' && !Array.isArray(candidate)) {
        const item = candidate as Record<string, unknown>;
        if (item.id === application && typeof item.state === 'string' && ['SUBMITTED', 'UNDER_REVIEW', 'NEEDS_INFORMATION', 'APPROVED', 'REJECTED', 'WITHDRAWN'].includes(item.state)
          && Number.isSafeInteger(item.version) && Number(item.version) > 0 && Number(item.version) <= 1000000) { event.state = item.state;event.version = Number(item.version); }
      }
    }).catch(() => { event.code = 'OTHER'; }).then(() => {
      reviewDiagnostic.events.push(event);reviewDiagnostic.events = reviewDiagnostic.events.slice(-16);persistDiagnostic();
    });
    pendingDiagnostics.add(pending);void pending.finally(() => pendingDiagnostics.delete(pending));
  });
  const httpFacts: { path: string; status: number; keys?: string[]; items?: number; code?: string }[] = [];
  for (const ctx of [decisionContext, reviewerContext]) ctx.on('response', response => {
    const path = new URL(response.url()).pathname;if (!path.startsWith('/api/v1/admin/')) return;
    const entry: typeof httpFacts[number] = { path: path.replace(/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}/g, ':id'), status: response.status() };httpFacts.push(entry);
    void response.json().then((v: unknown) => { if (!v || typeof v !== 'object' || Array.isArray(v)) return;entry.keys = Object.keys(v);if ('items' in v && Array.isArray(v.items)) entry.items = v.items.length;if ('code' in v && typeof v.code === 'string' && /^[A-Z_]{3,80}$/.test(v.code)) entry.code = v.code; }).catch(() => undefined);
  });
  try {
    await mark('ASSIGNMENT');
    const decider = await decisionContext.newPage(), reviewer = await reviewerContext.newPage();await login(decider, fixture.decider);
    // Use the real SPA menu/form instead of tearing down a live Admin session
    // with hard navigations between admitted reads. No request is intercepted.
    const candidates = decider.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/merchant-governance/reviewer-candidates');
    await openApplication(decider);
    const candidateResponse = await candidates;expect(candidateResponse.status()).toBe(200);
    const candidatePage = await candidateResponse.json() as { items: { accountId: string }[] };
    expect(candidatePage.items.some(item => item.accountId === fixture.reviewerId)).toBe(true);
    // Assignment controls remain canonical; selectors bind their existing label, not a test-only authority.
    const select = decider.getByRole('combobox').filter({ has: decider.locator('option[value="' + fixture.reviewerId + '"]') });await select.selectOption(fixture.reviewerId);await decider.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic full-stack assignment');const assignment = decider.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/review-assignment'));await decider.getByRole('button', { name: 'Phân công', exact: true }).click();expect((await assignment).status()).toBe(200);await decider.waitForLoadState('networkidle');
    // Stage independent actors sequentially: a live background session check
    // also takes canonical population admission. Concurrency/503 is tested
    // explicitly below, not by an unrelated 60-second browser timer.
    await decider.getByRole('button', { name: 'Đăng xuất', exact: true }).click();await expect(decider).toHaveURL(/\/admin\/login$/);await decider.goto('about:blank');
    await mark('REVIEW');
    reviewStep('REVIEW_LOGIN');await login(reviewer, fixture.reviewer);
    reviewStep('REVIEW_OPEN');if (fixture.businessIntake) await openApplication(reviewer);else await openWorkApplication(reviewer, 'MERCHANT_REVIEW', 'BEGIN');
    reviewStep('REVIEW_BEGIN');await reviewer.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic full-stack review');await reviewer.getByRole('button', { name: 'Bắt đầu thẩm định', exact: true }).click();
    reviewStep('REVIEW_DISCLOSE');await reviewer.getByRole('button', { name: 'Mở dữ liệu thẩm định', exact: true }).click();
    reviewStep('REVIEW_CHECKLIST');
    for (const name of ['Hồ sơ đăng ký hợp lệ', 'Thẩm quyền đại diện hợp lệ', 'Liên hệ đã xác minh', 'Đã đối chiếu trùng lặp', 'Không có xung đột đã biết']) await reviewer.getByRole('checkbox', { name, exact: true }).check();await reviewer.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic complete checklist');await Promise.all([reviewer.waitForLoadState('networkidle'), decider.waitForLoadState('networkidle'), page.waitForLoadState('networkidle')]);
    if (fixture.businessIntake) {
      reviewStep('REVIEW_COMPLETE');
      const review = reviewer.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/review'));
      await reviewer.getByRole('button', { name: 'Hoàn tất thẩm định', exact: true }).click();const reviewed = await review;reviewAssertion('REVIEW_COMPLETE_HTTP', 200, reviewed.status());expect(reviewed.status()).toBe(200);await reviewer.waitForLoadState('networkidle');
    } else {
    reviewStep('REVIEW_COMPLETE');
    const hold = await page.request.post(fixture.inboxOrigin + '/admission-hold?hold', { headers: { 'X-Test-Nonce': fixture.inboxNonce } });expect(hold.status()).toBe(204);
    const ready = reviewer.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/review'));await reviewer.getByRole('button', { name: 'Hoàn tất thẩm định', exact: true }).click();const rejected = await ready;reviewAssertion('REVIEW_HELD_HTTP', 503, rejected.status());expect(rejected.status()).toBe(503);const original = rejected.request();
    const release = await page.request.post(fixture.inboxOrigin + '/admission-hold?release', { headers: { 'X-Test-Nonce': fixture.inboxNonce } });expect(release.status()).toBe(204);
    await expect(reviewer.getByRole('button', { name: 'Th\u1eed l\u1ea1i \u0111\u00fang y\u00eau c\u1ea7u', exact: true })).toBeVisible();
    const retry = reviewer.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/review'));
    reviewStep('REVIEW_REPLAY');await reviewer.getByRole('button', { name: 'Th\u1eed l\u1ea1i \u0111\u00fang y\u00eau c\u1ea7u', exact: true }).click();const committed = await retry;reviewAssertion('REVIEW_REPLAY_HTTP', 200, committed.status());expect(committed.status()).toBe(200);
    expect(committed.request().headers()['idempotency-key']).toBe(original.headers()['idempotency-key']);expect(committed.request().headers()['if-match']).toBe(original.headers()['if-match']);expect(committed.request().postData()).toBe(original.postData());await reviewer.waitForLoadState('networkidle');
    }
    reviewStep('REVIEW_LOGOUT');
    if (!fixture.businessIntake) expect(await reviewer.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
    await reviewer.getByRole('button', { name: 'Đăng xuất', exact: true }).click();await expect(reviewer).toHaveURL(/\/admin\/login$/);await reviewer.goto('about:blank');await login(decider, fixture.decider);
    reviewStep('REVIEW_DONE');
    await mark('APPROVAL');
    reviewStep('APPROVAL_OPEN');
    if (fixture.businessIntake) await openApplication(decider);
    else await openWorkApplication(decider, 'MERCHANT_DECISION', 'APPROVE');
    await expect(decider.getByLabel('Quyết định', { exact: true })).toBeEnabled();
    await decider.getByLabel('Quyết định', { exact: true }).selectOption('APPROVE');
    await decider.getByLabel('Lý do phê duyệt', { exact: true }).fill('Synthetic independent approval');
    await decider.getByLabel('Mật khẩu xác thực lại', { exact: true }).fill(fixture.password);
    const stepup = decider.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/v1/admin/governance-reauthentications');
    const approved = decider.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/approval'));
    reviewStep('APPROVAL_STEPUP');await decider.getByRole('button', { name: 'Xác thực & phê duyệt hồ sơ', exact: true }).click();
    const steppedUp = await stepup;reviewAssertion('APPROVAL_STEPUP_HTTP', 200, steppedUp.status());expect(steppedUp.status()).toBe(200);
    reviewStep('APPROVAL_COMMAND');const approval = await approved;reviewAssertion('APPROVAL_HTTP', 200, approval.status());expect(approval.status()).toBe(200);
    await decider.waitForLoadState('networkidle');
    reviewStep('APPROVAL_DONE');
    await mark('DASHBOARD');
    // The existing Admin acceptance keeps all its assertions. BIA reuses only
    // the canonical approval journey; it does not rerun unrelated Portal UX.
    if (!fixture.businessIntake) {
    await navigateAdmin(decider, '/admin');
    await decider.getByRole('tab', { name: 'Merchant Queue', exact: true }).click();
    const dashboard = decider.getByRole('region', { name: 'Dashboard v2' });
    await expect(dashboard).toBeVisible();
    const merchantPanel = dashboard.getByRole('tabpanel', { name: 'Merchant Queue', exact: true });
    const applications = merchantPanel.getByRole('table').filter({
      has: decider.getByRole('columnheader', { name: 'Hồ sơ', exact: true }),
    }).locator('tbody');
    const approvedMetric = merchantPanel.locator('.ap-v2-kpi').filter({ hasText: 'Đã duyệt' });
    await expect(approvedMetric.locator('strong')).toHaveText('1');
    await expect(applications).toContainText(application);
    const closeQueue = merchantPanel.getByRole('button', { name: 'Đóng danh sách', exact: true });
    await closeQueue.click();
    await expect(closeQueue).toHaveCount(0);
    await expect(applications).toHaveCount(0);
    await approvedMetric.click();
    await expect(applications.getByRole('row')).toHaveCount(1);
    await expect(applications).toContainText(application);
    await expect(applications).not.toContainText('business-contact@example.invalid');
    const fromDate = merchantPanel.getByLabel('Từ ngày', { exact: true });
    const toDate = merchantPanel.getByLabel('Đến ngày', { exact: true });
    const originalFrom = await fromDate.inputValue();
    const originalTo = await toDate.inputValue();
    const appliedUrl = decider.url();
    await fromDate.fill(originalTo);
    await toDate.fill(originalFrom);
    await merchantPanel.getByRole('button', { name: 'Áp dụng', exact: true }).click();
    await expect(merchantPanel.getByRole('alert')).toContainText('Ngày kết thúc');
    await expect(toDate).toHaveAttribute('aria-invalid', 'true');
    expect(decider.url()).toBe(appliedUrl);
    await expect(applications).toContainText(application);
    await fromDate.fill(`${Number(originalFrom.slice(0, 4)) - 2}-01-01`);
    await expect(merchantPanel.getByRole('alert')).toContainText('366 ngày');
    await fromDate.fill(originalFrom);
    await toDate.fill(originalTo);
    await expect(merchantPanel.getByRole('alert')).toHaveCount(0);
    await closeQueue.click();
    await expect(approvedMetric).toBeFocused();
    await expect(closeQueue).toHaveCount(0);
    await expect(applications).toHaveCount(0);
    await decider.goBack();
    await expect(applications).toContainText(application);
    await decider.goForward();
    await expect(closeQueue).toHaveCount(0);
    await approvedMetric.click();
    await expect(applications).toContainText(application);

    const duration = merchantPanel.locator('.ap-v2-kpi').filter({ hasText: 'Thời gian xử lý trung bình' });
    await expect(duration).toBeEnabled();
    await expect(duration.locator('small')).toContainText('1 hồ sơ có quyết định');
    const durationRead = decider.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/dashboard/merchant-applications'
      && new URL(r.url()).searchParams.get('metric') === 'APPLICATION_PROCESSING_AVG_MS');
    await duration.click();
    const reviewDuration = await durationRead;
    expect(reviewDuration.status()).toBe(200);
    const period = new URL(reviewDuration.url()).searchParams;
    expect(period.get('from')).toBe(originalFrom);
    expect(period.get('to')).toBe(originalTo);
    const details = await reviewDuration.json();
    expect(details.snapshotId === period.get('snapshotId')).toBe(true);
    expect(details.items).toHaveLength(1);
    expect(details.items[0].id === application).toBe(true);
    expect(details.items[0].state).toBe('APPROVED');
    expect(details.hasNext).toBe(false);
    expect(details.metricMetadata).toHaveLength(1);
    expect(details.metricMetadata[0]).toMatchObject({ metricKey: 'APPLICATION_PROCESSING_AVG_MS', denominator: '1', sampleCount: '1' });
    await expect(applications.getByRole('row')).toHaveCount(1);
    await expect(applications).toContainText(application);
    await navigateAdmin(decider, '/admin/account');await expect(decider.getByText('Không có công việc có thể thực hiện trong phạm vi hiện tại.', { exact: true })).toBeVisible();
    await mark('AUDIT_AND_NOTICES');
    const auditRead = decider.waitForResponse(response => response.request().method() === 'GET' && new URL(response.url()).pathname === '/api/v1/admin/audit');
    await navigateAdmin(decider, '/admin/audit');
    const auditResponse = await auditRead;
    expect(auditResponse.status()).toBe(200);
    const { items } = await auditResponse.json() as { items: { id: string; occurredAt: string; targetId: string; operation: string; actorId: string }[] };
    const event = items.find(item => item.targetId === application && item.operation === 'APPROVE');
    if (!event) throw new Error('Expected approved application in scoped audit');
    await expect(decider.locator('tbody')).toContainText('APPROVE');
    const auditRow = decider.getByRole('region', { name: 'Sự kiện kiểm toán Merchant' }).getByRole('row').filter({ hasText: 'APPROVE' }).filter({ hasText: application });
    const actorSummary = auditRow.getByText('Mã người thực hiện', { exact: true });
    await actorSummary.focus();
    await actorSummary.press('Enter');
    await expect(actorSummary).toBeFocused();
    await expect(actorSummary).toHaveCSS('outline-style', 'solid');
    await expect(actorSummary).toHaveCSS('outline-color', 'rgb(11, 45, 91)');
    await expect(auditRow.getByText(event.actorId, { exact: true })).toBeVisible();
    await expect(decider.locator('tbody')).not.toContainText('business-contact@example.invalid');
    const day = new Date(Date.parse(event.occurredAt) + 7 * 3600000).toISOString().slice(0, 10);
    const previous = new Date(Date.parse(day) - 86400000).toISOString().slice(0, 10);
    for (const date of [previous, day]) {
      await decider.getByLabel('Từ ngày', { exact: true }).fill(date);
      await decider.getByLabel('Đến ngày', { exact: true }).fill(date);
      const response = decider.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/audit');
      await decider.getByRole('button', { name: 'Áp dụng', exact: true }).click();
      const filtered = await response;
      expect(filtered.status()).toBe(200);
      const params = new URL(filtered.url()).searchParams;
      const start = Date.parse(date + 'T00:00:00+07:00');
      expect(params.get('from')).toBe(new Date(start).toISOString());
      expect(params.get('to')).toBe(new Date(start + 86400000).toISOString());
      expect(params.get('page')).toBe('0');
      const result = await filtered.json() as { items: { id: string }[] };
      expect(result.items.some(item => item.id === event.id)).toBe(date === day);
      await expect(decider.getByRole('region', {name:'Sự kiện kiểm toán Merchant'})).toBeVisible();
      await expect(auditRow).toHaveCount(date === day ? 1 : 0);
    }
    await expect.poll(async () => { const r = await page.request.get(fixture.inboxOrigin + '/contact', { headers: { 'X-Test-Nonce': fixture.inboxNonce } });return r.status() === 200 ? (await r.json() as { count: number }).count : 0; }).toBe(2);
    await decider.setViewportSize({ width: 390, height: 844 });expect(await decider.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);await decider.screenshot({ path: resolve(directory!, 'admin-core-real-mobile.png'), fullPage: true, animations: 'disabled' });
    const sourceLink = auditRow.getByRole('link', { name: 'Mở nguồn sự kiện ' + event.id, exact: true });
    const sourcePath = '/admin/merchants/applications?applicationId=' + application;
    await expect(sourceLink).toHaveAttribute('href', sourcePath);
    const sourceRead = (suffix: string) => decider.waitForResponse(r => r.request().method() === 'GET'
      && new URL(r.url()).pathname === '/api/v1/admin/merchant-applications/' + application + suffix);
    const [sourceDetail, revisions] = await Promise.all([sourceRead(''), sourceRead('/revisions'), sourceLink.click()]);
    expect(sourceDetail.status()).toBe(200);
    expect(revisions.status()).toBe(200);
    const sourceRecord = await sourceDetail.json();
    expect(sourceRecord.id === application && sourceRecord.state === 'APPROVED' && sourceRecord.activation.decisionEventId === event.id).toBe(true);
    expect(decider.url().endsWith(sourcePath)).toBe(true);
    }
    expect(await decider.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);await decider.getByRole('button', { name: 'Đăng xuất', exact: true }).click();await expect(decider).toHaveURL(new RegExp('/admin/login$'));
    await page.reload();await page.goto('/personal/applications/' + application);await expect(page.getByText('Hồ sơ đã được ghi nhận. Thông tin đã nộp được lưu theo từng lần xét duyệt.', { exact: true })).toBeVisible();
    if (fixture.businessIntake) {
      await mark('EXPLICIT_SHIPPING_SETUP');
      const setup = await page.request.post(fixture.inboxOrigin + '/shipping-setup?' + application, { headers: { 'X-Test-Nonce': fixture.inboxNonce } });expect(setup.status()).toBe(200);
      const { organizationId } = await setup.json() as { organizationId: string };
      await page.goto('/merchant/' + organizationId + '/create');
      await expect(page.locator('#sender-name')).toBeVisible();
      for (const prefix of ['sender', 'recipient']) for (const [field, value] of Object.entries({ name: 'Synthetic ' + prefix, phone: '0901234567', administrativeArea: 'Synthetic area', locality: 'Synthetic locality', addressLine: 'Synthetic test-only address' })) await page.locator('#' + prefix + '-' + field).fill(value);
      await page.getByRole('button', { name: '+ Thêm kiện (tối đa 5)', exact: true }).click();
      for (let i = 0; i < 2; i++) { await page.locator('#parcel-description-' + i).fill('Synthetic Business parcel ' + (i + 1));for (const [key, value] of Object.entries({ quantity: '1', weightGrams: '500', declaredValueVnd: '0', lengthMm: '10', widthMm: '10', heightMm: '10' })) await page.locator('#' + key + i).fill(value); }
      await page.getByRole('button', { name: 'Xem lại thông tin', exact: true }).click();await expect(page.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp', exact: true })).toBeVisible();
      await page.locator('#pilot-origin').selectOption('SIM-A1');await page.locator('#pilot-destination').selectOption('SIM-A2');await page.getByRole('checkbox', { name: /Tôi xác nhận chỉ khai hàng thông thường/ }).check();
      await mark('BUSINESS_QUOTE_BOOKING');await page.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click();await expect(page.locator('.pb-total')).toContainText('50.000');
      await page.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click();await expect(page.getByRole('heading', { name: 'Chi tiết vận đơn doanh nghiệp', exact: true })).toBeVisible();await expect(page.locator('.pb-unpaid')).toHaveText('UNPAID');
      const shipment = new URL(page.url()).pathname.split('/').at(-1)!;await page.getByRole('tab', { name: 'Kiện hàng', exact: true }).click();const parcelCodes = page.getByRole('tabpanel').locator('code.om-parcel-code');await expect(parcelCodes).toHaveCount(2);const codes = await parcelCodes.allTextContents();expect(codes).toHaveLength(2);
      await page.getByRole('tab', { name: 'Chứng từ', exact: true }).click();const download = page.waitForEvent('download');await page.getByRole('button', { name: 'Tải nhãn tất cả kiện', exact: true }).click();await (await download).saveAs(resolve(directory!, 'bia-labels.pdf'));
      const opsContext = await browser.newContext({ baseURL: new URL(page.url()).origin });
      try {
        const ops = await opsContext.newPage();ops.setDefaultTimeout(15000);let invitation = '';
        await expect.poll(async () => { const r = await page.request.get(fixture.inboxOrigin + '/ops-invitation', { headers: { 'X-Test-Nonce': fixture.inboxNonce } });if (r.status() !== 200) return false;invitation = (await r.json() as { link: string }).link;return !!invitation; }).toBe(true);
        await mark('GENUINE_OPS_VERIFICATION');await ops.goto(invitation);invitation = '';await ops.getByLabel('Mật khẩu mới', { exact: true }).fill(fixture.password);await ops.getByLabel('Nhập lại mật khẩu', { exact: true }).fill(fixture.password);await ops.getByRole('button', { name: 'Kích hoạt tài khoản', exact: true }).click();await expect(ops).toHaveURL(/\/ops\/login$/);
        expect((await page.request.post(fixture.inboxOrigin + '/ops-authority', { headers: { 'X-Test-Nonce': fixture.inboxNonce } })).status()).toBe(204);
        await ops.getByLabel('Email nhân viên').fill('bia-operations@example.invalid');await ops.getByLabel('Mật khẩu', { exact: true }).fill(fixture.password);await ops.getByRole('button', { name: 'Đăng nhập', exact: true }).click();await expect(ops.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();
        await mark('BUSINESS_SCAN_ACCEPTANCE');
        for (let i = 0; i < codes.length; i++) { await ops.locator('#intake-barcode').fill(codes[i]);await ops.getByRole('button', { name: 'Scan & đối chiếu kiện', exact: true }).click();await expect(ops.locator('.so-intake')).toContainText((i + 1) + '/2 kiện đã scan');if (i === 0) await expect(ops.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled(); }
        await ops.getByRole('checkbox', { name: /Tôi đã đối chiếu đủ kiện/ }).check();await ops.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();await expect(ops.locator('.so-intake .so-heading')).toContainText('Đã tiếp nhận tại Station');await expect(ops.locator('.so-intake')).toContainText('UNPAID');
        await ops.screenshot({ path: resolve(directory!, 'bia-operations-desktop.png'), fullPage: true });await ops.setViewportSize({ width: 390, height: 844 });expect(await ops.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);await ops.screenshot({ path: resolve(directory!, 'bia-operations-mobile.png'), fullPage: true });
        // Observe the return to Business separately from the completed Station scan.
        // Retain only closed step names, elapsed times and HTTP status codes.
        const businessOrigin = new URL(page.url()).origin;
        const started = performance.now();
        const requests: { source: string; ms: number; status: number }[] = [];
        const prefix = '/api/v1/merchant-organizations/' + organizationId + '/';
        const record = (response: import('@playwright/test').Response) => {
          if (requests.length >= 24 || response.request().method() !== 'GET') return;
          const url = new URL(response.url());
          if (url.origin !== businessOrigin) return;
          const source = url.pathname === prefix + 'shipments/' + shipment ? 'SHIPMENT'
            : url.pathname.startsWith(prefix + 'shipment-preparations/') ? 'PREPARATION'
            : url.pathname === prefix + 'shipments' && url.searchParams.get('view') === 'management' ? 'MANAGEMENT'
            : url.pathname === '/api/v1/customer-auth/me' ? 'SESSION' : undefined;
          if (source) requests.push({ source, ms: Math.round(performance.now() - started), status: response.status() });
        };
        let step = 'NAVIGATE';
        page.on('response', record);
        try {
          await page.goto('/merchant/' + organizationId + '/shipments/' + shipment);
          step = 'UNPAID';
          await expect(page.locator('.pb-unpaid')).toHaveText('UNPAID');
          step = 'OPEN_TRACKING';
          const [projection] = await Promise.all([
            page.waitForResponse(response => {
              const url = new URL(response.url());
              return response.request().method() === 'GET' && url.origin === businessOrigin
                && url.pathname === prefix + 'shipments/' + shipment + '/tracking';
            }),
            page.getByRole('tab', { name: 'Hành trình', exact: true }).click(),
          ]);
          step = 'STATION_EVENT';
          // This host stops at Intake. Wait for both unavailable feeds before
          // asserting the Station event so a transient first paint cannot pass.
          expect(projection.status()).toBe(503);
          expect((await projection.json()).code).toBe('TRACKING_SOURCE_UNAVAILABLE');
          const panel = page.getByRole('tabpanel');
          await expect(panel.getByRole('alert').filter({ hasText: 'Chưa tải được nguồn hành trình' })).toBeVisible();
          await expect(panel.getByRole('alert').filter({ hasText: 'Chưa đọc được nguồn xác nhận giao hàng' })).toBeVisible();
          await expect(page.getByRole('tabpanel')).toContainText('Carrier đã tiếp nhận tại SIM-DROP-A1');
          step = 'VERIFIED';
        } finally {
          page.off('response', record);
          await writeFile(resolve(directory!, 'safe-business-return.json'), JSON.stringify({
            step, requests, elapsedMs: Math.round(performance.now() - started),
          })).catch(() => undefined);
        }
        await mark('BUSINESS_AT_STATION_VERIFIED');await ops.getByRole('button', { name: 'Đăng xuất', exact: true }).click();await expect(ops).toHaveURL(/\/ops\/login$/);
      } finally { await opsContext.close(); }
    }
  } finally {
    // Persist before existing cleanup so a cleanup exception cannot erase the last substep.
    if (reviewStarted) { persistDiagnostic();await diagnosticWrites; }
    const states = await Promise.all([decisionContext, reviewerContext].flatMap(c => c.pages()).map(async p => ({ path: new URL(p.url()).pathname, headings: await p.getByRole('heading').allTextContents(), alerts: await p.getByRole('alert').allTextContents(), buttons: await p.getByRole('button').allTextContents() })));
    await writeFile(resolve(directory!, 'safe-role-ui-state.json'), JSON.stringify(states));await writeFile(resolve(directory!, 'safe-http-facts.json'), JSON.stringify(httpFacts));
    const closed = await Promise.allSettled([decisionContext.close(), reviewerContext.close()]);if (testInfo.status === testInfo.expectedStatus) expect(closed.every(v => v.status === 'fulfilled')).toBe(true);
    if (reviewStarted) { await Promise.allSettled([...pendingDiagnostics]);reviewDiagnostic.cleanup = closed.every(v => v.status === 'fulfilled') ? 'CLOSED' : 'CLOSE_FAILED';persistDiagnostic();await diagnosticWrites; }
  }
});
