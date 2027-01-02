import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';
import { businessContextsFixture, organizationA } from './support/business-fixture';
import { blankImportRow, canonicalValues, gridRowsFromCsv, serverCsv } from '../src/customer/business-import-grid';
import { readImportXlsx, writeImportXlsx } from '../src/customer/business-import-excel';
import { readFile } from 'node:fs/promises';
const account = '10000000-0000-4000-8000-000000000001', jobId = '10000000-0000-4000-8000-000000000808', draftId = '10000000-0000-4000-8000-000000000809';
function sample() { const r = blankImportRow(); Object.assign(r.cells, { sourceChannel: 'CSV', sourceOrderReference: '001-SYNTHETIC', senderName: 'Nguyễn Thử Nghiệm', senderPhone: '0901234567', senderAdministrativeArea: 'SIM-A1', senderLocality: 'Synthetic ward', senderAddressLine: 'Synthetic address', recipientName: 'Synthetic Recipient', recipientPhone: '0912345678', recipientAdministrativeArea: 'SIM-A2', recipientLocality: 'Synthetic ward', recipientAddressLine: 'Synthetic destination', description: 'Synthetic parcel', weightGrams: '500', lengthCm: '10', widthCm: '10', heightCm: '10' }); return r; }
const contact = { name: 'Synthetic contact', phone: '+84901234567', address: { country: 'VN', administrativeArea: 'Synthetic area', locality: 'Synthetic locality', addressLine: 'Synthetic street' } };
const input = { facilityId: null, sourceChannel: 'CSV', sourceOrderReference: '001-SYNTHETIC', reference: null, instructions: null, sender: contact, recipient: contact, parcels: [{ description: 'Synthetic parcel', quantity: 1, weightGrams: 500, lengthMm: 100, widthMm: 100, heightMm: 100, declaredValueVnd: 0 }] };
async function setup(page: Page, fault?: 'preview' | 'commit' | 'readback') {
  let receiptPath = '', recovering = false;
  const response = (phase: 'preview' | 'commit' | 'readback') => {
    if (fault !== phase && !recovering) return job;
    const facilityId = '10000000-0000-4000-8000-000000000088';
    const current = result();
    return { ...current, facilityId, rows: current.rows.map(row => ({ ...row, input: { ...row.input, facilityId } })) };
  };
  let previews = 0, commits = 0, version = 1;
  let job: Record<string, unknown>;
  const result = () => ({ id: jobId, organizationId: organizationA, facilityId: null, creatorAccountId: account, templateVersion: 'BUSINESS_CSV_V1', state: version === 1 ? 'PREVIEW' : 'COMPLETED', version, totalRows: 1, validRows: version === 1 ? 1 : 0, invalidRows: 0, createdRows: version === 1 ? 0 : 1, conflictRows: 0, createdAt: '2026-11-10T01:00:00Z', updatedAt: '2026-11-10T01:01:00Z', page: 0, size: 20, hasNext: false, rows: [{ rowNumber: 1, state: version === 1 ? 'VALID' : 'CREATED', input, errors: [], preparationId: version === 1 ? null : draftId, version }] });
  await page.context().route('**/api/v1/**', async route => {
    const path = new URL(route.request().url()).pathname;
    const reply = (body: unknown, etag?: string) => route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) }, body: JSON.stringify(body) });
    if (fault && route.request().method() === 'POST') {
      const operation = path.endsWith('/commit') ? 'IMPORT_COMMIT' : 'IMPORT_PREVIEW';
      receiptPath = '/shipping-preparation-receipts/' + operation + '/' + route.request().headers()['idempotency-key'];
    }
    if (receiptPath && path.endsWith(receiptPath)) {
      recovering = !!fault;
      return reply({ operationId: version === 1 ? 'IMPORT_PREVIEW' : 'IMPORT_COMMIT', targetId: jobId, outcome: 'COMMITTED', version });
    }
    if (path.endsWith('/csrf')) return reply({ challenge: 'synthetic-csrf' });
    if (path.endsWith('/refresh')) return reply({ accountId: account, accessToken: 'synthetic-access', expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: account, displayName: 'Synthetic Customer', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
    if (path.endsWith('/business-contexts')) return reply({ schemaVersion: 'BUSINESS_CONTEXTS_V1', items: [{ ...businessContextsFixture[0], permissions: [...businessContextsFixture[0].permissions, 'shipment.draft.read', 'shipment.draft.write', 'shipment.import'] }] });
    if (path.endsWith('/shipment-imports') && route.request().method() === 'POST') { previews++; const payload = route.request().postDataJSON(); expect(payload.templateVersion).toBe('BUSINESS_CSV_V1'); const row = gridRowsFromCsv(payload.csv)[0]; input.recipient.name = row.cells.recipientName; version = 1; job = result(); return reply(response('preview'), '"v1"'); }
    if (path.endsWith('/commit')) { commits++; expect(route.request().headers()['if-match']).toBe('"v1"'); expect(route.request().postDataJSON()).toEqual({ rows: [1] }); version = 2; job = result(); return reply(response('commit'), '"v2"'); }
    if (path.endsWith('/shipment-imports/' + jobId)) return reply(response('readback'), '"v' + version + '"');
    if (path.endsWith('/shipment-imports')) return reply({ items: job ? [job] : [], page: 0, size: 20, hasNext: false });
    return route.fulfill({ status: 404, contentType: 'application/json', body: JSON.stringify({ code: 'RESOURCE_NOT_FOUND' }) });
  });
  await page.goto('/merchant/' + organizationA + '/imports'); await expect(page.getByRole('heading', { name: 'Nhập đơn hàng từ file' })).toBeVisible();
  return { counts: () => ({ previews, commits }), restore() { fault = undefined; recovering = false; } };
}
test('import mode retains the creation menu and protects unsubmitted worksheet data', async ({ page }) => {
  const api = await setup(page); const modes = page.getByRole('navigation', { name: 'Cách tạo vận đơn', exact: true });
  await expect(page.getByRole('navigation', { name: 'Điều hướng Business', exact: true }).getByRole('link', { name: 'Tạo vận đơn', exact: true })).toHaveAttribute('aria-current', 'page');
  await expect(modes.getByRole('link', { name: 'Nhập CSV/Excel', exact: true })).toHaveAttribute('aria-current', 'page');
  await page.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({ name: 'synthetic.csv', mimeType: 'text/csv', buffer: Buffer.from(serverCsv([sample()])) });
  await expect(page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true })).toHaveValue('001-SYNTHETIC');
  page.once('dialog', dialog => dialog.dismiss()); await modes.getByRole('link', { name: 'Tạo thủ công', exact: true }).click(); await expect(page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true })).toHaveValue('001-SYNTHETIC');
  page.once('dialog', dialog => dialog.accept()); await modes.getByRole('link', { name: 'Tạo thủ công', exact: true }).click(); await expect(page.locator('#sender-name')).toBeVisible(); expect(api.counts()).toEqual({ previews: 0, commits: 0 });
});

test('worksheet edits invalidate backend checks; undo, selection, explicit commit and real history UI', async ({ page }) => {
  const api = await setup(page); await page.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({ name: 'synthetic.csv', mimeType: 'text/csv', buffer: Buffer.from(serverCsv([sample()])) });
  await expect(page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true })).toHaveValue('001-SYNTHETIC');
  await page.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true }).click(); await expect(page.locator('.ig-totals dd')).toHaveText(['1', '1', '0', '0', '0']);
  await page.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ', exact: true }).click(); await expect(page.getByRole('button', { name: 'Lưu 1 dòng thành nháp' })).toBeEnabled();
  await page.getByLabel('Tên người nhận — dòng 1', { exact: true }).fill('Changed recipient'); await expect(page.getByRole('button', { name: 'Lưu 0 dòng thành nháp' })).toBeDisabled(); await expect(page.locator('.ig-totals dd').nth(1)).toHaveText('—');
  await page.getByRole('button', { name: 'Hoàn tác', exact: true }).click(); await expect(page.getByLabel('Tên người nhận — dòng 1', { exact: true })).toHaveValue('Synthetic Recipient'); await expect(page.locator('.ig-totals dd').nth(1)).toHaveText('—');
  await page.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true }).click(); await expect(page.locator('.ig-totals dd').nth(1)).toHaveText('1'); await page.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ', exact: true }).click();
  page.once('dialog', d => d.accept()); await page.getByRole('button', { name: 'Lưu 1 dòng thành nháp' }).click(); await expect(page.locator('.ig-totals dd')).toHaveText(['1', '0', '0', '1', '0']); await expect(page.getByLabel('Tên người nhận — dòng 1', { exact: true })).toHaveAttribute('readonly', '');
  expect(api.counts()).toEqual({ previews: 2, commits: 1 }); await page.getByRole('button', { name: 'Lịch sử nhập file', exact: true }).click(); await expect(page.getByRole('dialog')).toContainText(jobId.slice(0, 8)); await page.getByRole('button', { name: 'Mở đợt nhập' }).click(); await expect(page.getByRole('link', { name: 'Mở nháp', exact: true })).toHaveAttribute('href', '/merchant/' + organizationA + '/create?draft=' + draftId + '&job=' + jobId);
});
test('actual browser Worker reads and writes XLSX without losing contacts or extra parcels', async ({ page }) => {
  await setup(page); const row = sample(); row.extras = [{ description: 'Synthetic parcel 2', quantity: '1', weightGrams: '650', lengthCm: '12.5', widthCm: '11', heightCm: '10', declaredValueVnd: '0' }];
  await page.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({ name: 'synthetic.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', buffer: Buffer.from(writeImportXlsx([row])) });
  await expect(page.getByLabel('Điện thoại người gửi — dòng 1', { exact: true })).toHaveValue('0901234567'); await expect(page.getByLabel('Quản lý kiện dòng 1')).toContainText('2 kiện');
  await page.screenshot({ path: '../../../.demo/business-import-grid/excel-open-desktop.png', fullPage: true, animations: 'disabled' });
  await page.getByRole('button', { name: 'Xuất bảng hiện tại', exact: true }).click(); const exporting = page.waitForEvent('download'); await page.getByRole('button', { name: /Excel .xlsx/ }).click(); const out = await exporting, bytes = await readFile((await out.path())!); const rows = await readImportXlsx(bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength)); expect(rows.map(canonicalValues)).toEqual([canonicalValues(row)]);
  await page.getByRole('button', { name: 'Tải file mẫu', exact: true }).click(); const template = page.waitForEvent('download'); await page.getByRole('button', { name: /CSV UTF-8/ }).click(); expect((await template).suggestedFilename()).toBe('argopost-business-mau.csv');
});
test('mixed Excel import keeps drafts, retries only corrected rows and opens Booking review without creating an order', async ({ page }) => {
  await setup(page);
  const rows = [sample(), sample(), sample()];
  rows[1].cells.sourceOrderReference = '002-SYNTHETIC';
  rows[1].cells.recipientPhone = '0123';
  rows[2].cells.sourceOrderReference = '003-SYNTHETIC';
  const retryId = '10000000-0000-4000-8000-000000000810', retryDraft = '10000000-0000-4000-8000-000000000811';
  const previews: string[][] = [], commits: number[][] = [];
  const date = '2026-11-10T01:00:00Z';
  let committed = false;
  await page.route('**/api/v1/merchant-organizations/' + organizationA + '/shipment-imports**', route => {
    const request = route.request(), path = new URL(request.url()).pathname;
    if (path.endsWith('/shipment-imports')) {
      committed = false;
      const submitted = gridRowsFromCsv(request.postDataJSON().csv);
      previews.push(submitted.map(row => row.cells.sourceOrderReference));
      if (previews.length === 2) expect(submitted[0].cells.recipientPhone).toBe('0912345678');
    } else if (path.endsWith('/commit')) {
      committed = true;
      commits.push(request.postDataJSON().rows);
    }
    const retry = previews.length === 2, version = committed ? 2 : 1;
    const records = (retry ? [rows[1]] : rows).map(({ cells }, i) => {
      const rowNumber = i + 1, invalid = !retry && i === 1, duplicate = committed && i === 2;
      return { rowNumber, state: invalid ? 'INVALID' : duplicate ? 'CONFLICT' : committed ? 'CREATED' : 'VALID',
        input: invalid ? null : { ...input, sourceOrderReference: cells.sourceOrderReference },
        errors: invalid ? [{ rowNumber, field: 'shipment', code: 'INVALID_SHIPPING_INPUT' }]
          : duplicate ? [{ rowNumber, field: 'source_order_reference', code: 'SOURCE_REFERENCE_CONFLICT' }] : [],
        preparationId: committed && !invalid && !duplicate ? retry ? retryDraft : draftId : null, version: invalid ? 1 : version };
    });
    return route.fulfill({ headers: { 'Cache-Control': 'no-store', ETag: '"v' + version + '"' }, json: {
      id: retry ? retryId : jobId, organizationId: organizationA, facilityId: null, creatorAccountId: account,
      templateVersion: 'BUSINESS_CSV_V1', state: committed ? 'COMPLETED' : 'PREVIEW', version, totalRows: records.length,
      validRows: committed ? 0 : retry ? 1 : 2, invalidRows: retry ? 0 : 1, createdRows: committed ? 1 : 0,
      conflictRows: committed && !retry ? 1 : 0, createdAt: date, updatedAt: date, page: 0, size: 20, hasNext: false, rows: records,
    } });
  });
  await page.route('**/shipment-preparations/' + retryDraft, route => route.fulfill({
    headers: { 'Cache-Control': 'no-store', ETag: '"v1"' }, json: {
      id: retryDraft, organizationId: organizationA, facilityId: null, creatorAccountId: account, state: 'DRAFT',
      preparationState: 'DRAFT', version: 1, input: { sender: contact, recipient: contact, parcels: input.parcels },
      sourceChannel: 'CSV', sourceOrderReference: '002-SYNTHETIC', createdAt: date, updatedAt: date, allowedActions: ['UPDATE'],
    },
  }));
  const writes: string[] = [];
  page.on('request', request => {
    if (request.method() === 'POST' && /\/(bookings|quotes|shipments|shipment-preparations)(\/|$)/.test(new URL(request.url()).pathname)) writes.push(request.method());
  });
  await page.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({
    name: 'mixed.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', buffer: Buffer.from(writeImportXlsx(rows)),
  });
  await expect(page.getByLabel('Mã đơn nguồn — dòng 3')).toHaveValue('003-SYNTHETIC');
  const preview = page.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true });
  const save = async (count: number) => {
    await page.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ' }).click();
    page.once('dialog', dialog => dialog.accept());
    await page.getByRole('button', { name: 'Lưu ' + count + ' dòng thành nháp' }).click();
  };
  await preview.click();
  await save(2);
  await expect(page.locator('.ig-totals dd')).toHaveText(['3', '0', '1', '1', '1']);
  const review = page.getByRole('link', { name: 'Xem lại đơn', exact: true });
  await expect(review).toHaveAttribute('target', '_blank');
  await expect(page.getByRole('link', { name: 'Mở nháp', exact: true })).toHaveAttribute('target', '_blank');
  for (const width of [1440, 390]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    if (process.env.GOAL25_SCREENSHOTS) await page.screenshot({
      path: process.env.GOAL25_SCREENSHOTS + '/import-mixed-' + width + '.png', animations: 'disabled', fullPage: true,
    });
  }
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Tải 1 dòng cần sửa' }).click();
  const file = await download;
  const bytes = await readFile(await file.path());
  const exported = await readImportXlsx(bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength));
  expect(exported.map(canonicalValues)).toEqual([canonicalValues(rows[1])]);
  await page.getByRole('button', { name: 'Xem lỗi dòng 2' }).click();
  await page.getByRole('button', { name: 'Sửa ô Điện thoại nhận' }).click();
  const phone = page.getByLabel('Điện thoại nhận — dòng 2', { exact: true });
  await expect(phone).toBeFocused();
  await phone.fill('0912345678');
  await expect(page.getByRole('button', { name: 'Trùng nguồn đơn' })).toBeVisible();
  await preview.click();
  await expect(page.locator('.ig-totals dd')).toHaveText(['3', '1', '0', '1', '1']);
  await save(1);
  await expect(page.locator('.ig-totals dd')).toHaveText(['3', '0', '0', '2', '1']);
  await expect(preview).toBeDisabled();
  expect(previews).toEqual([['001-SYNTHETIC', '002-SYNTHETIC', '003-SYNTHETIC'], ['002-SYNTHETIC']]);
  expect(commits).toEqual([[1, 3], [1]]);
  await page.locator('.ig-grid-scroll').evaluate(sheet => { sheet.scrollLeft = 0; });
  await review.nth(1).click();
  await expect(page.getByRole('heading', { name: 'Xác nhận thông tin doanh nghiệp' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Dịch vụ và lịch gửi' })).toBeVisible();
  await expect(page.getByText('002-SYNTHETIC', { exact: true })).toBeVisible();
  expect(writes).toEqual([]);
});

test('a lost commit response checks the receipt and never resubmits the Excel row', async ({ page }) => {
  const api = await setup(page);
  let key = '', writes = 0;
  await page.route('**/shipment-imports/*/commit', route => {
    writes++;
    key = route.request().headers()['idempotency-key'];
    return route.fulfill({ status: 503, json: { code: 'SERVICE_UNAVAILABLE' } });
  });
  await page.route('**/shipping-preparation-receipts/IMPORT_COMMIT/*', route => {
    expect(route.request().url()).toContain('/IMPORT_COMMIT/' + key);
    return route.fulfill({ status: 404, json: { code: 'RESOURCE_NOT_FOUND' } });
  });
  await page.getByLabel('Chọn file CSV hoặc Excel').setInputFiles({
    name: 'retry.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', buffer: Buffer.from(writeImportXlsx([sample()])),
  });
  await page.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true }).click();
  await page.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ' }).click();
  page.once('dialog', dialog => dialog.accept());
  const save = page.getByRole('button', { name: 'Lưu 1 dòng thành nháp' });
  await save.click();
  await page.getByRole('button', { name: 'Kiểm tra kết quả nhập' }).click();
  await expect(page.getByRole('alert')).toContainText('Chưa xác nhận được kết quả');
  await expect(save).toBeDisabled();
  await expect(page.getByLabel('Mã đơn nguồn — dòng 1')).toHaveValue('001-SYNTHETIC');
  expect(writes).toBe(1);
  expect(api.counts().previews).toBe(1);
});

test('grid search, visible columns, keyboard paste, parcel editor and local undo work without API writes', async ({ page }) => {
  const api = await setup(page); await page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true }).fill('SOURCE-ONE'); await page.getByLabel('Mã đơn nguồn — dòng 2', { exact: true }).fill('SOURCE-TWO');
  await page.getByLabel('Tìm trong bảng nhập').fill('TWO'); await expect(page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true })).toHaveCount(0); await expect(page.getByLabel('Mã đơn nguồn — dòng 2', { exact: true })).toBeVisible(); await page.getByLabel('Tìm trong bảng nhập').clear();
  await page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true }).evaluate(element => { const data = new DataTransfer(); data.setData('text/plain', 'PASTED-ONE\tCSV\nPASTED-TWO\tOMS'); element.dispatchEvent(new ClipboardEvent('paste', { clipboardData: data, bubbles: true, cancelable: true })); });
  await expect(page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true })).toHaveValue('PASTED-ONE'); await expect(page.getByLabel('Nguồn đơn — dòng 2', { exact: true })).toHaveValue('OMS');
  await page.getByRole('button', { name: 'Quản lý kiện dòng 1', exact: true }).click(); await page.getByRole('button', { name: 'Thêm kiện (tối đa 5)', exact: true }).click(); await page.getByRole('button', { name: 'Áp dụng kiện hàng', exact: true }).click(); await expect(page.getByRole('button', { name: 'Quản lý kiện dòng 1', exact: true })).toContainText('2 kiện');
  await page.getByRole('button', { name: 'Hoàn tác', exact: true }).click(); await expect(page.getByRole('button', { name: 'Quản lý kiện dòng 1', exact: true })).toContainText('1 kiện'); await page.getByRole('button', { name: 'Làm lại', exact: true }).click(); await expect(page.getByRole('button', { name: 'Quản lý kiện dòng 1', exact: true })).toContainText('2 kiện');
  await page.getByRole('button', { name: 'Chọn cột hiển thị', exact: true }).click(); await page.getByRole('dialog').getByLabel('Tên người gửi', { exact: true }).uncheck(); await page.getByRole('button', { name: 'Đóng cửa sổ' }).click(); await expect(page.getByLabel('Tên người gửi — dòng 1', { exact: true })).toHaveCount(0); expect(api.counts()).toEqual({ previews: 0, commits: 0 });
});
test('more than twenty selected rows commit in bounded versioned chunks without duplicate drafts', async ({ page }) => {
  await setup(page); const created = new Set<number>(), batches: number[][] = [], keys: string[] = []; let version = 1;
  const job = (pageNumber: number) => ({ id: jobId, organizationId: organizationA, facilityId: null, creatorAccountId: account, templateVersion: 'BUSINESS_CSV_V1', state: !created.size ? 'PREVIEW' : created.size === 23 ? 'COMPLETED' : 'PARTIAL', version, totalRows: 23, validRows: 23 - created.size, invalidRows: 0, createdRows: created.size, conflictRows: 0, createdAt: '2026-11-10T01:00:00Z', updatedAt: '2026-11-10T01:01:00Z', page: pageNumber, size: 20, hasNext: pageNumber === 0, rows: Array.from({ length: 23 }, (_, i) => ({ rowNumber: i + 1, state: created.has(i + 1) ? 'CREATED' : 'VALID', input: { ...input, sourceOrderReference: 'SYNTHETIC-' + (i + 1) }, errors: [], preparationId: created.has(i + 1) ? '10000000-0000-4000-8000-' + String(i + 1).padStart(12, '0') : null, version: created.has(i + 1) ? 2 : 1 })).slice(pageNumber * 20, pageNumber * 20 + 20) });
  await page.route('**/api/v1/merchant-organizations/' + organizationA + '/shipment-imports**', async route => {
    const request = route.request(), url = new URL(request.url());
    if (url.pathname.endsWith('/commit')) { expect(request.headers()['if-match']).toBe('"v' + version + '"'); const rows = request.postDataJSON().rows as number[]; expect(rows.length).toBeLessThanOrEqual(20); rows.forEach(n => { expect(created.has(n)).toBe(false); created.add(n); }); batches.push(rows); keys.push(request.headers()['idempotency-key']); version++; }
    const result = job(Number(url.searchParams.get('page') ?? 0)); return route.fulfill({ contentType: 'application/json', headers: { 'Cache-Control': 'no-store', ETag: '"v' + version + '"' }, body: JSON.stringify(result) });
  });
  const rows = Array.from({ length: 23 }, (_, i) => { const row = sample(); row.cells.sourceOrderReference = 'SYNTHETIC-' + (i + 1); return row; });
  await page.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({ name: 'synthetic-23.csv', mimeType: 'text/csv', buffer: Buffer.from(serverCsv(rows)) }); await page.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true }).click(); await expect(page.locator('.ig-totals dd')).toHaveText(['23', '23', '0', '0', '0']);
  await page.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ', exact: true }).click(); page.once('dialog', d => d.accept()); await page.getByRole('button', { name: 'Lưu 23 dòng thành nháp', exact: true }).click(); await expect(page.locator('.ig-totals dd')).toHaveText(['23', '0', '0', '23', '0']);
  expect(batches.map(rows => rows.length)).toEqual([20, 3]); expect([...created]).toEqual(Array.from({ length: 23 }, (_, i) => i + 1)); expect(new Set(keys).size).toBe(2); await expect(page.getByRole('link', { name: 'Mở nháp', exact: true })).toHaveCount(23);
});

for (const fault of ['preview', 'commit', 'readback'] as const) test('wrong facility during ' + fault + ' keeps the original import locked until a matching receipt', async ({ page }) => {
  const api = await setup(page, fault);
  await page.getByLabel('Chọn file CSV hoặc Excel', { exact: true }).setInputFiles({
    name: 'synthetic.xlsx', mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    buffer: Buffer.from(writeImportXlsx([sample()]))
  });
  await expect(page.getByLabel('Mã đơn nguồn — dòng 1', { exact: true })).toHaveValue('001-SYNTHETIC');
  const preview = page.getByRole('button', { name: 'Kiểm tra dữ liệu', exact: true });
  await preview.click();
  if (fault !== 'preview') {
    await page.getByRole('button', { name: 'Chọn tất cả dòng hợp lệ', exact: true }).click();
    page.once('dialog', d => d.accept());
    await page.getByRole('button', { name: 'Lưu 1 dòng thành nháp' }).click();
  }
  const recover = page.getByRole('button', { name: 'Kiểm tra kết quả nhập', exact: true });
  await expect(recover).toBeVisible();
  await expect(preview).toBeDisabled();
  await recover.click();
  await expect(page.getByText(/Chưa xác nhận được kết quả/)).toBeVisible();
  await expect(preview).toBeDisabled();
  api.restore();
  await recover.click();
  await expect(recover).toHaveCount(0);
  await expect(page.locator('.ig-totals dd')).toHaveText(fault === 'preview' ? ['1','1','0','0','0'] : ['1','0','0','1','0']);
  expect(api.counts()).toEqual({ previews: 1, commits: fault === 'preview' ? 0 : 1 });
});
