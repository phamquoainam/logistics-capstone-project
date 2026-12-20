import { expect, test, type Page } from '@playwright/test';
import { build } from 'vite';
import react from '@vitejs/plugin-react';

// Browser regression only. All requests are intercepted, including the TEST login.
const origin = 'https://finance.example.invalid';
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const assets = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const result = await build({
    configFile: false, logLevel: 'error', plugins: [react()],
    define: {
      'import.meta.env.VITE_PORTAL_MODE': '"customer"',
      'import.meta.env.VITE_RECONCILIATION_ORGANIZATION_ID': JSON.stringify(id(1)),
      'import.meta.env.VITE_RECONCILIATION_READ': '"TEST"',
      'import.meta.env.VITE_SETTLEMENT_HISTORY': '"TEST"',
      'import.meta.env.VITE_SETTLEMENT_PAYOUT': '"TEST"',
    },
    build: { write: false },
  });
  for (const output of Array.isArray(result) ? result : [result]) {
    if (!('output' in output)) throw Error('BUILD_REQUIRED');
    for (const file of output.output) assets.set('/' + file.fileName, file.type === 'chunk'
      ? { body: file.code, contentType: 'text/javascript' }
      : { body: typeof file.source === 'string' ? file.source : Buffer.from(file.source),
        contentType: file.fileName.endsWith('.html') ? 'text/html' : 'text/css' });
  }
});

async function openSettlement(page: Page) {
  const businessDate = '2026-12-17';
  const request = { settlementId: id(3), previousId: id(11), revision: 2, sourceDigest: 'd'.repeat(64) };
  const events = ['PREPARED', 'APPROVED', 'PAYOUT_REQUESTED', 'SUCCEEDED'].map((stage, i) => ({
    stage, reference: id(10 + i), recordedAt: '2026-12-18T03:45:0' + i + 'Z', resultReceipt: i === 3 ? id(14) : null,
  }));
  const history = { businessDate, settlementId: id(3), sourceDigest: request.sourceDigest, periodId: id(2),
    grossVnd: '36000', deductionsVnd: '6000', netVnd: '30000',
    shipments: [{ shipmentId: id(4), amountVnd: '36000' }],
    deductions: [{ chargeId: id(5), evidenceId: id(6), version: '1', amountVnd: '6000' }] };
  const calls: { operation: string; key: string; body: unknown }[] = [];
  let lookups = 0, revoked = false;
  const prefix = '/api/v1/finance-operations/organizations/' + id(1) + '/settlements/';
  await page.route('**/*', route => {
    const req = route.request(), url = new URL(req.url());
    if (url.origin !== origin || url.search) return route.abort();
    const path = url.pathname;
    if (!path.startsWith('/api/')) {
      const asset = assets.get(path === '/finance/reconciliation' ? '/index.html' : path);
      return asset ? route.fulfill(asset) : route.abort();
    }
    const json = (value: unknown) => route.fulfill({ json: value, headers: { 'Cache-Control': 'no-store' } });
    if (path === '/api/v1/finance-auth/csrf') return json({ csrfToken: 't'.repeat(24) });
    if (path === '/api/v1/finance-auth/login') return json({ accountId: id(7),
      accessToken: 'x'.repeat(120), expiresAt: new Date(Date.now() + 300000).toISOString() });
    if (!path.startsWith(prefix) || req.method() !== 'POST') return route.abort();
    const operation = path.slice(prefix.length);
    if (operation === 'history') {
      if (revoked) return route.fulfill({ status: 403, json: { code: 'ACCESS_DENIED' } });
      return json({ ...history, events: events.slice(0, lookups >= 3 ? 4 : lookups === 2 ? 3 : 2) });
    }
    calls.push({ operation, key: req.headers()['idempotency-key'], body: req.postDataJSON() });
    if (operation !== 'receipt') return route.abort('failed');
    lookups++;
    if (lookups === 1) return route.fulfill({ status: 204, headers: { 'Cache-Control': 'no-store' } });
    return json({ settlementId: history.settlementId, receiptId: id(12), netVnd: history.netVnd,
      stage: lookups === 2 ? 'PAYOUT_REQUESTED' : 'SUCCEEDED', resultReceipt: lookups === 2 ? null : id(14) });
  });
  await page.goto(origin + '/finance/reconciliation');
  const button = (name: string) => page.getByRole('button', { name, exact: true });
  const pay = button('Yêu cầu chi mô phỏng'), lookup = button('Tra biên nhận quyết toán');
  const search = button('Tra cứu');
  async function signInAndRead() {
    await page.getByLabel('Email nhân viên').fill('test@example.invalid');
    await page.getByLabel('Mật khẩu').fill('x'.repeat(20));
    await button('Đăng nhập').click();
    await page.getByLabel('Ngày nghiệp vụ').fill(businessDate);
    await page.getByLabel('Phạm vi hiển thị').selectOption('settlement');
    await search.click();
  }
  await signInAndRead();
  await expect(pay).toBeDisabled();
  await page.getByRole('checkbox', { name: /Tôi không phải người duyệt/ }).check();
  await pay.click();
  await expect(lookup).toBeVisible();
  await search.click();
  await expect(page.getByRole('region', { name: 'Quyết toán COD', exact: true })).toBeVisible();
  await expect(pay).toHaveCount(0);
  await lookup.click();
  await expect(page.getByText(/Chưa tìm thấy biên nhận/)).toBeVisible();
  await lookup.click();
  await expect(page.getByText(/Chờ kết quả chi ·/)).toBeVisible();
  await expect(pay).toHaveCount(0);
  return { signInAndRead, pay, lookup, search, calls, request, revoke: () => { revoked = true; } };
}

async function checkFreight(page: Page, deducted: boolean) {
  const panel = page.getByRole('region', { name: 'Cước trong kỳ quyết toán' });
  await expect(panel.locator('dt')).toHaveText(['Dư nợ cước', 'Đang giữ chỗ', 'Đã khấu trừ', 'Còn có thể phân bổ']);
  await expect(panel.locator('dd')).toHaveText(deducted
    ? ['0 ₫', '0 ₫', '6.000 ₫', '0 ₫'] : ['6.000 ₫', '6.000 ₫', '0 ₫', '0 ₫']);
}

test('mất phản hồi chi chỉ cho tra lệnh gốc đến khi có biên nhận kết quả', async ({ page }) => {
  const { signInAndRead, lookup, calls, request } = await openSettlement(page);
  await lookup.click();
  await expect(page.getByText(id(14))).toBeVisible();
  await expect(lookup).toHaveCount(0);
  await page.getByRole('button', { name: 'Xem lịch sử quyết toán' }).click();
  await checkFreight(page, true);
  await page.reload();
  await signInAndRead();
  await checkFreight(page, true);
  await expect(page.locator('body')).not.toContainText(request.sourceDigest);
  const key = calls[0].key;
  expect(key).toMatch(/^[a-f0-9-]{36}$/);
  expect(calls).toEqual([{ operation: 'payout', key, body: request },
    ...Array(3).fill({ operation: 'receipt', key, body: { ...request, action: 'PAYOUT' } })]);
});

test('tải lại khi chờ chi chỉ đọc lịch sử, thu hồi quyền phải xóa dữ liệu cũ', async ({ page }) => {
  const { signInAndRead, pay, lookup, search, calls, revoke } = await openSettlement(page);
  await page.reload();
  await signInAndRead();
  const history = page.getByRole('region', { name: 'Quyết toán COD', exact: true });
  await expect(history.getByRole('status')).toContainText('Chờ kết quả chi');
  await checkFreight(page, false);
  await expect(pay).toHaveCount(0);
  await expect(lookup).toHaveCount(0);
  revoke();
  await search.click();
  await expect(page.getByRole('alert')).toContainText('Không thể truy cập quyết toán');
  await expect(history).toHaveCount(0);
  await expect(page.locator('body')).not.toContainText(id(3));
  expect(calls.map(call => call.operation)).toEqual(['payout', 'receipt', 'receipt']);
});
