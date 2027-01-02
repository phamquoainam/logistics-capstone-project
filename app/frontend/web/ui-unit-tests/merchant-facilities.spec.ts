import { test, expect } from '@playwright/test';
import { businessContextsFixture, organizationA } from './support/business-fixture';
import { writeImportXlsx } from '../src/customer/business-import-excel';
import { blankImportRow } from '../src/customer/business-import-grid';
import { merchantFacilityFixture, siteId } from './support/merchant-facility-fixture';
const base = '/merchant/' + organizationA + '/facilities';
test('directory search stays out of URLs and default/archive follow explicit backend outcomes', async ({ page, context }) => {
  const api = await merchantFacilityFixture(context); page.on('dialog', d => { void d.accept(); }); await page.goto(base);
  await expect(page.getByRole('link', { name: 'Synthetic warehouse', exact: true })).toBeVisible();
  await page.getByLabel('Tìm địa điểm', { exact: true }).fill('Synthetic'); await page.getByRole('button', { name: 'Tìm kiếm', exact: true }).click();
  await expect.poll(() => api.searches.some(q => q.method === 'POST')).toBe(true); expect(page.url()).not.toContain('Synthetic');
  await page.getByRole('button', { name: 'Đặt mặc định', exact: true }).click(); await expect(page.locator('.wf-default-tag')).toBeVisible(); expect(api.writes.at(-1)?.expected).toBe('"d0"');
  await page.getByRole('button', { name: 'Vô hiệu hóa', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('đang được dùng'); expect(api.state.sites[0].state).toBe('ACTIVE');
  await page.getByRole('button', { name: 'Gỡ địa điểm mặc định', exact: true }).click(); await expect(page.locator('.wf-default-tag')).toHaveCount(0); await page.getByRole('button', { name: 'Vô hiệu hóa', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Chưa có địa điểm phù hợp' })).toBeVisible();
});
test('create uses real contact fields and unknown write must be recovered before another command', async ({ page, context }) => {
  const api = await merchantFacilityFixture(context); await page.goto(base); await page.getByRole('button', { name: 'Thêm địa điểm' }).click(); const form = page.getByRole('form', { name: 'Tạo địa điểm' });
  await form.getByLabel('Tên địa điểm', { exact: true }).fill('Synthetic new warehouse'); const code = form.getByLabel('Mã địa điểm', { exact: true });
  await form.getByLabel('Họ tên người gửi', { exact: true }).fill('Synthetic representative'); await form.getByLabel('Số điện thoại người gửi', { exact: true }).fill('0901234567'); await form.getByLabel('Địa chỉ chi tiết (người gửi)', { exact: true }).fill('Synthetic street'); await form.getByLabel('Tỉnh / thành phố (người gửi)', { exact: true }).fill('Synthetic area'); await form.getByLabel('Phường / xã / địa phương (người gửi)', { exact: true }).fill('Synthetic locality');
  await code.fill('INVALID CODE!');
  expect(await code.evaluate(input => (input as HTMLInputElement).validity.patternMismatch)).toBe(true);
  await form.getByRole('button', { name: 'Lưu địa điểm', exact: true }).click();
  expect(api.writes).toHaveLength(0);
  await code.fill('new-01_tag');
  await expect(code).toHaveValue('NEW-01_TAG');
  expect(await code.evaluate(input => (input as HTMLInputElement).validity.valid)).toBe(true);
  api.state.unknownNext = true; await form.getByRole('button', { name: 'Lưu địa điểm', exact: true }).click(); await expect(page.getByRole('button', { name: 'Kiểm tra kết quả thao tác' })).toBeVisible(); await expect(form.getByRole('button', { name: 'Lưu địa điểm', exact: true })).toBeDisabled(); expect(api.writes).toHaveLength(1);
  await page.getByRole('button', { name: 'Kiểm tra kết quả thao tác' }).click(); await expect(page.getByRole('link', { name: 'Synthetic new warehouse', exact: true })).toBeVisible(); expect(api.writes).toHaveLength(1); expect(api.writes[0].body).toMatchObject({ code: 'NEW-01_TAG', operatingHours: null, senderContact: null, returnContact: null });
});
test('detail separates current contact/hours from responsibility and saving a team grants no rights', async ({ page, context }) => {
  const api = await merchantFacilityFixture(context); await page.goto(base + '/' + siteId); await expect(page.getByRole('heading', { name: 'Synthetic warehouse', exact: true })).toBeVisible(); await expect(page.getByRole('heading', { name: 'Giờ hoạt động', exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Nhân viên phụ trách', exact: true }).click(); await expect(page.getByRole('cell', { name: 'Synthetic Customer', exact: true })).toBeVisible(); await page.getByRole('checkbox', { name: 'Synthetic Customer: Chuẩn bị hàng', exact: true }).check(); await page.getByRole('button', { name: 'Lưu trách nhiệm' }).click(); await expect.poll(() => api.state.teamVersion).toBe(1); expect(api.writes.at(-1)?.expected).toBe('"v0"'); expect(api.writes.some(w => /grant|membership/.test(w.path))).toBe(false);
  await page.getByRole('button', { name: 'Pickup', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Lấy hàng tại địa chỉ người gửi' })).toBeVisible();
  const create = page.getByRole('link', { name: 'Tạo đơn để kiểm tra lịch' });
  await expect(create).toHaveCount(0);
  api.state.sites[0].allowedActions.push('CREATE_DRAFT');
  await page.getByRole('button', { name: 'Làm mới', exact: true }).click();
  await expect(create).toHaveAttribute('href', '/merchant/' + organizationA + '/create');
  await expect(page.getByRole('button', { name: /Tạo Pickup|Carrier Accepted|Đã nhận hàng/ })).toHaveCount(0);
});
test('refresh clears a revoked directory and mobile editor has unique labelled fields without page overflow', async ({ page, context }, info) => {
  const api = await merchantFacilityFixture(context); await page.goto(base); await expect(page.getByRole('link', { name: 'Synthetic warehouse', exact: true })).toBeVisible(); api.state.denied = true; await page.getByRole('button', { name: 'Làm mới', exact: true }).click(); await expect(page.getByRole('alert')).toContainText('không còn khả dụng'); await expect(page.locator('.wf-card tbody tr')).toHaveCount(0);
  api.state.denied = false; await page.getByRole('button', { name: 'Làm mới', exact: true }).click(); await expect(page.getByRole('link', { name: 'Synthetic warehouse', exact: true })).toBeVisible(); await page.getByRole('button', { name: 'Chỉnh sửa', exact: true }).click();
  const form = page.getByRole('form', { name: 'Chỉnh sửa địa điểm' }); await form.getByRole('checkbox', { name: 'Khai báo thông tin người gửi', exact: true }).check(); await form.getByRole('checkbox', { name: 'Khai báo liên hệ nhận hoàn riêng', exact: true }).check();
  expect(await form.locator('[id]').evaluateAll(nodes => new Set(nodes.map(n => n.id)).size === nodes.length)).toBe(true);
  await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1)).toBe(true); await page.screenshot({ path: info.outputPath('merchant-facility-editor-mobile-synthetic.png'), fullPage: true, animations: 'disabled' });
});

for (const revoke of [false, true]) test('facility-only Operator imports after current site verification, revoked=' + revoke, async ({ page, context }) => {
  const api = await merchantFacilityFixture(context);
  const site = api.state.sites[0];
  site.allowedActions = ['CREATE_DRAFT', 'IMPORT_DRAFTS'];
  await page.route('**/business-contexts', route => route.fulfill({ headers: { 'Cache-Control': 'no-store' }, json: {
    schemaVersion: 'BUSINESS_CONTEXTS_V1',
    items: [{ ...businessContextsFixture[0], role: 'OPERATOR', permissions: ['dashboard.read'] }]
  } }));
  const sent: { facilityId?: string }[] = [];
  await page.route('**/shipment-imports', route => {
    sent.push(route.request().postDataJSON());
    return route.fulfill({ status: 403, json: { code: 'RESOURCE_NOT_FOUND' } });
  });
  await page.goto(base);
  await expect(page.getByRole('link', { name: 'Synthetic warehouse' })).toBeVisible();
  const link = page.getByRole('link', { name: 'Nhập CSV/Excel', exact: true });
  await expect(link).toBeVisible();
  if (revoke) site.allowedActions = ['CREATE_DRAFT'];
  await link.click();
  const scope = page.locator('.ig-facility-scope');
  await expect(scope).toContainText(revoke ? 'Không thể xác minh quyền nhập' : 'Synthetic warehouse');
  expect(page.url()).not.toContain(siteId);
  const row = blankImportRow();
  row.cells.sourceOrderReference = 'ORDER-01';
  await page.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({
    name: 'operator.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    buffer: Buffer.from(writeImportXlsx([row]))
  });
  await expect(page.locator('.ig-grid tbody input[data-ig-field="sourceOrderReference"]').first()).toHaveValue('ORDER-01');
  const preview = page.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true });
  if (revoke) {
    await expect(preview).toBeDisabled();
    expect(sent).toHaveLength(0);
    await page.goto(base);
    await expect(page.getByRole('link', { name: 'Synthetic warehouse' })).toBeVisible();
    await expect(link).toHaveCount(0);
  } else {
    await expect(scope).toContainText('WH-01');
    await preview.click();
    await expect.poll(() => sent.map(row => row.facilityId)).toEqual([siteId]);
  }
});

test('switching from manual entry retains the selected warehouse but rechecks access', async ({ page, context }) => {
  const api = await merchantFacilityFixture(context);
  api.state.sites[0].allowedActions = ['CREATE_DRAFT', 'IMPORT_DRAFTS'];
  page.on('dialog', dialog => { void dialog.accept(); });
  await page.goto('/merchant/' + organizationA + '/create');
  await page.getByRole('button', { name: 'Chọn kho / địa điểm', exact: true }).click();
  await page.getByRole('button', { name: /Synthetic warehouse/ }).click();
  const modes = page.getByRole('navigation', { name: 'Cách tạo vận đơn' });
  const link = modes.getByRole('link', { name: 'Nhập CSV/Excel', exact: true });
  await expect(link).toBeVisible();
  await link.click();
  await expect(page.locator('.ig-facility-scope')).toContainText('Synthetic warehouse · WH-01');
  expect(page.url()).not.toContain(siteId);
  api.state.sites[0].allowedActions = ['CREATE_DRAFT'];
  await page.reload();
  await expect(page.locator('.ig-facility-scope')).toContainText('Không thể xác minh quyền nhập');
});
