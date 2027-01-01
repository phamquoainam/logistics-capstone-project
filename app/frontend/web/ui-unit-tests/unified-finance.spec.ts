import { expect, test } from '@playwright/test';
import { build } from 'vite';
import react from '@vitejs/plugin-react';

// Intercepted browser tests for scope selection and original-key recovery only.
const origin = 'https://finance.example.invalid';
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const assets = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const result = await build({
    configFile: false, logLevel: 'error', plugins: [react()],
    define: {
      'import.meta.env.VITE_PORTAL_MODE': '"customer"',
      'import.meta.env.VITE_UNIFIED_COD': '"TEST"',
      'import.meta.env.VITE_RECONCILIATION_PREVIEW': '"TEST"',
      'import.meta.env.VITE_RECONCILIATION_CLOSE': '"TEST"',
      'import.meta.env.VITE_RECONCILIATION_READ': '"TEST"',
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

for (const personal of [true,false]) test('Finance closes the assigned ' + (personal ? 'personal' : 'merchant')
    + ' period once and recovers without retargeting', async ({ page }) => {
  await page.setViewportSize({ width: personal ? 390 : 1280, height: 880 });
  const paths: string[] = [];
  const businessDate = '2026-12-18', snapshotDigest = 'ab'.repeat(32);
  const prefix = '/api/v1/finance-operations/' + (personal ? 'beneficiaries/' : 'organizations/') + id(1) + '/reconciliation/';
  await page.route('**/*', route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    if (url.origin !== origin) return route.abort();
    if (path.startsWith('/media/argo/') && /^[-.a-z0-9]+$/i.test(path.slice(12))) return route.fulfill({ path: 'public' + path });
    if (!path.startsWith('/api/')) {
      const asset = assets.get(path.startsWith('/finance/') ? '/index.html' : path);
      return asset ? route.fulfill(asset) : route.abort();
    }
    const json = (value: unknown) => route.fulfill({ json: value, headers: { 'Cache-Control': 'no-store' } });
    if (path.endsWith('/csrf')) return json({ csrfToken: 't'.repeat(24) });
    if (path.endsWith('/login')) return json({ accountId: id(6), accessToken: 'x'.repeat(120),
      expiresAt: new Date(Date.now() + 300000).toISOString() });
    paths.push(path);
    expect(url.search).toBe('');
    if (path === prefix + 'preview' && paths.length === 1) return route.fulfill({
      status: personal ? 503 : 403, json: { code: personal ? 'RECONCILIATION_PREVIEW_UNAVAILABLE' : 'ACCESS_DENIED' },
    });
    if (path === prefix + 'preview') return json({ businessDate, lineCount: 2, matchedCount: 1, matchedVnd: '100000', snapshotDigest });
    expect(request.headers()['idempotency-key']).toBe(id(2));
    expect(request.postDataJSON()).toEqual({ businessDate, snapshotDigest });
    if (path === prefix + 'close') return route.abort('failed');
    if (path === prefix + 'receipt') return json({ periodId: id(3), businessDate, closedAt: '2026-12-19T01:00:01Z',
      lineCount: 2, matchedVnd: '100000' });
    return route.abort();
  });
  await page.goto(origin + '/finance/reconciliation?view=preview');
  await page.getByRole('combobox', { name: 'Người hưởng', exact: true }).selectOption(personal ? 'PERSONAL' : 'MERCHANT');
  await page.getByLabel(personal ? 'Mã người hưởng' : 'Mã tổ chức').fill(id(1));
  await page.getByRole('button', { name: 'Tiếp tục' }).click();
  await page.getByLabel('Email nhân viên').fill('finance@example.invalid');
  await page.getByLabel('Mật khẩu', { exact: true }).fill('Synthetic-Password-Only');
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByLabel('Ngày nghiệp vụ', { exact: true }).fill(businessDate);
  await page.getByRole('button', { name: 'Tra cứu', exact: true }).click();
  await expect(page.getByText(personal ? /kiểm tra chứng từ thu/ : /không có quyền xem kỳ đối soát/)).toBeVisible();
  await expect(page.getByLabel('Mã thao tác chốt kỳ hoặc quyết toán')).toHaveCount(0);
  await page.getByRole('button', { name: 'Tra cứu', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Chốt kỳ', exact: true })).toHaveCount(0);
  await page.getByLabel('Mã thao tác chốt kỳ hoặc quyết toán').fill(id(2));
  await page.getByRole('checkbox').check();
  if (process.env.FINANCE_VISUAL_DIR) await page.screenshot({ path: process.env.FINANCE_VISUAL_DIR + (personal ? '/personal.png' : '/merchant.png'), fullPage: true });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Chốt kỳ', exact: true }).click();
  await page.getByRole('button', { name: /Tra biên nhận/ }).click();
  await expect(page.getByText('Đã chốt kỳ 18/12/2026')).toBeVisible();
  expect(paths).toEqual(['preview','preview','close','receipt'].map(step => prefix + step));
  expect(page.url()).not.toContain(id(1));
  expect(page.url()).not.toContain(id(2));
});
