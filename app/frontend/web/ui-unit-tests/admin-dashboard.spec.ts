import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import type { Assignment } from '../src/admin/governance';
import type { Dashboard, MetricKey, Query } from '../src/admin/data';
import { daysBefore, todayVietnam } from '../src/admin/data';
import { adminV2Report, adminContext, adminPermissions, adminReport, adminRows, adminUser, adminOversight } from './support/admin-data';

const origin = 'https://admin.example.invalid';
test.afterEach(async ({ page }) => { if (!page.isClosed()) await page.waitForLoadState('networkidle'); });
async function governanceFixture(context: BrowserContext, lost = false) {
  await fixture(context);
  const app = '40000000-0000-4000-8000-000000000001', policy = '30000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';
  const now = new Date().toISOString(), writes: { body: string; key: string; version: string }[] = [];
  let current = { id: app, state: 'SUBMITTED', revision: 1, version: 3, legalNameMasked: 'S***', legalIdentifierMasked: '***1234', policyId: policy, reviewerId: adminUser.id, firstSubmittedAt: now, updatedAt: now, activation: null, allowedActions: ['BEGIN'] };
  const receipt = { ...current, state: 'UNDER_REVIEW', version: 4, allowedActions: ['REQUEST_INFORMATION', 'READY_FOR_DECISION'] };
  await context.route(origin + '/api/v1/admin/merchant**', async route => {
    const url = new URL(route.request().url()), reply = (v: unknown) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(v) });
    if (url.pathname.endsWith('/context')) return reply({ accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['application.read', 'application.review', 'application.evidence.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] });
    if (url.pathname.endsWith('/revisions')) return reply({ items: [{ applicationId: app, revision: 1, submittedAt: now, policyVersion: '7', organizationDisplayName: 'Synthetic business', digest: 'a'.repeat(64), evidenceIds: [realm, policy], contactVerifiedAt: now }], page: 0, size: 20, hasNext: false });
    if (url.pathname.endsWith('/review-data')) return reply({ application: current, submission: { entityType: 'COMPANY', jurisdiction: 'SYNTHETIC', registeredName: 'Synthetic business', legalIdentifier: 'SYNTHETIC-1234', registeredAddress: { country: 'TEST', administrativeArea: 'SIM-A1', locality: 'Synthetic locality', addressLine: 'Synthetic registered address' }, operatingAddress: { country: 'TEST', administrativeArea: 'SIM-A1', locality: 'Synthetic locality', addressLine: 'Synthetic operating address' }, representativeName: 'Synthetic contact', representativeEmail: 'synthetic@example.invalid', representativeRelationship: 'Representative', businessContactAttestationId: realm, evidenceIds: [realm, policy], declarations: { accuracy: true, representation: true, consentVersion: 'consent-test-1' } }, evidence: [realm, policy].map((id, i) => ({ id, applicationId: app, purpose: i ? 'REPRESENTATIVE_AUTHORIZATION' : 'REGISTRATION', state: 'CLEAN', mime: 'image/png', bytes: 100, sha256: 'a'.repeat(64), version: 1, screenedAt: now })), contactVerifiedAt: now, policyVersion: '7', reviewEvents: [], organizationDisplayName: 'Synthetic business' });
    if (route.request().method() === 'POST') {
      const headers = route.request().headers(), body = route.request().postData()!;writes.push({ body, key: headers['idempotency-key'], version: headers['if-match'] });
      if (lost && writes.length === 1) { current = { ...current, state: 'NEEDS_INFORMATION', version: 5, allowedActions: [] };return route.abort('failed'); }
      if (lost) return reply(receipt);
      const input = JSON.parse(body);current = { ...current, state: 'UNDER_REVIEW', version: input.action === 'BEGIN' ? 4 : 5, allowedActions: input.action === 'BEGIN' ? ['REQUEST_INFORMATION', 'READY_FOR_DECISION'] : ['REQUEST_INFORMATION'] };return reply(current);
    }
    if (url.pathname.endsWith('/merchant-applications')) return reply({ items: [current], page: 0, size: 20, hasNext: false });
    return reply(current);
  });
  return writes;
}

test('overview work center separates approvals profile and own authority with no unsupported security writes', async ({ page, context }) => {
  await fixture(context);
  const policy = '30000000-0000-4000-8000-000000000001', app = '40000000-0000-4000-8000-000000000001', now = new Date().toISOString();
  let auditOnly = false;
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ accountId: adminUser.id, realmId: policy, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: auditOnly ? ['audit.read'] : ['application.read', 'task.read', 'audit.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] }) }));
  const kinds: string[] = [];let denied = false;
  await context.route(origin + '/api/v1/admin/work-items**', route => { kinds.push(new URL(route.request().url()).searchParams.get('kind') ?? '');return route.fulfill({ status: denied ? 403 : 200, contentType: 'application/json', body: JSON.stringify(denied ? { code: 'ACCESS_DENIED' } : { items: [{ id: policy, kind: 'MERCHANT_DECISION', applicationId: app, revision: 1, assignmentVersion: 1, createdAt: now, dueAt: null, targetPath: '/admin/merchants/applications?applicationId=' + app, allowedActions: ['APPROVE', 'REJECT'] }], page: 0, size: 20, hasNext: false }) }); });
  await page.goto(origin + '/admin/account?tab=approvals');await expect(page.getByRole('link', { name: 'My Approvals', exact: true })).toHaveAttribute('aria-current', 'page');
  await expect(page.locator('tbody')).toContainText(app);expect(kinds).toEqual(['MERCHANT_DECISION']);
  await page.getByRole('tab', { name: 'Notifications', exact: true }).click();await expect(page.getByRole('heading', { name: 'Chưa có quyền thông báo phân công', exact: true })).toBeVisible();
  await page.getByRole('tab', { name: 'Profile', exact: true }).click();await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành', exact: true })).toBeVisible();
  await page.getByRole('tab', { name: 'MFA & Sessions', exact: true }).click();await expect(page.getByRole('heading', { name: 'MFA & danh sách phiên', exact: true })).toBeVisible();await expect(page.getByRole('button', { name: 'Đăng xuất tất cả' })).toHaveCount(0);
  await page.getByRole('tab', { name: 'Approvals', exact: true }).click();denied = true;await page.getByRole('button', { name: 'Làm mới công việc', exact: true }).click();await expect(page.getByRole('alert')).toContainText('chưa có quyền');await expect(page.locator('tbody tr')).toHaveCount(0);
  await page.goto(origin + '/admin/governance/authority');await expect(page.getByRole('heading', { name: 'Authority Matrix', exact: true })).toBeVisible();await expect(page.locator('tbody')).toContainText('task.read');await expect(page.getByRole('button', { name: /Cấp quyền|Phát hành policy/ })).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 844 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: '../../../.demo/spec003-implementation/admin-overview-authority-mobile.png', fullPage: true, animations: 'disabled' });
  await expect(page.getByRole('link', { name: 'Xem quyết định đang chờ của tôi', exact: true })).toBeVisible();
  auditOnly = true;await page.getByRole('button', { name: 'Đối chiếu quyền hiện hành', exact: true }).click();
  await expect(page.locator('tbody')).toContainText('audit.read');await expect(page.locator('tbody')).not.toContainText('task.read');
  await expect(page.getByRole('link', { name: 'Xem quyết định đang chờ của tôi', exact: true })).toHaveCount(0);
});

test('Merchant review uses real policy metadata, explicit disclosure and an unchecked checklist', async ({ page, context }) => {
  const writes = await governanceFixture(context);await page.goto(origin + '/admin/merchants/applications');
  await page.getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();
  await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic beginning');
  await page.getByRole('button', { name: 'Bắt đầu thẩm định', exact: true }).click();
  await expect(page.getByText('Đang thẩm định · Revision 1 · Phiên bản 4', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Hoàn tất thẩm định', exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Mở dữ liệu thẩm định', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Synthetic business', exact: true })).toBeVisible();
  for (const name of ['Hồ sơ đăng ký hợp lệ', 'Thẩm quyền đại diện hợp lệ', 'Liên hệ đã xác minh', 'Đã đối chiếu trùng lặp', 'Không có xung đột đã biết']) await page.getByRole('checkbox', { name, exact: true }).check();
  await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic complete review');
  await page.getByRole('button', { name: 'Hoàn tất thẩm định', exact: true }).click();
  await expect(page.getByText('Đang thẩm định · Revision 1 · Phiên bản 5', { exact: true })).toBeVisible();
  expect(writes).toHaveLength(2);expect(JSON.parse(writes[0].body).policyVersion).toBe('7');expect(JSON.parse(writes[1].body).checklist).toEqual({ registrationValid: true, representationValid: true, contactValid: true, duplicatesClear: true, conflictsClear: true });
  await page.screenshot({ path: '../../../.demo/spec003-implementation/admin-governance-review.png', fullPage: true });
});

test('Merchant review deep link refresh does not reopen the active application after BEGIN', async ({ page, context }) => {
  const writes = await governanceFixture(context);
  const app = '40000000-0000-4000-8000-000000000001';
  const details: string[] = [];
  context.on('request', request => { if (new URL(request.url()).pathname === '/api/v1/admin/merchant-applications/' + app && request.method() === 'GET') details.push(request.url()); });
  await page.goto(origin + '/admin/merchants/applications?applicationId=' + app);
  await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic deep link review');
  await page.getByRole('button', { name: 'Bắt đầu thẩm định', exact: true }).click();
  await expect(page.getByText('Đang thẩm định · Revision 1 · Phiên bản 4', { exact: true })).toBeVisible();
  await page.waitForLoadState('networkidle');
  expect(details).toHaveLength(2); // Initial deep link + canonical post-command refresh only.
  await page.getByRole('button', { name: 'Mở dữ liệu thẩm định', exact: true }).click();
  for (const name of ['Hồ sơ đăng ký hợp lệ', 'Thẩm quyền đại diện hợp lệ', 'Liên hệ đã xác minh', 'Đã đối chiếu trùng lặp', 'Không có xung đột đã biết']) await page.getByRole('checkbox', { name, exact: true }).check();
  await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic review completed');
  await page.getByRole('button', { name: 'Hoàn tất thẩm định', exact: true }).click();
  await expect(page.getByText('Đang thẩm định · Revision 1 · Phiên bản 5', { exact: true })).toBeVisible();
  expect(writes).toHaveLength(2);
});

test('Merchant review clears disclosed data when current governance admission is revoked', async ({ page, context }) => {
  await governanceFixture(context);
  await page.goto(origin + '/admin/merchants/applications?applicationId=40000000-0000-4000-8000-000000000001');
  await page.getByRole('button', { name: 'Mở dữ liệu thẩm định', exact: true }).click();
  await expect(page.getByText('synthetic@example.invalid', { exact: true })).toBeVisible();
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ code: 'ACCESS_DENIED' }) }));
  await page.getByRole('button', { name: 'Làm mới', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('chưa có quyền');
  await expect(page.getByText('synthetic@example.invalid', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Mở dữ liệu thẩm định', exact: true })).toHaveCount(0);
});

test('Merchant review lost response keeps the original key/ETag and rereads canonical state after receipt replay', async ({ page, context }) => {
  const writes = await governanceFixture(context, true);await page.goto(origin + '/admin/merchants/applications');
  await page.getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();await page.getByRole('textbox', { name: 'Lý do', exact: true }).fill('Synthetic lost response');await page.getByRole('button', { name: 'Bắt đầu thẩm định', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định được kết quả');expect(writes).toHaveLength(1);
  await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();
  await expect(page.getByText('Cần bổ sung · Revision 1 · Phiên bản 5', { exact: true })).toBeVisible();
  expect(writes).toHaveLength(2);expect(writes[0]).toEqual(writes[1]);
});

test('Menu 2 exposes all five entries, protected review details and immutable revision metadata without owner-transfer writes', async ({ page, context }) => {
  const writes = await governanceFixture(context);
  const app = '40000000-0000-4000-8000-000000000001', policy = '30000000-0000-4000-8000-000000000001';
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ accountId: adminUser.id, realmId: policy, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['application.read', 'application.review', 'application.evidence.read', 'org.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] }) }));
  await page.goto(origin + '/admin/merchants/applications?view=review');
  const menu = page.getByRole('navigation', { name: 'Merchant & Phê duyệt', exact: true });
  await expect(menu.getByRole('link')).toHaveCount(5);
  await expect(menu.getByRole('link', { name: 'Review Workspace', exact: true })).toHaveAttribute('aria-current', 'page');
  await page.getByRole('combobox', { name: 'Policy scope', exact: true }).selectOption(policy);
  await page.getByLabel('Được phân công cho tôi', { exact: true }).check();
  const filtered = page.waitForRequest(request => { const url = new URL(request.url());return url.pathname === '/api/v1/admin/merchant-applications' && url.searchParams.get('policyId') === policy && url.searchParams.get('reviewerId') === adminUser.id && url.searchParams.get('page') === '0'; });
  await page.getByRole('button', { name: 'Làm mới', exact: true }).click();await filtered;
  await page.getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();
  await expect(page.getByText('synthetic@example.invalid', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Mở dữ liệu thẩm định', exact: true }).click();
  await expect(page.getByText('synthetic@example.invalid', { exact: true })).toBeVisible();
  await expect(page.getByText('Địa chỉ đăng ký', { exact: true })).toBeVisible();
  await expect(page.getByText('Synthetic registered address, Synthetic locality, SIM-A1, TEST', { exact: true })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Consent đã nộp', exact: true })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Consent đã nộp', exact: true })).toContainText('consent-test-1');
  await page.getByRole('button', { name: 'Xem lịch sử revision', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Revision history' }).getByRole('cell', { name: 'Synthetic business', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Revision sau', exact: true })).toBeDisabled();
  await menu.getByRole('link', { name: 'Owner Transfer', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Owner Transfer', exact: true })).toBeVisible();
  await expect(page.getByText(/BLOCKED_COORDINATION · Policy nghiệp vụ đã được duyệt; chưa mở thực thi chuyển Owner/)).toBeVisible();
  await expect(page.getByRole('button', { name: /Chuyển Owner|Phê duyệt chuyển/ })).toHaveCount(0);
  expect(writes).toHaveLength(0);
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: '../../../.demo/spec003-implementation/admin-menu2-mobile.png', fullPage: true, animations: 'disabled' });
});

test('independent decider reauthenticates once and retries the exact rejection without retaining a password', async ({ page, context }) => {
  await fixture(context);
  const app = '40000000-0000-4000-8000-000000000003', policy = '30000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001', proof = '50000000-0000-4000-8000-000000000001';
  const now = new Date().toISOString(), decisions: { body: string; key: string; etag: string }[] = []; let proofs = 0;
  let current = { id: app, state: 'UNDER_REVIEW', revision: 2, version: 10, legalNameMasked: 'D***', legalIdentifierMasked: '***4321', policyId: policy, reviewerId: realm, firstSubmittedAt: now, updatedAt: now, activation: null, allowedActions: ['REJECT'] };
  await context.route(origin + '/api/v1/admin/**', async route => {
    const path = new URL(route.request().url()).pathname;
    const reply = (v: unknown) => route.fulfill({ status: 200, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(v) });
    if (path === '/api/v1/admin/governance-reauthentications') { proofs++; const body = route.request().postDataJSON(); expect(body.operation).toBe('REJECT'); expect(body.targetId).toBe(app); expect(body.expectedVersion).toBe(10); expect(body.commandDigest).toMatch(/^[a-f0-9]{64}$/); return reply({ proofId: proof, expiresAt: new Date(Date.now() + 899000).toISOString() }); }
    if (path.endsWith('/context') && path.includes('merchant-governance')) return reply({ accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['application.read', 'application.decide', 'audit.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] });
    if (path.endsWith('/revisions')) return reply({ items: [{ applicationId: app, revision: 2, submittedAt: now, policyVersion: '7', organizationDisplayName: 'Synthetic decision business', digest: 'a'.repeat(64), evidenceIds: [realm, policy], contactVerifiedAt: now }], page: 0, size: 20, hasNext: false });
    if (path.endsWith('/events')) return reply({ items: [{ id: proof, actorId: realm, operation: 'READY_FOR_DECISION', targetType: 'APPLICATION', targetId: app, priorVersion: 9, newVersion: 10, revision: 2, policyVersion: '7', reasonCode: 'REVIEW_COMPLETED', occurredAt: now, requestId: policy }], page: 0, size: 20, hasNext: false });
    if (path.endsWith('/rejection')) { const headers = route.request().headers(); decisions.push({ body: route.request().postData()!, key: headers['idempotency-key'], etag: headers['if-match'] }); current = { ...current, state: 'REJECTED', version: 11, allowedActions: [] }; if (decisions.length === 1) return route.abort('failed'); return reply(current); }
    if (path.endsWith('/merchant-applications')) return reply({ items: [current], page: 0, size: 20, hasNext: false });
    if (path.endsWith(app)) return reply(current);
    return route.fallback();
  });
  await page.goto(origin + '/admin/merchants/applications'); await page.getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Quyết định độc lập' })).toBeVisible();
  await page.getByRole('button', { name: 'Đọc lịch sử hồ sơ', exact: true }).click(); await expect(page.getByRole('cell', { name: 'REVIEW_COMPLETED', exact: true })).toBeVisible();
  await page.getByLabel('Lý do từ chối', { exact: true }).fill('Synthetic independent reason'); await page.getByLabel('Mật khẩu xác thực lại', { exact: true }).fill('synthetic-stepup-password'); await page.getByRole('button', { name: 'Xác thực & từ chối hồ sơ' }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định kết quả'); await expect(page.getByLabel('Mật khẩu xác thực lại', { exact: true })).toHaveCount(0); expect(proofs).toBe(1); expect(decisions).toHaveLength(1);
  await page.getByRole('button', { name: 'Thử lại đúng quyết định' }).click(); await expect(page.getByRole('heading', { name: 'Quyết định độc lập' })).toHaveCount(0);
  expect(proofs).toBe(1); expect(decisions).toHaveLength(2); expect(decisions[0]).toEqual(decisions[1]); expect(JSON.parse(decisions[0].body)).toEqual({ revision: 2, policyVersion: '7', reauthenticationProofId: proof, reason: 'Synthetic independent reason' });
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
test('independent approval preserves one stepup and exact command after lost response', async ({ page, context }) => {
  await fixture(context);
  const app = '40000000-0000-4000-8000-000000000003', policy = '30000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001', proof = '50000000-0000-4000-8000-000000000001';
  const now = new Date().toISOString(), decisions: { body: string; key: string; etag: string }[] = []; let proofs = 0;
  let current: Record<string, unknown> = { id: app, state: 'UNDER_REVIEW', revision: 2, version: 10, legalNameMasked: 'D***', legalIdentifierMasked: '***4321', policyId: policy, reviewerId: realm, firstSubmittedAt: now, updatedAt: now, activation: null, allowedActions: ['REJECT', 'APPROVE'] };
  await context.route(origin + '/api/v1/admin/**', async route => {
    const path = new URL(route.request().url()).pathname;
    const reply = (v: unknown) => route.fulfill({ status: 200, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(v) });
    if (path === '/api/v1/admin/governance-reauthentications') { proofs++; const body = route.request().postDataJSON(); expect(body.operation).toBe('APPROVE'); expect(body.targetId).toBe(app); expect(body.expectedVersion).toBe(10); expect(body.commandDigest).toMatch(/^[a-f0-9]{64}$/); return reply({ proofId: proof, expiresAt: new Date(Date.now() + 899000).toISOString() }); }
    if (path.endsWith('/context') && path.includes('merchant-governance')) return reply({ accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['application.read', 'application.decide', 'audit.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] });
    if (path.endsWith('/revisions')) return reply({ items: [{ applicationId: app, revision: 2, submittedAt: now, policyVersion: '7', organizationDisplayName: 'Synthetic decision business', digest: 'a'.repeat(64), evidenceIds: [realm, policy], contactVerifiedAt: now }], page: 0, size: 20, hasNext: false });
    if (path.endsWith('/events')) return reply({ items: [{ id: proof, actorId: realm, operation: 'READY_FOR_DECISION', targetType: 'APPLICATION', targetId: app, priorVersion: 9, newVersion: 10, revision: 2, policyVersion: '7', reasonCode: 'REVIEW_COMPLETED', occurredAt: now, requestId: policy }], page: 0, size: 20, hasNext: false });
    if (path.endsWith('/approval')) { const headers = route.request().headers(); decisions.push({ body: route.request().postData()!, key: headers['idempotency-key'], etag: headers['if-match'] }); current = { ...current, state: 'APPROVED', version: 11, activation: { applicationId: app, revision: 2, decisionEventId: proof, organizationId: realm, ownerMembershipId: policy, state: 'ACTIVE', activatedAt: now }, allowedActions: [] }; if (decisions.length === 1) return route.abort('failed'); return reply(current); }
    if (path.endsWith('/merchant-applications')) return reply({ items: [current], page: 0, size: 20, hasNext: false });
    if (path.endsWith(app)) return reply(current);
    return route.fallback();
  });
  await page.goto(origin + '/admin/merchants/applications'); await page.getByRole('button', { name: 'Mở hồ sơ', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Quyết định độc lập' })).toBeVisible();
  await page.getByRole('button', { name: 'Đọc lịch sử hồ sơ', exact: true }).click(); await expect(page.getByRole('cell', { name: 'REVIEW_COMPLETED', exact: true })).toBeVisible();
  await page.getByLabel('Quyết định', { exact: true }).selectOption('APPROVE');
  await page.getByLabel('Lý do phê duyệt', { exact: true }).fill('Synthetic independent reason'); await page.getByLabel('Mật khẩu xác thực lại', { exact: true }).fill('synthetic-stepup-password'); await page.getByRole('button', { name: 'Xác thực & phê duyệt hồ sơ' }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác định kết quả'); await expect(page.getByLabel('Mật khẩu xác thực lại', { exact: true })).toHaveCount(0); expect(proofs).toBe(1); expect(decisions).toHaveLength(1);
  await page.getByRole('button', { name: 'Thử lại đúng quyết định' }).click(); await expect(page.getByRole('heading', { name: 'Quyết định độc lập' })).toHaveCount(0);
  expect(proofs).toBe(1); expect(decisions).toHaveLength(2); expect(decisions[0]).toEqual(decisions[1]); expect(JSON.parse(decisions[0].body)).toEqual({ revision: 2, policyVersion: '7', reauthenticationProofId: proof, reason: 'Synthetic independent reason' });
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
test('organization lifecycle keeps exact key on lost response and refreshes current state', async ({ page, context }) => {
  await fixture(context);const org = '60000000-0000-4000-8000-000000000001', member = '60000000-0000-4000-8000-000000000002', proof = '60000000-0000-4000-8000-000000000003', application = '60000000-0000-4000-8000-000000000004';
  let current = { id: org, displayName: 'Synthetic directory company', state: 'ACTIVE', admissionOrigin: 'APPLICATION_APPROVED', version: 1, initialOwnerMembershipId: member, activation: { applicationId: application, revision: 1, decisionEventId: proof, organizationId: org, ownerMembershipId: member, state: 'ACTIVE', activatedAt: new Date().toISOString() }, membershipCounts: { OWNER: { ACTIVE: 1 } }, allowedActions: ['SUSPEND'] };
  const requests: { body: string; key: string; etag: string }[] = [];let proofs = 0;
  await context.route(origin + '/api/v1/admin/**', async route => {
    const path = new URL(route.request().url()).pathname;const reply = (value: unknown) => route.fulfill({ status: 200, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(value) });
    if (path === '/api/v1/admin/merchant-organizations') return reply({ items: [current], page: 0, size: 20, hasNext: false });
    if (path === '/api/v1/admin/merchant-organizations/' + org) return reply(current);
    if (path === '/api/v1/admin/governance-reauthentications') { proofs++;expect(route.request().postDataJSON().operation).toBe('SUSPEND');return reply({ proofId: proof, expiresAt: new Date(Date.now() + 899000).toISOString() }); }
    if (path.endsWith('/suspension')) { const headers = route.request().headers();requests.push({ body: route.request().postData()!, key: headers['idempotency-key'], etag: headers['if-match'] });current = { ...current, state: 'SUSPENDED', version: 2, allowedActions: ['REINSTATE'] };if (requests.length === 1) return route.abort('failed');return reply(current); }
    return route.fallback();
  });
  await page.goto(origin + '/admin/merchants/organizations');await page.getByRole('button', { name: 'Mở tổ chức', exact: true }).click();
  await page.getByLabel('Lý do thay đổi', { exact: true }).fill('Synthetic directory action');await page.getByLabel('Mật khẩu xác thực lại', { exact: true }).fill('synthetic-stepup-password');
  await page.getByRole('button', { name: 'Xác thực & tạm ngừng', exact: true }).click();await expect(page.getByRole('alert')).toContainText('Chưa xác định kết quả');
  await expect(page.getByRole('button', { name: 'Về directory', exact: true })).toBeDisabled();
  await page.goBack();await expect(page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true })).toBeVisible();expect(requests).toHaveLength(1);
  await page.goForward();await page.getByRole('button', { name: 'Thử lại đúng yêu cầu', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Khôi phục tổ chức', exact: true })).toBeVisible();expect(proofs).toBe(1);expect(requests).toHaveLength(2);expect(requests[0]).toEqual(requests[1]);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});
function platformResult(apiAvailability: unknown) {
  const missing = { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] };
  return { checkedAt: new Date().toISOString(), apiAvailability, queues: missing, scheduledJobs: missing, integrationFailures: missing };
}

test('technical page rejects a malformed API status without presenting an outage', async ({ page, context }) => {
  await fixture(context);
  await context.route(origin + '/api/v1/admin/dashboard/platform', route => route.fulfill({ json: platformResult(['UP']) }));
  await page.goto(origin + '/admin/platform/health');
  const panel = page.locator('.ap-service-health');
  await expect(panel.getByRole('alert')).toHaveText('Chưa kiểm tra được API quản trị. Hãy thử lại.');
  await expect(panel.getByText('Chưa khả dụng', { exact: true })).toHaveCount(0);
  await expect(panel.getByText('Đang phản hồi', { exact: true })).toHaveCount(0);
});

test('technical page keeps keyboard focus and allows only one refresh in flight', async ({ page, context }) => {
  await fixture(context);
  await page.setViewportSize({ width: 390, height: 844 });
  let requests = 0;
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await context.route(origin + '/api/v1/admin/dashboard/platform', async route => {
    const number = ++requests;
    if (number > 1) await pending;
    await route.fulfill({ json: platformResult(number === 1 ? 'UP' : 'UNAVAILABLE') });
  });
  await page.goto(origin + '/admin/platform/health');
  const panel = page.locator('.ap-service-health');
  const refresh = panel.getByRole('button', { name: 'Kiểm tra lại dịch vụ' });
  await expect(panel.getByText('Đang phản hồi', { exact: true })).toBeVisible();
  const before = requests;
  try {
    await refresh.focus();
    await page.keyboard.press('Enter');
    await expect.poll(() => requests).toBe(before + 1);
    await expect(refresh).toBeDisabled();
    await expect(refresh).toBeFocused();
    await expect(panel.getByText('Đang phản hồi', { exact: true })).toHaveCount(0);
    await page.keyboard.press('Space');
  } finally { release(); }
  await expect(panel.getByText('Chưa khả dụng', { exact: true })).toBeVisible();
  await expect(refresh).toBeEnabled();
  await expect(refresh).toBeFocused();
  expect(requests).toBe(before + 1);
  expect(await panel.evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
});

test('technical page reads its actual source independently of business aggregates and clears stale health on failure', async ({ page, context }) => {
  const calls = await fixture(context); let availability = 'UP', status = 200;
  await context.route(origin + '/api/v1/admin/dashboard/platform', route => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(status !== 200 ? {} : platformResult(availability)) }));
  await page.goto(origin + '/admin/platform/health'); await expect(page.getByRole('heading', { name: 'Tình trạng dịch vụ', exact: true })).toBeVisible();
  await expect(page.getByText('Đang phản hồi', { exact: true })).toBeVisible(); await expect(page.locator('.ap-service-health [data-state="UNAVAILABLE"]')).toHaveCount(3);
  expect(calls.some(path => path.startsWith('/api/v1/admin/dashboard?'))).toBe(false); await expect(page.getByRole('form', { name: 'Bộ lọc điều hành' })).toHaveCount(0);
  availability = 'UNAVAILABLE'; await page.getByRole('button', { name: 'Kiểm tra lại dịch vụ', exact: true }).click(); await expect(page.getByText('Chưa khả dụng', { exact: true })).toBeVisible(); await expect(page.locator('.ap-service-health .ap-health-up')).toHaveCount(0);
  const healthPage = page.locator('.ap-service-health');
  await expect(healthPage.getByRole('heading', { name: 'API quản trị', exact: true })).toBeVisible();
  await expect(healthPage.getByRole('status')).toContainText('giờ Việt Nam');
  await expect(healthPage.locator('time')).toHaveAttribute('datetime', /Z$/);
  await expect(healthPage.locator('.ap-health-grid h2')).toHaveText(['Hàng đợi', 'Tác vụ định kỳ', 'Lỗi tích hợp']);
  const refresh = page.getByRole('button', { name: 'Kiểm tra lại dịch vụ', exact: true });
  status = 503;
  await refresh.click();
  await expect(healthPage.getByRole('alert')).toHaveText('Chưa kiểm tra được API quản trị. Hãy thử lại.');
  await expect(healthPage.getByRole('heading', { name: 'API quản trị', exact: true })).toHaveCount(0);
  status = 403;
  await refresh.click();
  await expect(healthPage.getByRole('alert')).toHaveText('Bạn chưa có quyền kỹ thuật để kiểm tra API quản trị.');
  await expect(healthPage.getByRole('heading', { name: 'API quản trị', exact: true })).toHaveCount(0);
  status = 200; availability = 'UP';
  await refresh.click();
  await expect(page.getByText('Đang phản hồi', { exact: true })).toBeVisible();
  await expect(healthPage.getByRole('alert')).toHaveCount(0);
});
test('Dashboard v2 keeps date fields aligned with the active range after browser history navigation', async ({ page, context }) => {
  await fixture(context, true);
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({
    json: { accountId: adminUser.id, realmId: '20000000-0000-4000-8000-000000000001', authorityVersion: 'a'.repeat(64), assignments: [] },
  }));
  const end = daysBefore(todayVietnam(), 2), start = daysBefore(end, 4);
  await page.goto(origin + '/admin?from=' + start + '&to=' + end);
  const panel = page.locator('.ap-v2');
  const from = panel.getByLabel('Từ ngày', { exact: true }), to = panel.getByLabel('Đến ngày', { exact: true });
  await expect(from).toHaveValue(start);
  await panel.getByRole('button', { name: 'Hôm nay', exact: true }).click();
  await expect(from).toHaveValue(todayVietnam());
  await page.goBack();
  await expect(page).toHaveURL(origin + '/admin?from=' + start + '&to=' + end);
  await expect(from).toHaveValue(start);
  await expect(to).toHaveValue(end);
  await page.goForward();
  await expect(from).toHaveValue(todayVietnam());
  await expect(to).toHaveValue(todayVietnam());
});

for (const denied of ['platform', 'finance']) test(`Dashboard v2 denies the ${denied} tab before requesting aggregates or platform status`, async ({ page, context }) => {
  const calls = await fixture(context, true);
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({
    json: { accountId: adminUser.id, realmId: '20000000-0000-4000-8000-000000000001', authorityVersion: 'a'.repeat(64), assignments: [] },
  }));
  await page.goto(origin + '/admin?tab=' + denied);
  await expect(page.locator('.ap-v2')).toBeVisible();
  await expect(page.getByRole('alert').filter({ hasText: 'Không thể mở mục này.' })).toBeVisible();
  await expect(page.locator('.ap-v2-filters')).toHaveCount(0);
  await page.waitForLoadState('networkidle');
  const dashboard = (path: string) => path.split('?')[0] === '/api/v1/admin/dashboard';
  expect(calls.filter(path => dashboard(path) || path.endsWith('/platform'))).toEqual([]);
  await page.locator('.ap-v2').getByRole('tab', { name: 'Tổng quan' }).click();
  await expect.poll(() => calls.filter(dashboard).length).toBe(1);
  await expect(page.getByText('Không thể mở mục này.', { exact: false })).toHaveCount(0);
  expect(calls.some(path => path.endsWith('/platform'))).toBe(false);
});

test('technical page preserves current permission denial and rejects unsupported filters before reading health', async ({ page, context }) => {
  const calls = await fixture(context, true); await page.goto(origin + '/admin/platform/health'); await expect(page.locator('[data-state="FORBIDDEN"]')).toBeVisible(); expect(calls.some(path => path.endsWith('/platform'))).toBe(false);
  const permittedCalls = await fixture(context); await page.goto(origin + '/admin/platform/health?actorId=foreign'); await expect(page.getByRole('heading', { name: 'Bộ lọc tình trạng dịch vụ không hợp lệ', exact: true })).toBeVisible();
  expect(permittedCalls.some(path => path.endsWith('/platform'))).toBe(false);
});

test('Merchant directory owns exactly one primary heading after its canonical list loads', async ({ page, context }) => {
  await fixture(context);
  await context.route(origin + '/api/v1/admin/merchant-organizations**', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ items: [], page: 0, size: 20, hasNext: false }) }));
  await page.goto(origin + '/admin/merchants/organizations');
  await expect(page.getByText('Chưa có tổ chức thuộc bộ lọc và phạm vi hiện tại.', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { level: 1 })).toHaveCount(1);
  await expect(page.getByRole('heading', { name: 'Tổ chức Merchant', exact: true })).toBeVisible();
});

test('Organization activation deep link binds exact target and handles denied access without exposing prior details', async ({ page, context }) => {
  await fixture(context);
  const id = '60000000-0000-4000-8000-000000000001', owner = '60000000-0000-4000-8000-000000000002';
  let denied = false;
  await context.route(origin + '/api/v1/admin/merchant-organizations**', route => {
    const path = new URL(route.request().url()).pathname;
    const value = { id, displayName: 'Synthetic target organization', state: 'ACTIVE', admissionOrigin: 'LOCAL_OPERATOR_PROVISIONED', version: 1, initialOwnerMembershipId: owner, activation: null, membershipCounts: { OWNER: { ACTIVE: 1 } }, allowedActions: [] };
    return route.fulfill({ status: denied && path.endsWith(id) ? 403 : 200, contentType: 'application/json', body: JSON.stringify(path.endsWith(id) ? denied ? { code: 'ACCESS_DENIED' } : value : { items: [], page: 0, size: 20, hasNext: false }) });
  });
  for (const view of ['', '&view=lifecycle']) {
    denied = false;
    await page.goto(origin + '/admin/merchants/organizations?organizationId=' + id + view);
    await expect(page.getByRole('heading', { name: 'Synthetic target organization', exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Xác thực & tạm ngừng' })).toHaveCount(0);
    if (view) await expect(page.getByRole('heading', { level: 1, name: 'Organization Lifecycle', exact: true })).toBeVisible();
    denied = true;await page.reload();
    await expect(page.getByRole('alert')).toContainText('không có quyền');
    await expect(page.getByRole('heading', { name: 'Synthetic target organization', exact: true })).toHaveCount(0);
  }
});
async function fixture(context: BrowserContext, limited = false, expired = false, stale = false, incompleteOnce = false) {
  const calls: string[] = [], ctx = adminContext(limited ? ['ADMIN_DASHBOARD_READ', 'ADMIN_SHIPMENT_READ'] : adminPermissions);
  let report: Dashboard;
  await context.route(origin + '/**', async route => {
    const url = new URL(route.request().url());
    if (!url.pathname.startsWith('/api/')) return route.fulfill({ response: await context.request.get('http://127.0.0.1:5181' + url.pathname) });
    calls.push(url.pathname + url.search);
    const reply = (value: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(value) });
    if (url.pathname.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-admin-csrf-challenge' });
    if (url.pathname.endsWith('/refresh')) return reply({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(Date.now() + 28800000).toISOString(), user: adminUser });
    if (url.pathname.endsWith('/me')) return reply(adminUser);
    if (url.pathname.endsWith('/context')) return reply(ctx);
    if (url.pathname === '/api/v1/admin/dashboard') {
      const p = url.searchParams, q: Query = { from: p.get('from')!, to: p.get('to')!, grain: p.get('grain') as Query['grain'], shipmentStatus: p.get('shipmentStatus') as Query['shipmentStatus'], regionId: null };
      report = adminReport(q, ctx); if (stale) report.generatedAt = new Date(Date.now() - 901000).toISOString(); return reply(report);
    }
    if (url.pathname.endsWith('/shipments')) {
      if (expired) return reply({ code: 'SNAPSHOT_EXPIRED' }, 409);
      const rows = adminRows(report, url.searchParams.get('metric') as MetricKey);
      if (incompleteOnce) {
        incompleteOnce = false;
        rows.items.pop();
      }
      return reply(rows);
    }
    if (/^\/api\/v1\/admin\/shipments\/[a-f0-9-]{36}$/.test(url.pathname)) return expired ? reply({ code: 'SNAPSHOT_EXPIRED' }, 409) : reply(adminOversight(report, adminRows(report, url.searchParams.get('metric') as MetricKey).items[0]));
    if (url.pathname.endsWith('/platform')) return reply({ checkedAt: new Date().toISOString(), apiAvailability: 'UP', queues: { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] }, scheduledJobs: { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] }, integrationFailures: { availability: 'SOURCE_NOT_IMPLEMENTED', metrics: [] } });
    return reply({ code: 'ACCESS_DENIED' }, 403);
  });
  return calls;
}
test('KPI drill-through and back retain cohort without redundant dashboard requests', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  await page.getByRole('button', { name: 'Chờ bàn giao: 2 vận đơn' }).click();
  await expect(page.getByRole('table')).toBeVisible();
  await expect(page.locator('tbody tr')).toHaveCount(2);
  const request = calls.find(v => v.startsWith('/api/v1/admin/dashboard/shipments'))!;
  expect(request).toContain('snapshotId='); expect(request).toContain('metric=WAITING_HANDOVER'); expect(request).toContain('grain=DAY');
  await page.getByRole('button', { name: 'Về tổng quan' }).click();
  await expect(page.getByRole('img', { name: 'Vận đơn đã đặt theo thời gian Booking' })).toBeVisible();
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(1);
});
test('filters apply once and protected financial and technical widgets are absent for limited roles', async ({ page, context }) => {
  const calls = await fixture(context, true); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  await expect(page.getByText('Cước chưa thanh toán', { exact: true })).toHaveCount(0);
  await expect(page.getByText('Tình trạng API quản trị', { exact: true })).toHaveCount(0);
  expect(calls.some(v => v.includes('/platform'))).toBe(false);
  // Both cohorts render the same KPI. Wait for the actual seven-day response.
  const [response] = await Promise.all([
    page.waitForResponse(result => {
      const url = new URL(result.url());
      const end = url.searchParams.get('to');
      return url.origin === origin && url.pathname === '/api/v1/admin/dashboard' && end !== null
        && url.searchParams.get('from') === daysBefore(end, 6);
    }),
    page.getByRole('button', { name: '7 ngày', exact: true }).click(),
  ]);
  expect(response.ok()).toBe(true);
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(2);
});
test('expired selector blocks rows and requires explicit refresh instead of silently changing cohort', async ({ page, context }) => {
  const calls = await fixture(context, false, true); await page.goto(origin + '/admin');
  await page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' }).click();
  await expect(page.getByRole('alert')).toContainText('Số liệu đã thay đổi');
  await expect(page.getByRole('table')).toHaveCount(0);
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard/shipments'))).toHaveLength(1);
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(1);
});
test('responsive Dashboard shows truthful source availability without unsupported KPI counters', async ({ page, context }) => {
  await fixture(context); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  await page.getByText('Nguồn dữ liệu & phạm vi thống kê', { exact: true }).click();
  await expect(page.getByText('Nguồn nghiệp vụ chưa được triển khai').first()).toBeVisible();
  await expect(page.getByText('Giao thành công', { exact: true })).toHaveCount(0);
  await page.screenshot({ path: '../../../.demo/spec003-implementation/admin-dashboard-desktop.png', fullPage: true, animations: 'disabled' });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: '../../../.demo/spec003-implementation/admin-dashboard-mobile.png', fullPage: true, animations: 'disabled' });
});

test('internal shell retains nine parent menus and distinguishes seven authorized dashboard views', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  await expect(page.locator('.iw-nav-group')).toHaveCount(9);
  const overviewMenu = page.locator('.iw-nav-group').first();
  await expect(overviewMenu.locator('summary')).toHaveText('Tổng quan');
  await expect(overviewMenu.locator(':scope > div > a, :scope > div > button')).toHaveText(['Executive Dashboard', /My Approvals/, 'Operational Risk', 'Service Health']);
  const accountMenu = page.locator('.iw-nav-group').last();
  await expect(accountMenu.locator('summary')).toHaveText('Tài khoản & Công việc');
  await accountMenu.locator('summary').click();
  await expect(accountMenu.getByRole('link', { name: 'Tài khoản & Công việc', exact: true })).toHaveAttribute('href', '/admin/account');
  await expect(page.getByRole('tab')).toHaveCount(7);
  await page.getByRole('tab', { name: 'Finance Exposure', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Cước chưa thanh toán: 125.000 VND' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toHaveCount(0);
  await page.getByRole('tab', { name: 'Merchant Queue', exact: true }).click();
  await expect(page.locator('[data-state="UNAVAILABLE"]')).toContainText('Chưa có nguồn hồ sơ');
  await expect(page.locator('.ap-kpi')).toHaveCount(0);
  await page.getByRole('tab', { name: 'Decisions', exact: true }).click();
  await expect(page.locator('[data-state="UNAVAILABLE"]')).toContainText('ApprovalTask');
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(1);
});

test('direct unauthorized tab and module deny without fetching protected sources', async ({ page, context }) => {
  const calls = await fixture(context, true); await page.goto(origin + '/admin?tab=finance');
  await expect(page.locator('[data-state="FORBIDDEN"]')).toBeVisible();
  await expect(page.getByRole('tab', { name: 'Finance Exposure' })).toHaveCount(0);
  await expect(page.getByText('Đang tải dữ liệu điều hành…', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('form', { name: 'Bộ lọc điều hành' })).toHaveCount(0);
  expect(calls.filter(path => path.split('?')[0] === '/api/v1/admin/dashboard')).toEqual([]);
  await expect(page.locator('.ap-kpi')).toHaveCount(0);
  expect(calls.some(v => v.includes('/platform'))).toBe(false);
  await page.getByRole('tab', { name: 'Tổng quan', exact: true }).click();
  await expect(page.getByRole('form', { name: 'Bộ lọc điều hành' })).toBeVisible();
  await expect(page.locator('.ap-kpi').first()).toBeVisible();
  expect(calls.filter(path => path.split('?')[0] === '/api/v1/admin/dashboard')).toHaveLength(1);
  await page.goto(origin + '/admin/security/staff');
  await expect(page.locator('[data-state="FORBIDDEN"]')).toBeVisible();
  await expect(page.getByRole('button', { name: /approve|grant|publish/i })).toHaveCount(0);
});

test('shipment oversight deep link uses the same canonical list and safe back navigation', async ({ page, context }) => {
  const calls = await fixture(context), today = todayVietnam(), from = daysBefore(today, 6);
  await page.goto(origin + '/admin/shipments?from=' + from + '&to=' + today);
  await expect(page.getByRole('heading', { name: 'Giám sát vận đơn', exact: true })).toBeVisible();
  await expect(page.getByRole('table')).toBeVisible();
  expect(calls.filter(v => v.includes('/shipments?'))[0]).toContain('metric=BOOKINGS');
  await page.getByRole('button', { name: 'Về tổng quan', exact: true }).click();
  await expect(page).toHaveURL(/\/admin\?/);
  expect(new URL(page.url()).searchParams.get('from')).toBe(from);
  expect(new URL(page.url()).searchParams.get('to')).toBe(today);
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
});

test('expired snapshot is degraded and cannot launch a misleading drill-through', async ({ page, context }) => {
  const calls = await fixture(context, false, false, true); await page.goto(origin + '/admin');
  await expect(page.getByRole('alert')).toContainText('Snapshot đã hết thời hạn');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeDisabled();
  expect(calls.some(v => v.includes('/shipments?'))).toBe(false);
  await page.getByText('Định nghĩa chỉ số & Tính cập nhật', { exact: true }).click();
  await expect(page.getByText('Chưa được API canonical cung cấp.', { exact: false })).toBeVisible();
});

test('portal selector never lends SYSTEM Admin authority to operations or finance execution', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  await page.locator('.iw-portals>summary').click();
  await expect(page.getByRole('button', { name: /^Carrier Operations/ })).toBeDisabled();
  await expect(page.getByRole('button', { name: /^Carrier Business & Finance/ })).toBeDisabled();
  calls.length = 0; await page.goto(origin + '/ops');
  await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible();
  expect(calls).toEqual(['/api/v1/ops-auth/csrf', '/api/v1/ops-auth/refresh']);
  await page.goto(origin + '/finance');
  await expect(page.getByRole('heading', { name: 'Đăng nhập CSKH', exact: true })).toBeVisible();
  expect(calls.some(v => v.startsWith('/api/v1/support-operations/'))).toBe(false);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});

test('work center keyboard navigation binds selected tab to its panel without granting work or security writes', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/account?tab=profile');
  const tabs = page.getByRole('tablist', { name: 'Công việc và tài khoản' }); const profile = tabs.getByRole('tab', { name: 'Profile', exact: true }); await expect(profile).toHaveAttribute('tabindex', '0');
  await profile.focus(); await profile.press('ArrowRight'); const security = tabs.getByRole('tab', { name: 'MFA & Sessions', exact: true }); await expect(security).toBeFocused(); await expect(security).toHaveAttribute('aria-selected', 'true'); await expect(page.getByRole('tabpanel')).toHaveAttribute('aria-labelledby', 'admin-account-tab-security');
  await security.press('End'); await expect(tabs.getByRole('tab', { name: 'Help', exact: true })).toBeFocused(); await expect(page.getByRole('heading', { name: 'Trợ giúp tài khoản quản trị', exact: true })).toBeVisible();
  await tabs.getByRole('tab', { name: 'Help', exact: true }).press('Home'); await expect(tabs.getByRole('tab', { name: 'My Queue', exact: true })).toBeFocused(); await expect(page.getByRole('heading', { name: 'Chưa có quyền công việc', exact: true })).toBeVisible();
  await tabs.getByRole('tab', { name: 'My Queue', exact: true }).press('ArrowLeft'); await expect(tabs.getByRole('tab', { name: 'Help', exact: true })).toBeFocused();
  expect(calls.some(path => path.startsWith('/api/v1/admin/work-items') || path.startsWith('/api/v1/admin/audit'))).toBe(false);
});
test('ambiguous or unsupported account query never mounts private work data and a selected tab recovers', async ({ page, context }) => {
  const calls = await fixture(context); const policy = '30000000-0000-4000-8000-000000000001';
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ accountId: adminUser.id, realmId: policy, authorityVersion: 'a'.repeat(64), assignments: [{ id: policy, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['application.read', 'task.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] }) }));
  for (const query of ['?tab=queue&tab=profile', '?tab=approvals&actorId=foreign', '?tab=unknown']) { await page.goto(origin + '/admin/account' + query); await expect(page.getByRole('alert')).toContainText('Mục tài khoản không hợp lệ.'); await expect(page.getByRole('region', { name: 'Hộp công việc Merchant' })).toHaveCount(0); }
  expect(calls.some(path => path.startsWith('/api/v1/admin/work-items'))).toBe(false); await page.getByRole('tab', { name: 'Profile', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành', exact: true })).toBeVisible(); await expect(page.getByRole('alert')).toHaveCount(0);
});
test('own account view shows current Backend grants without management or session-list authority', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin/account?tab=profile');
  await expect(page.getByRole('heading', { name: 'Tài khoản & Quyền hiện hành' })).toBeVisible();
  await expect(page.getByText('ADMIN_FINANCE_READ', { exact: true })).toBeVisible();
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(0);
  await expect(page.locator('.iw-account').getByRole('button', { name: /cấp quyền|mời|MFA/i })).toHaveCount(0);
});

test('unknown region and scope query values are not silently treated as authorized filters', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin?regionId=foreign');
  await expect(page.getByRole('alert')).toContainText('Chọn khoảng thời gian hợp lệ');
  expect(calls.some(v => v.startsWith('/api/v1/admin/dashboard?'))).toBe(false);
});

test('mobile drawer backdrop remains clickable outside the sidebar', async ({ page, context }) => {
  await fixture(context); await page.setViewportSize({ width: 390, height: 844 }); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  await page.getByRole('button', { name: 'Mở menu nội bộ', exact: true }).click();
  await expect(page.getByRole('navigation', { name: 'Menu phân hệ' })).toBeVisible();
  await page.getByRole('button', { name: 'Đóng menu nội bộ', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Mở menu nội bộ', exact: true })).toHaveAttribute('aria-expanded', 'false');
  await expect(page.getByRole('button', { name: 'Đóng menu nội bộ', exact: true })).toHaveCount(0);
});

test('skip navigation stays visually clipped until keyboard focus and reaches the main content', async ({ page, context }) => {
  await fixture(context); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  const skip = page.getByRole('link', { name: 'Đến nội dung chính', exact: true });
  await expect(skip).toHaveCSS('clip-path', 'inset(50%)');
  await page.keyboard.press('Tab'); await expect(skip).toBeFocused();
  await expect(skip).toHaveCSS('clip-path', 'none');
  await page.keyboard.press('Enter'); await expect(page.locator('#internal-content')).toBeFocused();
});

test('KPI spark labels use the selected Booking grain rather than claiming daily data for week or month', async ({ page, context }) => {
  await fixture(context); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  await page.getByLabel('Thống kê theo', { exact: true }).selectOption('WEEK');
  await expect(page.getByRole('img', { name: 'Xu hướng vận đơn đã đặt theo tuần Booking', exact: true })).toBeVisible();
  await expect(page.getByRole('img', { name: 'Xu hướng vận đơn đã đặt theo ngày Booking', exact: true })).toHaveCount(0);
  await page.getByLabel('Thống kê theo', { exact: true }).selectOption('MONTH');
  await expect(page.getByRole('img', { name: 'Xu hướng vận đơn đã đặt theo tháng Booking', exact: true })).toBeVisible();
});

test('keyboard tab navigation selects only permitted panels and retains cohort without extra requests', async ({ page, context }) => {
  const calls = await fixture(context, true); await page.goto(origin + '/admin');
  await expect(page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' })).toBeVisible();
  const overview = page.getByRole('tab', { name: 'Tổng quan', exact: true });
  await overview.focus(); await page.keyboard.press('ArrowRight');
  await expect(page.getByRole('tab', { name: 'Operational Risk', exact: true })).toBeFocused();
  await expect(page.getByRole('tabpanel', { name: 'Operational Risk', exact: true })).toBeVisible();
  await page.keyboard.press('ArrowRight');
  await expect(page.getByRole('tab', { name: 'Decisions', exact: true })).toBeFocused();
  await expect(page.getByRole('tabpanel', { name: 'Decisions', exact: true })).toBeVisible();
  await page.keyboard.press('Home'); await expect(overview).toBeFocused();
  await expect(page.getByRole('tabpanel', { name: 'Tổng quan', exact: true })).toBeVisible();
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(1);
  expect(calls.some(v => v.includes('/platform'))).toBe(false);
});

test('masked shipment detail keeps the cohort and returns to the existing list without refreshing KPI', async ({ page, context }) => {
  const calls = await fixture(context); await page.goto(origin + '/admin');
  await page.getByRole('button', { name: 'Vận đơn đã đặt: 3 vận đơn' }).click();
  await expect(page.locator('tbody tr')).toHaveCount(3);
  await page.getByRole('button', { name: /^Xem chi tiết AP-SIM-/ }).first().click();
  await expect(page.getByRole('heading', { name: 'Chi tiết giám sát vận đơn' })).toBeFocused();
  await expect(page.getByRole('columnheader', { name: 'Mã kiện' })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'AP-P-40000000000040008000000000000001', exact: true })).toBeVisible();
  const detail = calls.find(path => path.startsWith('/api/v1/admin/shipments/'))!;
  expect(detail).toContain('snapshotId='); expect(detail).toContain('metric=BOOKINGS');expect(detail).not.toContain('page=');
  await page.getByRole('button', { name: 'Về danh sách vận đơn' }).click();
  await expect(page.getByRole('columnheader', { name: 'Mã vận đơn' })).toBeVisible();
  expect(calls.filter(path => path.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(1);
  expect(calls.filter(path => path.startsWith('/api/v1/admin/dashboard/shipments'))).toHaveLength(1);
});


test('scoped audit shows metadata, preserves domain filters and clears rows on denial', async ({ page, context }) => {
  await fixture(context);const app = '30000000-0000-4000-8000-000000000001', policy = '40000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['audit.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] }) }));
  const actor = '70000000-0000-4000-8000-000000000002';
  const calls: string[] = [];let denied = false;
  let finishRead!: () => void;
  const pending = new Promise<void>(resolve => { finishRead = resolve; });
  await context.route(origin + '/api/v1/admin/audit?**', async route => {
    calls.push(route.request().url());
    if (denied) await pending;
    const pageNumber = Number(new URL(route.request().url()).searchParams.get('page') ?? 0);return route.fulfill({ status: denied ? 403 : 200, contentType: 'application/json', body: JSON.stringify(denied ? { code: 'ACCESS_DENIED' } : { items: Array.from({ length: pageNumber === 0 ? 20 : 1 }, (_, index) => ({ id: app.slice(0, -2) + String(index + 1).padStart(2, '0'), actorId: actor, operation: 'REJECT', targetType: 'APPLICATION', targetId: app, priorVersion: 6, newVersion: 7, revision: 1, policyVersion: '1', reasonCode: index === 0 ? 'INDEPENDENT_REJECTION' : 'ADDITIONAL_REJECTION', occurredAt: new Date().toISOString(), requestId: policy })), page: pageNumber, size: 20, hasNext: pageNumber === 0 }) });
  });
  await page.goto(origin + '/admin/audit');await expect(page.getByRole('heading', { name: 'Lịch sử kiểm toán Merchant', exact: true })).toBeVisible();
  await expect(page.getByRole('cell', { name: 'INDEPENDENT_REJECTION', exact: true })).toBeVisible();
  await page.setViewportSize({ width: 390, height: 844 });
  const audit = page.getByRole('region', { name: 'Sự kiện kiểm toán Merchant' });
  const row = audit.getByRole('row').filter({ hasText: 'INDEPENDENT_REJECTION' });
  const actorDetails = row.getByText('Mã người thực hiện', { exact: true });
  await expect(row.getByText(actor, { exact: true })).toBeHidden();
  await expect(actorDetails).toBeVisible();
  await actorDetails.focus();
  await actorDetails.press('Enter');
  await expect(actorDetails).toBeFocused();
  await expect(row.getByText(actor, { exact: true })).toBeVisible();
  await expect(row.getByText(adminUser.id, { exact: true })).toHaveCount(0);
  await expect(audit.getByRole('link', { name: /Mở nguồn/ })).toHaveCount(0);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: '../../../.demo/spec003-implementation/admin-audit-responsive.png', fullPage: true, animations: 'disabled' });
  expect(new URL(calls[0]).searchParams.get('domain')).toBe('MERCHANT_APPLICATION');expect(calls[0]).not.toContain('actorId=');
  const next = page.getByRole('button', { name: 'Tiếp', exact: true });
  await next.focus();
  await next.press('Enter');
  await expect(page.getByText('Trang 2', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Lịch sử kiểm toán Merchant', exact: true })).toBeFocused();
  expect(new URL(calls.at(-1)!).searchParams.get('page')).toBe('1');
  const refresh = page.getByRole('button', { name: 'Làm mới', exact: true });
  denied = true;
  await refresh.focus();
  const beforeRefresh = calls.length;
  try {
    await refresh.press('Enter');
    await expect(refresh).toHaveAttribute('aria-disabled', 'true');
    await expect(refresh).toBeFocused();
    await expect(refresh).toHaveCSS('cursor', 'default');
    await expect(refresh).toHaveCSS('outline-style', 'solid');
    await expect(refresh).toHaveCSS('outline-width', '3px');
    await expect(refresh).toHaveCSS('outline-color', 'rgb(11, 45, 91)');
    await page.keyboard.press('Enter');
  } finally {
    finishRead();
  }
  await expect(refresh).toHaveAttribute('aria-disabled', 'false');
  expect(calls).toHaveLength(beforeRefresh + 1);
  await expect(refresh).toBeFocused();
  await expect(page.getByRole('alert')).toBeVisible();await expect(page.getByRole('cell', { name: 'INDEPENDENT_REJECTION', exact: true })).toHaveCount(0);
  await expect(audit.getByText(actor, { exact: true })).toHaveCount(0);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});

test('audit rejects a mixed page outside the requested Vietnam day and recovers on refresh', async ({ page, context }) => {
  await fixture(context);
  const target = '40000000-0000-4000-8000-000000000001';
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ json: {
    accountId: adminUser.id, realmId: '20000000-0000-4000-8000-000000000001', authorityVersion: 'a'.repeat(64),
    assignments: [{ id: target, scopeType: 'POLICY', policyId: '30000000-0000-4000-8000-000000000001',
      organizationId: null, permissions: ['audit.read', 'application.read'], version: 1,
      expiresAt: new Date(Date.now() + 3600000).toISOString() }],
  } }));
  const event = { actorId: adminUser.id, operation: 'REJECT', targetType: 'APPLICATION', targetId: target,
    priorVersion: 6, newVersion: 7, revision: 1, policyVersion: '1', reasonCode: 'INDEPENDENT_REJECTION', requestId: target };
  let outside = true;
  await context.route(origin + '/api/v1/admin/audit?**', route => {
    const query = new URL(route.request().url()).searchParams;
    expect(query.get('from')).toBe('2026-11-26T17:00:00.000Z');
    expect(query.get('to')).toBe('2026-11-27T17:00:00.000Z');
    return route.fulfill({ json: { items: [
      { ...event, id: '40000000-0000-4000-8000-000000000002', occurredAt: outside ? '2026-11-27T17:00:00Z' : '2026-11-27T16:59:59.999999Z' },
      { ...event, id: '40000000-0000-4000-8000-000000000003', occurredAt: '2026-11-26T17:00:00Z' },
    ], page: 0, size: 20, hasNext: false } });
  });
  await page.goto(origin + '/admin/audit?from=2026-11-27&to=2026-11-27&targetId=' + target);
  await expect(page.getByRole('heading', { name: 'Lịch sử kiểm toán Merchant' })).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Chưa tải được lịch sử');
  await expect(page.getByRole('cell', { name: 'INDEPENDENT_REJECTION' })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Mở bản ghi nguồn' })).toHaveCount(0);
  outside = false;
  await page.getByRole('button', { name: 'Làm mới', exact: true }).click();
  await expect(page.getByRole('cell', { name: 'INDEPENDENT_REJECTION' })).toHaveCount(2);
  await expect(page.getByRole('link', { name: 'Mở bản ghi nguồn' })).toBeVisible();
});

test('work queue requires both reads on one policy assignment', async ({ page, context }) => {
  await governanceFixture(context);
  const first = '30000000-0000-4000-8000-000000000001', second = '30000000-0000-4000-8000-000000000002';
  const expiresAt = new Date(Date.now() + 3600000).toISOString();
  const assignment = (id: string, permissions: string[]): Assignment => ({
    id, scopeType: 'POLICY', policyId: id, organizationId: null, permissions, version: 1, expiresAt,
  });
  const calls: string[] = [];
  await context.route(origin + '/api/v1/admin/work-items**', route => {
    calls.push(route.request().url());
    return route.fulfill({ json: { items: [], page: 0, size: 20, hasNext: false } });
  });
  let assignments: Assignment[] = [assignment(first, ['task.read']), assignment(second, ['application.read'])];
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({
    json: { accountId: adminUser.id, realmId: '20000000-0000-4000-8000-000000000001', authorityVersion: 'a'.repeat(64), assignments },
  }));
  for (const tab of ['queue', 'approvals']) {
    await page.goto(origin + '/admin/account?tab=' + tab);
    await page.waitForLoadState('networkidle');
    expect(calls).toHaveLength(0);
    await expect(page.getByText('Chưa có quyền công việc', { exact: true })).toBeVisible();
  }
  assignments = [{ ...assignment(first, ['task.read', 'application.read']), scopeType: 'ORGANIZATION', policyId: null, organizationId: second }];
  await page.reload();
  await page.waitForLoadState('networkidle');
  expect(calls).toHaveLength(0);
  await expect(page.getByText('Chưa có quyền công việc', { exact: true })).toBeVisible();
  assignments = [assignment(first, ['task.read', 'application.read'])];
  await page.reload();
  await expect.poll(() => calls.length).toBeGreaterThan(0);
  await expect(page.getByText('Chưa có quyền công việc', { exact: true })).toHaveCount(0);
});

test('assigned work reaches exact application audit and back to its current source without widening the target', async ({ page, context }) => {
  await governanceFixture(context);const app = '40000000-0000-4000-8000-000000000001', policy = '30000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001', now = new Date().toISOString();
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['application.read', 'application.review', 'audit.read', 'task.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] }) }));
  await context.route(origin + '/api/v1/admin/work-items**', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ items: [{ id: policy, kind: 'MERCHANT_REVIEW', applicationId: app, revision: 1, assignmentVersion: 1, createdAt: now, dueAt: null, targetPath: '/admin/merchants/applications?applicationId=' + app, allowedActions: ['BEGIN'] }], page: 0, size: 20, hasNext: false }) }));
  const auditCalls: string[] = [];
  await context.route(origin + '/api/v1/admin/audit?**', route => { auditCalls.push(route.request().url());return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ items: [{ id: policy, actorId: adminUser.id, operation: 'ASSIGN_REVIEWER', targetType: 'APPLICATION', targetId: app, priorVersion: 2, newVersion: 3, revision: 1, policyVersion: '7', reasonCode: 'ASSIGNMENT', occurredAt: now, requestId: realm }], page: 0, size: 20, hasNext: false }) }); });
  await page.goto(origin + '/admin/account?tab=queue');await page.getByRole('link', { name: 'Mở hồ sơ', exact: true }).click();await page.getByRole('link', { name: 'Mở kiểm toán hồ sơ', exact: true }).click();
  await expect(page.getByRole('cell', { name: 'ASSIGNMENT', exact: true })).toBeVisible();expect(new URL(auditCalls[0]).searchParams.get('targetId')).toBe(app);expect(new URL(auditCalls[0]).searchParams.get('domain')).toBe('MERCHANT_APPLICATION');
  await page.getByRole('link', { name: 'Mở bản ghi nguồn', exact: true }).click();await expect(page.getByRole('link', { name: 'Mở kiểm toán hồ sơ', exact: true })).toBeVisible();await page.goBack();await expect(page.getByRole('cell', { name: 'ASSIGNMENT', exact: true })).toBeVisible();
  expect(auditCalls.every(url => new URL(url).searchParams.get('targetId') === app)).toBe(true);expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
});

test('audit invalid route denies before source and audit-only authority never opens source detail links', async ({ page, context }) => {
  await fixture(context);const app = '40000000-0000-4000-8000-000000000001', policy = '30000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001';let reads = 0;
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [{ id: app, scopeType: 'POLICY', policyId: policy, organizationId: null, permissions: ['audit.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] }) }));
  await context.route(origin + '/api/v1/admin/audit?**', route => { reads++;return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ items: [], page: 0, size: 20, hasNext: false }) }); });
  for (const query of ['?domain=OTHER', '?targetId=' + app + '&targetId=' + realm, '?actorId=' + realm, '?page=10001', '?from=2026-02-30']) { await page.goto(origin + '/admin/audit' + query);await expect(page.getByRole('heading', { name: 'Đường dẫn kiểm toán không hợp lệ', exact: true })).toBeVisible(); }expect(reads).toBe(0);
  await page.goto(origin + '/admin/audit?targetId=' + app);await expect(page.getByText('Không có sự kiện trong bộ lọc này.', { exact: true })).toBeVisible();await expect(page.getByRole('link', { name: 'Mở bản ghi nguồn', exact: true })).toHaveCount(0);
});

test('organization audit opens the exact readonly source and malformed source links never read a directory', async ({ page, context }) => {
  await fixture(context);const org = '60000000-0000-4000-8000-000000000001', member = '60000000-0000-4000-8000-000000000002', event = '60000000-0000-4000-8000-000000000003', realm = '20000000-0000-4000-8000-000000000001';const reads: string[] = [];
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [{ id: event, scopeType: 'ORGANIZATION', policyId: null, organizationId: org, permissions: ['org.read', 'audit.read'], version: 1, expiresAt: new Date(Date.now() + 3600000).toISOString() }] }) }));
  await context.route(origin + '/api/v1/admin/audit?**', route => route.fulfill({ contentType: 'application/json', body: JSON.stringify({ items: [{ id: event, actorId: adminUser.id, operation: 'SUSPEND', targetType: 'ORGANIZATION', targetId: org, priorVersion: 1, newVersion: 2, revision: null, policyVersion: '1', reasonCode: 'SUSPEND', occurredAt: new Date().toISOString(), requestId: member }], page: 0, size: 20, hasNext: false }) }));
  await context.route(origin + '/api/v1/admin/merchant-organizations**', route => { reads.push(new URL(route.request().url()).pathname);return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ id: org, displayName: 'Synthetic source organization', state: 'SUSPENDED', admissionOrigin: 'LOCAL_OPERATOR_PROVISIONED', version: 2, initialOwnerMembershipId: member, activation: null, membershipCounts: { OWNER: { ACTIVE: 1 } }, allowedActions: [] }) }); });
  await page.goto(origin + '/admin/audit?domain=MERCHANT_ORGANIZATION&targetId=' + org);await page.getByRole('link', { name: 'Mở bản ghi nguồn', exact: true }).click();await expect(page.getByRole('heading', { name: 'Synthetic source organization', exact: true })).toBeVisible();expect(reads).toEqual(['/api/v1/admin/merchant-organizations/' + org]);
  await expect(page.getByRole('button', { name: /Xác thực &/ })).toHaveCount(0);
  await page.goto(origin + '/admin/merchants/organizations?organizationId=' + org + '&actorId=' + member);await expect(page.getByRole('heading', { name: 'Đường dẫn tổ chức không hợp lệ', exact: true })).toBeVisible();expect(reads).toHaveLength(1);
});

for (const version of ['v1', 'v2']) {
  for (const width of [390, 1280]) {
    test(`Network overview ${version} at ${width}px reads scoped sites, filters and drops revoked details`, async ({ page, context }) => {
      await page.setViewportSize({ width, height: 860 });
      const calls = await fixture(context);
      if (version === 'v2') await networkV2(context);
      const site = { id: '20000000-0000-4000-8000-000000000011', code: 'HUB-A', name: 'Trung tâm thử nghiệm',
        type: 'HUB', state: 'ACTIVE', version: 2, locationText: 'Địa điểm A', areaCode: 'SIM-A',
        timezone: 'Asia/Ho_Chi_Minh', capabilities: ['SITE_READ'], provenance: 'SIMULATION', outgoing: [] };
      const queries: string[] = [];
      let revoke = false;
      await context.route(origin + '/api/v1/admin/carrier-sites**', route => {
        const url = new URL(route.request().url());
        expect(route.request().method()).toBe('GET');
        if (url.pathname.endsWith('/' + site.id)) return revoke
          ? route.fulfill({ status: 403, json: { code: 'ACCESS_DENIED' } })
          : route.fulfill({ json: site });
        queries.push(url.search);
        return route.fulfill({ json: { items: [site], total: 1, page: 0, size: 20 } });
      });
      await page.goto(origin + '/admin?tab=network');
      const panel = page.getByRole('tabpanel', { name: 'Network & SLA' });
      await expect(panel.getByRole('button', { name: 'Xem HUB-A' })).toBeVisible();
      await expect(panel.getByText(/mô phỏng/i).first()).toBeVisible();
      await expect(panel.locator('[data-state="UNAVAILABLE"]')).toContainText('Chưa có chính sách SLA');
      await expect(panel.getByRole('button', { name: 'Hôm nay' })).toHaveCount(0);
      await expect(panel.getByRole('region', { name: 'Cấu hình và lịch sử mạng lưới' })).toHaveCount(0);
      await expect(panel.getByRole('link', { name: 'Mở danh mục mạng lưới' })).toHaveAttribute('href', '/admin/network');
      await panel.getByLabel('Loại điểm').selectOption('HUB');
      await panel.getByRole('button', { name: 'Áp dụng' }).click();
      await expect.poll(() => queries.length).toBe(2);
      expect(new URLSearchParams(queries[1]).get('type')).toBe('HUB');
      await panel.getByRole('button', { name: 'Xem HUB-A' }).click();
      await expect(panel.getByText(/Địa điểm A/)).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1)).toBe(true);
      revoke = true;
      await panel.getByRole('button', { name: 'Xem HUB-A' }).click();
      await expect(panel.getByRole('alert')).toContainText('Quyền đọc mạng lưới');
      await expect(panel.getByText(/Địa điểm A|HUB-A/)).toHaveCount(0);
      expect(calls.filter(path => /^\/api\/v1\/admin\/dashboard(?:\?|$|\/platform)/.test(path))).toEqual([]);
    });
  }
  test(`Network overview ${version} refuses a direct URL without network permission`, async ({ page, context }) => {
    const calls = await fixture(context, true);
    if (version === 'v2') await networkV2(context);
    await page.goto(origin + '/admin?tab=network');
    await expect(page.getByText(version === 'v2' ? /Không thể mở mục này/ : /Tab chưa được cấp quyền/)).toBeVisible();
    await expect(page.getByRole('tab', { name: 'Network & SLA' })).toHaveCount(0);
    expect(calls.filter(path => path.includes('carrier-sites') || path.split('?')[0] === '/api/v1/admin/dashboard')).toEqual([]);
  });
}

async function networkV2(context: BrowserContext) {
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({
    json: { accountId: adminUser.id, realmId: '20000000-0000-4000-8000-000000000001', authorityVersion: 'a'.repeat(64), assignments: [] },
  }));
}

for (const version of ['v1', 'v2']) {
  test(`Platform Health tab ${version} works during an aggregate outage and rejects unrelated selectors`, async ({ page, context }) => {
    const calls = await fixture(context);
    if (version === 'v2') await networkV2(context);
    let aggregates = 0;
    await context.route(/\/api\/v1\/admin\/dashboard(?:\?.*)?$/, route => {
      aggregates++;
      return route.fulfill({ status: 503, json: { code: 'SOURCE_UNAVAILABLE' } });
    });
    const health = () => calls.filter(path => path.endsWith('/dashboard/platform'));
    await page.goto(origin + '/admin?tab=platform');
    const panel = page.getByRole('tabpanel', { name: 'Platform Health' });
    await expect(panel.getByText('Đang phản hồi', { exact: true })).toBeVisible();
    await expect(panel.getByRole('button', { name: 'Hôm nay' })).toHaveCount(0);
    await expect(panel.getByRole('button', { name: 'Kiểm tra lại dịch vụ' })).toBeVisible();
    expect(health()).toHaveLength(1);
    expect(aggregates).toBe(0);

    await page.goto(origin + '/admin?tab=platform&metric=BOOKINGS');
    await expect(page.getByRole('alert')).toContainText('Bộ lọc tình trạng dịch vụ không hợp lệ');
    expect(health()).toHaveLength(1);
    expect(aggregates).toBe(0);
    await page.getByRole('tab', { name: 'Tổng quan', exact: true }).click();
    await expect.poll(() => aggregates).toBe(1);
    await page.getByRole('tab', { name: 'Platform Health', exact: true }).click();
    await expect(panel.getByText('Đang phản hồi', { exact: true })).toBeVisible();
    await expect(page).toHaveURL(origin + '/admin?tab=platform');
    expect(aggregates).toBe(1);
  });
}

test('incomplete shipment list stays hidden until a matching refresh', async ({ page, context }) => {
  const calls = await fixture(context, false, false, false, true);
  await page.goto(origin + '/admin');
  await page.getByRole('button', { name: 'Chờ bàn giao: 2 vận đơn' }).click();
  const error = page.getByRole('alert');
  await expect(error).toContainText('Chưa tải được dữ liệu');
  await expect(page.getByRole('table')).toHaveCount(0);
  await error.getByRole('button', { name: 'Làm mới số liệu' }).click();
  await expect(page.locator('tbody tr')).toHaveCount(2);
  expect(calls.filter(v => v.startsWith('/api/v1/admin/dashboard?'))).toHaveLength(2);
});

test('audit source links never borrow read access from another organization', async ({ page, context }) => {
  await fixture(context);
  const a = '60000000-0000-4000-8000-000000000001', b = '60000000-0000-4000-8000-000000000002';
  const realm = '20000000-0000-4000-8000-000000000001';
  const expiresAt = new Date(Date.now() + 3600000).toISOString();
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({ json: {
    accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: [
      { id: a, scopeType: 'ORGANIZATION', policyId: null, organizationId: a, permissions: ['audit.read'], version: 1, expiresAt },
      { id: b, scopeType: 'ORGANIZATION', policyId: null, organizationId: b, permissions: ['audit.read', 'org.read'], version: 1, expiresAt },
    ],
  } }));
  const calls: string[] = [];
  await context.route(origin + '/api/v1/admin/audit?**', route => {
    const domain = new URL(route.request().url()).searchParams.get('domain');
    calls.push(domain ?? '');
    return route.fulfill({ json: {
      items: [a, b].map(targetId => ({ id: targetId, actorId: adminUser.id, operation: 'SUSPEND', targetType: 'ORGANIZATION',
        targetId, priorVersion: 1, newVersion: 2, revision: null, policyVersion: '1', reasonCode: 'SUSPEND',
        occurredAt: new Date().toISOString(), requestId: realm })), page: 0, size: 20, hasNext: false,
    } });
  });
  await page.goto(origin + '/admin/audit');
  await expect(page.locator('#audit-domain')).toHaveValue('MERCHANT_ORGANIZATION');
  await expect(page.locator('#audit-domain option')).toHaveCount(1);

  const rows = page.getByRole('region', { name: 'Sự kiện kiểm toán Merchant' }).locator('tbody tr');
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: b }).getByRole('link')).toHaveAttribute('href', '/admin/merchants/organizations?organizationId=' + b);
  expect(await rows.filter({ hasText: a }).getByRole('link').count()).toBe(0);
  expect(calls).toEqual(['MERCHANT_ORGANIZATION']);
  for (const query of ['domain=MERCHANT_APPLICATION', 'targetId=' + a]) {
    await page.goto(origin + '/admin/audit?' + query);
    await expect(page.getByRole('link', { name: 'Xem lịch sử tổ chức' })).toBeVisible();
    await expect(rows).toHaveCount(0);
  }
  expect(calls).toEqual(['MERCHANT_ORGANIZATION']);
  await page.getByRole('link', { name: 'Xem lịch sử tổ chức' }).click();
  await expect(rows).toHaveCount(2);
  expect(calls).toEqual(['MERCHANT_ORGANIZATION', 'MERCHANT_ORGANIZATION']);
});

async function dashboardV2Rows(context: BrowserContext, rejectList?: () => Promise<403 | 409 | undefined>) {
  const calls = await fixture(context);
  await networkV2(context);
  const report = adminV2Report();
  const { schemaVersion, resourceScopeVersion, query } = report;
  const legacy = adminReport(query);
  const contentType = 'application/vnd.argopost.admin-dashboard.v2+json';
  await context.route(origin + '/api/v1/admin/dashboard**', async route => {
    if (route.request().headers().accept !== contentType) return route.fallback();
    const url = new URL(route.request().url());
    let data: unknown = report;
    if (url.pathname.endsWith('/context')) data = { ...adminContext(), schemaVersion, resourceScopeVersion, resourceScopes: [] };
    if (url.pathname.endsWith('/shipments')) {
      const status = await rejectList?.();
      if (status) return route.fulfill({ status, json: { code: status === 403 ? 'ACCESS_DENIED' : 'SNAPSHOT_EXPIRED', message: 'Request rejected.' } });
      const metric = url.searchParams.get('metric') as MetricKey;
      data = { ...adminRows(legacy, metric), schemaVersion, resourceScopeVersion, metricMetadata: report.metricMetadata.filter(m => m.metricKey === metric) };
    }
    return route.fulfill({ contentType, body: JSON.stringify(data) });
  });
  return { calls, query };
}

test('Dashboard v2 keeps the selected shipment metric through detail verification', async ({ page, context }) => {
  const { calls, query } = await dashboardV2Rows(context);
  for (const metric of ['WAITING_HANDOVER', 'ACCEPTED'] as const) {
    await page.goto(origin + '/admin?from=' + query.from + '&to=' + query.to + '&metric=' + metric);
    const panel = page.getByRole('region', { name: 'Dashboard v2' });
    const details = panel.getByRole('button', { name: 'Chi tiết', exact: true });
    await expect(details).toHaveCount(metric === 'WAITING_HANDOVER' ? 2 : 1);
    const request = page.waitForRequest(r => new URL(r.url()).pathname.startsWith('/api/v1/admin/shipments/'));
    await details.first().click();
    const params = new URL((await request).url()).searchParams;
    expect(params.get('metric')).toBe(metric);
    expect(params.get('from')).toBe(query.from);
    expect(params.get('to')).toBe(query.to);
    await expect(panel.getByText('Số kiện', { exact: true })).toBeVisible();
  }
  expect(calls.filter(path => path.startsWith('/api/v1/admin/shipments/'))).toHaveLength(2);
});

test('Dashboard v2 retries the same shipment after detail verification fails without replacing the KPI list', async ({ page, context }) => {
  const { calls, query } = await dashboardV2Rows(context);
  let checks = 0;
  await context.route(url => url.origin === origin && url.pathname === '/api/v1/admin/dashboard', route => {
    if (route.request().headers().accept === 'application/vnd.argopost.admin-dashboard.v2+json' || ++checks > 1) return route.fallback();
    return route.fulfill({ status: 503, json: { code: 'SERVICE_UNAVAILABLE', message: 'Request rejected.' } });
  });
  await page.goto(origin + '/admin?from=' + query.from + '&to=' + query.to + '&metric=WAITING_HANDOVER');
  const panel = page.getByRole('region', { name: 'Dashboard v2' });
  const details = panel.getByRole('button', { name: 'Chi tiết', exact: true });
  await expect(details).toHaveCount(2);
  const first = details.first();
  await first.click();
  await expect(panel.getByRole('alert')).toContainText('Vui lòng thử lại');
  expect(calls.some(path => path.startsWith('/api/v1/admin/shipments/'))).toBe(false);
  await first.click();
  await expect(panel.getByText('Số kiện', { exact: true })).toBeVisible();
  await expect(panel.getByRole('alert')).toHaveCount(0);
  expect(checks).toBe(2);
  expect(calls.filter(path => path.startsWith('/api/v1/admin/shipments/'))).toHaveLength(1);
  await expect(details).toHaveCount(2);
});

for (const status of [403, 409]) test(`Dashboard v2 clears shipment rows on ${status} during detail verification until refreshed`, async ({ page, context }) => {
  const { calls, query } = await dashboardV2Rows(context);
  let checks = 0;
  await context.route(url => url.origin === origin && url.pathname === '/api/v1/admin/dashboard', route => {
    if (route.request().headers().accept === 'application/vnd.argopost.admin-dashboard.v2+json' || ++checks > 1) return route.fallback();
    return route.fulfill({ status, json: { code: status === 403 ? 'ACCESS_DENIED' : 'SNAPSHOT_EXPIRED', message: 'Request rejected.' } });
  });
  const url = origin + '/admin?from=' + query.from + '&to=' + query.to + '&metric=WAITING_HANDOVER';
  await page.goto(url);
  const panel = page.getByRole('region', { name: 'Dashboard v2' });
  const details = panel.getByRole('button', { name: 'Chi tiết', exact: true });
  await expect(details).toHaveCount(2);
  await details.first().click();
  await expect(panel.getByRole('alert')).toContainText(status === 403 ? 'Quyền hiện tại' : 'phạm vi đã thay đổi');
  await expect(details).toHaveCount(0);
  await expect(panel.getByRole('columnheader', { name: 'Mã vận đơn', exact: true })).toHaveCount(0);
  await expect(panel.locator('.ap-v2-kpis')).toHaveCount(0);
  expect(calls.some(path => path.startsWith('/api/v1/admin/shipments/'))).toBe(false);
  await panel.getByRole('button', { name: 'Làm mới số liệu', exact: true }).click();
  await expect(details).toHaveCount(2);
  await expect(panel.getByRole('alert')).toHaveCount(0);
  await expect(page).toHaveURL(url);
  await details.first().click();
  await expect(panel.getByText('Số kiện', { exact: true })).toBeVisible();
  expect(checks).toBe(2);
});


for (const status of [403, 409] as const) test(`Dashboard v2 hides prior shipments during list verification and drops totals on ${status}`, async ({ page, context }) => {
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  let loads = 0;
  const { query } = await dashboardV2Rows(context, async () => {
    if (++loads !== 2) return;
    await gate;
    return status;
  });
  await page.goto(origin + '/admin?from=' + query.from + '&to=' + query.to + '&metric=WAITING_HANDOVER');
  const panel = page.getByRole('region', { name: 'Dashboard v2' });
  const details = panel.getByRole('button', { name: 'Chi tiết', exact: true });
  await expect(details).toHaveCount(2);
  await expect(panel.getByText(/^AP-SIM-/)).toHaveCount(2);
  await panel.getByRole('button', { name: 'Đóng danh sách' }).click();
  await expect(details).toHaveCount(0);
  try {
    await panel.locator('.ap-v2-kpi').filter({ hasText: 'Chờ bàn giao' }).click();
    await expect.poll(() => loads).toBe(2);
    await expect(panel.getByText('Đang đối chiếu snapshot…')).toBeVisible();
    expect(await details.count()).toBe(0);
    await expect(panel.getByText(/^AP-SIM-/)).toHaveCount(0);
  } finally { release(); }
  await expect(panel.getByRole('alert')).toContainText(status === 403 ? 'Quyền hiện tại' : 'phạm vi đã thay đổi');
  await expect(panel.getByText(/^AP-SIM-/)).toHaveCount(0);
  await expect(details).toHaveCount(0);
  await expect(panel.locator('.ap-v2-kpis')).toHaveCount(0);
  await expect(panel.locator('.ap-v2-cohort')).toHaveCount(0);
  await panel.getByRole('button', { name: 'Làm mới số liệu', exact: true }).click();
  await expect(panel.getByRole('alert')).toHaveCount(0);
  await expect(details).toHaveCount(2);
  await expect(panel.getByText(/^AP-SIM-/)).toHaveCount(2);
  expect(loads).toBe(3);
});

test('Dashboard v2 rejects an unknown metric without rendering a property or requesting shipments', async ({ page, context }) => {
  let shipments = 0;
  const { query } = await dashboardV2Rows(context, async () => { shipments++; return false; });
  await page.goto(origin + '/admin?from=' + query.from + '&to=' + query.to + '&metric=__proto__');
  const panel = page.getByRole('region', { name: 'Dashboard v2' });
  await expect(panel.getByRole('alert')).toContainText('Chỉ số hoặc trang không hợp lệ');
  await panel.getByRole('button', { name: 'Đóng danh sách' }).click();
  await expect(panel.getByRole('alert')).toHaveCount(0);
  expect(shipments).toBe(0);
});

for (const retained of [false, true]) test('audit clears expired policy rows ' + (retained ? 'and reloads under remaining access' : 'when the last grant ends'), async ({ page, context }) => {
  await fixture(context);
  const start = Date.now(), eventId = '40000000-0000-4000-8000-000000000001';
  await page.clock.install({ time: new Date(start) });
  const grant = (n: number, seconds: number) => ({
    id: '50000000-0000-4000-8000-00000000000' + n, scopeType: 'POLICY',
    policyId: '30000000-0000-4000-8000-00000000000' + n, organizationId: null,
    permissions: ['audit.read'], version: 1, expiresAt: new Date(start + seconds * 1000).toISOString(),
  });
  const realm = '20000000-0000-4000-8000-000000000001';
  const grants = [grant(1, 60), ...(retained ? [grant(2, 3600)] : [])];
  const event = { id: eventId, actorId: adminUser.id, operation: 'ASSIGN_REVIEWER', targetType: 'APPLICATION',
    targetId: '60000000-0000-4000-8000-000000000001', priorVersion: 2, newVersion: 3, revision: 1,
    policyVersion: '7', reasonCode: 'ASSIGNMENT', occurredAt: new Date(start).toISOString(), requestId: realm };
  let reads = 0;
  await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({
    json: { accountId: adminUser.id, realmId: realm, authorityVersion: 'a'.repeat(64), assignments: grants },
  }));
  await context.route(origin + '/api/v1/admin/audit?**', route => route.fulfill({
    json: { items: ++reads === 1 ? [event] : [], page: 0, size: 20, hasNext: false },
  }));
  await page.goto(origin + '/admin/audit');
  const row = page.getByRole('cell', { name: 'ASSIGNMENT', exact: true });
  await expect(row).toBeVisible();
  await page.clock.fastForward(61000);
  await expect(row).toHaveCount(0);
  if (retained) await expect(page.getByText('Không có sự kiện trong bộ lọc này.', { exact: true })).toBeVisible();
  else await expect(page.getByRole('region', { name: 'Sự kiện kiểm toán Merchant' })).toHaveCount(0);
  expect(reads).toBe(retained ? 2 : 1);
});

for (const view of ['approvals', 'decisions']) for (const retained of [false, true]) {
  test('work queue drops expired policy rows on ' + view + (retained ? ' and reloads remaining policies' : ' when the last grant ends'), async ({ page, context }) => {
    const dashboard = view === 'decisions' ? await dashboardV2Rows(context) : null;
    if (!dashboard) await governanceFixture(context);
    const start = Date.now();
    await page.clock.install({ time: new Date(start) });
    const assignment = (n: number, seconds: number): Assignment => ({
      id: '50000000-0000-4000-8000-00000000000' + n, scopeType: 'POLICY',
      policyId: '30000000-0000-4000-8000-00000000000' + n, organizationId: null,
      permissions: ['task.read', 'application.read'], version: 1, expiresAt: new Date(start + seconds * 1000).toISOString(),
    });
    const assignments = [assignment(1, 60)];
    if (retained) assignments.push(assignment(2, 3600));
    await context.route(origin + '/api/v1/admin/merchant-governance/context', route => route.fulfill({
      json: { accountId: adminUser.id, realmId: '20000000-0000-4000-8000-000000000001', authorityVersion: 'a'.repeat(64), assignments },
    }));
    let reads = 0;
    const applicationId = '40000000-0000-4000-8000-000000000001';
    const item = { id: assignments[0].id, kind: 'MERCHANT_DECISION', applicationId, revision: 1, assignmentVersion: 1,
      createdAt: new Date(start).toISOString(), dueAt: null, targetPath: '/admin/merchants/applications?applicationId=' + applicationId, allowedActions: ['APPROVE', 'REJECT'] };
    await context.route(origin + '/api/v1/admin/work-items**', route => route.fulfill({
      json: { items: ++reads === 1 ? [item] : [], page: 0, size: 20, hasNext: false },
    }));
    if (dashboard) {
      const { schemaVersion, resourceScopeVersion } = adminV2Report();
      const contentType = 'application/vnd.argopost.admin-dashboard.v2+json';
      // Even when context still lists both policies, local expiration must drop the stale queue.
      await context.route(origin + '/api/v1/admin/dashboard/context', route => {
        if (route.request().headers().accept !== contentType) return route.fallback();
        const resourceScopes = assignments.map(a => ({ kind: 'MERCHANT_POLICY', id: a.policyId, capabilities: a.permissions, version: resourceScopeVersion }));
        return route.fulfill({ contentType, body: JSON.stringify({ ...adminContext(), schemaVersion, resourceScopeVersion, resourceScopes }) });
      });
      await page.goto(origin + '/admin?tab=decisions&from=' + dashboard.query.from + '&to=' + dashboard.query.to);
    } else await page.goto(origin + '/admin/account?tab=approvals');
    await expect(page.locator('tbody')).toContainText(applicationId);
    await page.clock.fastForward(61000);
    await expect(page.locator('tbody').filter({ hasText: applicationId })).toHaveCount(0);
    if (retained) await expect.poll(() => reads).toBe(2);
    else await expect(page.getByText(/^Chưa có quyền công việc/)).toBeVisible();
    expect(reads).toBe(retained ? 2 : 1);
  });
}
