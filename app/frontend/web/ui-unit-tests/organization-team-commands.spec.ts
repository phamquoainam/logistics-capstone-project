import { test, expect } from '@playwright/test';
import type { BrowserContext } from '@playwright/test';
import { businessToolsFixture, toolsId } from './support/business-tools-fixture';
import { businessContextsFixture, organizationA } from './support/business-fixture';
import type { BusinessPermission } from '../src/customer/business-data';
import { facilityFixture, siteId } from './support/merchant-facility-fixture';
import { teamCapabilities } from '../src/customer/organization-team';
async function fixture(context: BrowserContext, permissions: BusinessPermission[], role: 'OWNER' | 'MANAGER' = 'OWNER') {
  await businessToolsFixture(context);
  await context.route('**/api/v1/customer/business-contexts', route => route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ schemaVersion: 'BUSINESS_CONTEXTS_V1', items: [{ ...businessContextsFixture[0], role, permissions }] }) }));
}
test('Finance invitation offers only Owner-held explicit Organization reads after server opt-in', async ({ page, context }) => {
  await fixture(context, ['dashboard.read', 'shipment.draft.read', 'dashboard.finance.read', 'shipment.finance.read', 'team.invite']);
  await context.route('**/api/v1/customer/business-contexts', route => route.fulfill({ contentType: 'application/json',
    headers: { 'Cache-Control': 'no-store' },
    body: JSON.stringify({ schemaVersion: 'BUSINESS_CONTEXTS_V1', items: [{ ...businessContextsFixture[0], role: 'OWNER',
      permissions: ['dashboard.read', 'shipment.draft.read', 'dashboard.finance.read', 'shipment.finance.read', 'cod.statement.read', 'team.invite'] }] }) }));
  let enabled = false; const calls: { grants: { permission: string; scope: string; facilityId: null }[] }[] = [];
  await context.route('**/team/role-templates', route => route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({
    items: ['OWNER', 'MANAGER', 'OPERATOR'].map(role => ({ role, version: 1,
      allowedPermissions: role !== 'MANAGER' && enabled ? ['dashboard.read', 'cod.statement.read'] : ['dashboard.read'] })),
  }) }));
  await context.route('**/team/invitations**', route => {
    const request = route.request(), body = request.postDataJSON();
    if (new URL(request.url()).pathname.endsWith('/search')) return route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ items: [], page: body.page, size: body.size, hasNext: false }) });
    calls.push(body);
    return route.fulfill({ status: 201, contentType: 'application/json', headers: { ETag: '"v1"', 'Cache-Control': 'no-store' }, body: JSON.stringify({
      id: toolsId(912), maskedEmail: 's***@example.invalid', role: 'OPERATOR', grants: body.grants, state: 'PENDING', version: 1,
      createdAt: new Date().toISOString(), expiresAt: new Date(Date.now() + 259200000).toISOString(), deliveryState: 'QUEUED',
    }) });
  });
  await page.goto('/merchant/' + organizationA + '/team');
  const panel = page.getByRole('region', { name: 'Lời mời thành viên', exact: true });
  await panel.getByText('Quyền được mời (1)', { exact: true }).click();
  await expect(panel.getByLabel('Xem sao kê COD của doanh nghiệp', { exact: true })).toHaveCount(0);
  enabled = true; await page.reload();
  await panel.getByText('Quyền được mời (1)', { exact: true }).click();
  await expect(panel.getByLabel('Xem sao kê COD của doanh nghiệp', { exact: true })).toBeVisible();
  await expect(panel.getByLabel('Xem sao kê COD của doanh nghiệp', { exact: true })).not.toBeChecked();
  for (const permission of ['shipment.draft.read', 'dashboard.finance.read', 'shipment.finance.read', 'cod.statement.read'] as const)
    await panel.getByLabel(teamCapabilities[permission].label, { exact: true }).check();
  await panel.getByLabel('Email người nhận', { exact: true }).fill('synthetic@example.invalid');
  await panel.getByLabel('Lý do quản trị', { exact: true }).fill('Explicit Finance reader');
  await panel.getByRole('button', { name: 'Gửi lời mời', exact: true }).click();
  await expect(panel.getByRole('status').filter({ hasText: 'Đã lưu lời mời' })).toBeVisible();
  expect(calls).toHaveLength(1);
  expect(calls[0].grants.map(g => g.permission).sort()).toEqual(['dashboard.read', 'shipment.draft.read', 'dashboard.finance.read', 'shipment.finance.read', 'cod.statement.read'].sort());
  expect(calls[0].grants.every(g => g.scope === 'ORGANIZATION' && g.facilityId === null)).toBe(true);
  await panel.getByRole('combobox', { name: 'Vai trò được mời', exact: true }).selectOption('MANAGER');
  await expect(panel.getByLabel('Xem sao kê COD của doanh nghiệp', { exact: true })).toHaveCount(0);
});
test('invite lost response reuses exact command and only explicit operational grants', async ({ page, context }) => {
  await fixture(context, ['dashboard.read', 'team.invite']);
  const calls: { key?: string; body: unknown }[] = []; let invitation: unknown;
  await context.route('**/team/invitations**', async route => {
    const req = route.request(), data = req.postDataJSON(), search = new URL(req.url()).pathname.endsWith('/search');
    const reply = (body: unknown, status = 200) => route.fulfill({ status, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ETag: '"v1"' }, body: JSON.stringify(body) });
    if (search) return reply({ items: invitation ? [invitation] : [], page: data.page, size: data.size, hasNext: false });
    calls.push({ key: req.headers()['idempotency-key'], body: data });
    invitation = { id: toolsId(901), maskedEmail: 's***@example.invalid', role: 'OPERATOR', grants: data.grants, state: 'PENDING', version: 1, createdAt: new Date().toISOString(), expiresAt: new Date(Date.now() + 259200000).toISOString(), deliveryState: 'QUEUED' };
    if (calls.length === 1) return route.abort('connectionfailed'); return reply(invitation, 201);
  });
  await page.goto('/merchant/' + organizationA + '/team'); const panel = page.getByRole('region', { name: 'Lời mời thành viên', exact: true });
  await panel.getByLabel('Email người nhận', { exact: true }).fill('synthetic@example.invalid'); await panel.getByLabel('Lý do quản trị', { exact: true }).fill('Synthetic controlled invite');
  await panel.getByRole('button', { name: 'Gửi lời mời', exact: true }).click(); await expect(panel.getByLabel('Email người nhận', { exact: true })).toBeDisabled();
  await panel.getByRole('button', { name: 'Gửi lại đúng yêu cầu', exact: true }).click(); await expect(panel.getByRole('status').filter({ hasText: 'Đã lưu lời mời' })).toBeVisible();
  expect(calls).toHaveLength(2); expect(calls[1]).toEqual(calls[0]); expect(calls[0].body).toMatchObject({ grants: [{ permission: 'dashboard.read', scope: 'ORGANIZATION', facilityId: null }] });
  await expect(panel).toContainText('s***@example.invalid'); await expect(panel).not.toContainText('synthetic@example.invalid');
});
test('Manager invitation cannot choose Manager or finance and never sees membership admin actions', async ({ page, context }) => {
  await fixture(context, ['dashboard.read', 'team.invite', 'shipment.draft.read'], 'MANAGER');
  await context.route('**/team/invitations/search', route => route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ items: [], page: 0, size: 20, hasNext: false }) }));
  await page.goto('/merchant/' + organizationA + '/team'); const panel = page.getByRole('region', { name: 'Lời mời thành viên', exact: true });
  await expect(panel.getByRole('combobox', { name: 'Vai trò được mời', exact: true }).locator('option')).toHaveCount(1); await panel.locator('summary').click();
  await expect(panel.getByRole('checkbox', { name: /tài chính|Team/i })).toHaveCount(0); await expect(page.getByRole('button', { name: 'Tạm khóa Membership', exact: true })).toHaveCount(0);
});
test('sensitive lost response keeps consumed proof and old ETag without repeating password verification', async ({ page, context }) => {
  await fixture(context, ['dashboard.read', 'team.read', 'team.membership.manage']);
  const member = { membershipId: toolsId(902), displayName: 'Synthetic Operator', role: 'OPERATOR', state: 'ACTIVE', authorityVersion: 1, version: 1, createdAt: '2026-11-17T00:00:00Z', updatedAt: '2026-11-17T00:00:00Z' };
  const grants = [{ permission: 'dashboard.read', scope: 'ORGANIZATION', facilityId: null }]; let reauth = 0; const writes: { body: unknown; key?: string; etag?: string }[] = [];
  await context.route('**/api/v1/customer-auth/reauthentication', route => { reauth++; return route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ proofId: toolsId(903), expiresAt: new Date(Date.now() + 900000).toISOString() }) }); });
  await context.route('**/team/**', async route => {
    const req = route.request(), path = new URL(req.url()).pathname;
    if (path.endsWith('/suspend')) { writes.push({ body: req.postDataJSON(), key: req.headers()['idempotency-key'], etag: req.headers()['if-match'] }); member.state = 'SUSPENDED'; member.version = 2; member.authorityVersion = 2; if (writes.length === 1) return route.abort('connectionfailed'); }
    const body = path.endsWith('/search') ? { items: [member], page: 0, size: 20, hasNext: false } : { ...member, grants };
    return route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ETag: '"v' + member.version + '"' }, body: JSON.stringify(body) });
  });
  await page.goto('/merchant/' + organizationA + '/team'); await page.getByRole('button', { name: 'Xem quyền của Synthetic Operator', exact: true }).click();
  await page.getByRole('button', { name: 'Tạm khóa Membership', exact: true }).click(); await page.getByLabel('Lý do thay đổi', { exact: true }).fill('Synthetic offboarding'); await page.getByLabel('Mật khẩu hiện tại', { exact: true }).fill('Synthetic-test-only-password-2026');
  await page.getByRole('button', { name: 'Xác nhận thay đổi', exact: true }).click(); await page.getByRole('button', { name: 'Kiểm tra lại đúng yêu cầu', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Mở lại Membership', exact: true })).toBeVisible(); expect(reauth).toBe(1); expect(writes).toHaveLength(2); expect(writes[1]).toEqual(writes[0]); expect(writes[0].etag).toBe('"v1"');
  expect(JSON.stringify(writes)).not.toContain('Synthetic-test-only-password-2026');
  const openingRow = page.getByRole('row').filter({ hasText: 'Synthetic Operator' });
  await expect(openingRow).toContainText('Tạm khóa');
  const detail = page.getByRole('region', { name: 'Quyền thành viên', exact: true });
  await detail.getByRole('button', { name: 'Đóng chi tiết', exact: true }).click();
  await expect(detail).toHaveCount(0);
  await expect(openingRow.getByRole('button', { name: 'Xem quyền của Synthetic Operator', exact: true })).toBeFocused();
});
test('audit-only grant displays current history without granting directory or administration', async ({ page, context }) => {
  await fixture(context, ['dashboard.read', 'team.audit.read']); let denied = false;
  await context.route('**/team/audit/search', route => {
    const q = route.request().postDataJSON();
    return route.fulfill({ status: denied ? 403 : 200, contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify(denied ? { code: 'AUTHORITY_REQUIRED' } : { items: q.operation ? [] : [{ id: toolsId(910), actorMembershipId: toolsId(911), targetMembershipId: null, operation: 'INVITE', reason: 'Synthetic audited invitation', occurredAt: new Date(Date.parse(q.from) + 3600000).toISOString() }], page: q.page, size: q.size, hasNext: false }) });
  });
  await page.goto('/merchant/' + organizationA + '/team'); const panel = page.getByRole('region', { name: 'Lịch sử quản trị nhân sự', exact: true }); await expect(panel).toContainText('Synthetic audited invitation');
  await expect(page.getByRole('region', { name: 'Danh sách thành viên', exact: true })).toHaveCount(0); await expect(page.getByRole('region', { name: 'Lời mời thành viên', exact: true })).toHaveCount(0);
  denied = true; await panel.getByRole('button', { name: 'Lọc lịch sử', exact: true }).click(); await expect(panel.getByRole('alert')).toContainText('quyền xem đã thay đổi'); await expect(panel).not.toContainText('Synthetic audited invitation');
});
test('Warehouse invitation uses only current self scopes and validates read dependencies without broadening', async ({ page, context }) => {
  await fixture(context, ['dashboard.read', 'team.read', 'team.invite'], 'MANAGER'); const writes: unknown[] = [];
  await context.route('**/facilities?**', route => route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store' }, body: JSON.stringify({ items: [facilityFixture()], page: 0, size: 20, hasNext: false }) }));
  await context.route('**/team/members/**', route => {
    const body = new URL(route.request().url()).pathname.endsWith('/search') ? { items: [], page: 0, size: 20, hasNext: false } : { membershipId: businessContextsFixture[0].membershipId, displayName: 'Synthetic Manager', role: 'MANAGER', state: 'ACTIVE', authorityVersion: 1, version: 1, createdAt: '2026-11-17T00:00:00Z', updatedAt: '2026-11-17T00:00:00Z', grants: [{ permission: 'dashboard.read', scope: 'ORGANIZATION', facilityId: null }, ...['facility.read', 'shipment.draft.read', 'shipment.draft.write'].map(permission => ({ permission, scope: 'FACILITY', facilityId: siteId }))] };
    return route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ETag: '"v1"' }, body: JSON.stringify(body) });
  });
  await context.route('**/team/invitations**', route => {
    const data = route.request().postDataJSON(), search = new URL(route.request().url()).pathname.endsWith('/search');
    if (!search) writes.push(data);
    return route.fulfill({ status: search ? 200 : 201, contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ETag: '"v1"' }, body: JSON.stringify(search ? { items: [], page: data.page, size: data.size, hasNext: false } : { id: toolsId(920), maskedEmail: 's***@example.invalid', role: 'OPERATOR', grants: data.grants, state: 'PENDING', version: 1, createdAt: new Date().toISOString(), expiresAt: new Date(Date.now() + 259200000).toISOString(), deliveryState: 'QUEUED' }) });
  });
  await page.goto('/merchant/' + organizationA + '/team'); const panel = page.getByRole('region', { name: 'Lời mời thành viên', exact: true });
  await panel.getByRole('combobox', { name: 'Phạm vi quyền vận hành', exact: true }).selectOption('FACILITY'); await panel.getByRole('combobox', { name: 'Kho giới hạn quyền', exact: true }).selectOption(siteId);
  await panel.locator('summary').click(); await panel.getByRole('checkbox', { name: teamCapabilities['shipment.draft.write'].label + ' · Kho đã chọn', exact: true }).check();
  await panel.getByLabel('Email người nhận', { exact: true }).fill('synthetic@example.invalid'); await panel.getByLabel('Lý do quản trị', { exact: true }).fill('Synthetic warehouse scope');
  await panel.getByRole('button', { name: 'Gửi lời mời', exact: true }).click(); await expect(panel.getByRole('alert')).toContainText('Cần chọn quyền đọc cùng phạm vi'); expect(writes).toHaveLength(0);
  await panel.getByRole('checkbox', { name: teamCapabilities['shipment.draft.read'].label + ' · Kho đã chọn', exact: true }).check(); await panel.getByRole('button', { name: 'Gửi lời mời', exact: true }).click();
  await expect(panel.getByRole('status').filter({ hasText: 'Đã lưu lời mời' })).toBeVisible(); expect(writes).toHaveLength(1);
  expect(writes[0]).toMatchObject({ grants: [{ permission: 'dashboard.read', scope: 'ORGANIZATION', facilityId: null }, { permission: 'shipment.draft.write', scope: 'FACILITY', facilityId: siteId }, { permission: 'shipment.draft.read', scope: 'FACILITY', facilityId: siteId }] });
});

test('role changes require an explicit decision for incompatible warehouse grants', async ({ page, context }) => {
  await fixture(context, ['dashboard.read', 'team.read', 'team.access.manage', 'facility.read', 'facility.manage',
    'dashboard.finance.read', 'shipment.finance.read', 'shipment.export.pii', 'shipment.draft.read']);
  const member = { membershipId: toolsId(952), displayName: 'Synthetic Manager', role: 'MANAGER', state: 'ACTIVE',
    authorityVersion: 1, version: 1, createdAt: '2026-11-17T00:00:00Z', updatedAt: '2026-11-17T00:00:00Z' };
  const grants = [{ permission: 'dashboard.read', scope: 'ORGANIZATION', facilityId: null },
    ...['facility.read', 'facility.manage'].map(permission => ({ permission, scope: 'FACILITY', facilityId: toolsId(951) }))];
  let requests = 0;
  await context.route('**/api/v1/customer-auth/reauthentication', route => { requests++; return route.abort(); });
  await context.route('**/team/**', route => {
    const path = new URL(route.request().url()).pathname;
    if (path.endsWith('/access')) { requests++; return route.abort(); }
    const body = path.endsWith('/search') ? { items: [member], page: 0, size: 20, hasNext: false } : { ...member, grants };
    return route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ETag: '"v1"' }, body: JSON.stringify(body) });
  });
  await page.goto('/merchant/' + organizationA + '/team');
  await page.getByRole('button', { name: 'Xem quyền của Synthetic Manager', exact: true }).click();
  const panel = page.getByRole('region', { name: 'Quản trị Membership' });
  const edit = panel.getByRole('button', { name: 'Cập nhật quyền' });
  await edit.click();
  const role = panel.getByLabel('Vai trò mới');
  const warehouse = panel.getByRole('checkbox', { name: /Quản lý địa điểm Merchant( · Cần bỏ chọn)? · Kho/ });
  const confirm = panel.getByRole('button', { name: 'Xác nhận thay đổi' });
  await expect(panel.getByRole('checkbox', { name: /tài chính|Xuất thông tin liên hệ/i })).toHaveCount(0);
  await expect(warehouse).toBeChecked();
  await role.selectOption('OPERATOR');
  await expect(warehouse).toBeChecked();
  await expect(panel.getByRole('alert')).toContainText('Quản lý địa điểm Merchant');
  await expect(confirm).toBeDisabled();
  await expect(panel.getByRole('checkbox', { name: /Quản lý địa điểm Merchant · Toàn/ })).toHaveCount(0);
  await expect(panel.getByRole('checkbox', { name: /Xem địa điểm Merchant · Kho/ })).toBeChecked();
  await warehouse.click(); // The incompatible option disappears immediately after deselection.
  await expect(confirm).toBeEnabled();
  await expect(warehouse).toHaveCount(0);
  await panel.getByRole('button', { name: 'Đóng thao tác' }).click();
  await edit.click();
  await expect(role).toHaveValue('MANAGER');
  await expect(warehouse).toBeChecked();
  expect(requests).toBe(0);
});
