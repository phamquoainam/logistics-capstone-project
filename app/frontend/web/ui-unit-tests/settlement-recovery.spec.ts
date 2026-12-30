import { expect, test, type Page } from '@playwright/test';
import { build } from 'vite';
import react from '@vitejs/plugin-react';
import { businessContextsFixture, organizationA, organizationB } from './support/business-fixture';
import { financeFixture, reportingContext } from './support/business-report-fixture';
import { businessToolsFixture, toolsContext, toolsDraft, toolsItem, toolsPage } from './support/business-tools-fixture';

// Browser regression only. All requests are intercepted, including the TEST login.
const origin = 'https://finance.example.invalid';
const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const assets = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const result = await build({
    configFile: false, logLevel: 'error', plugins: [react()],
    define: {
      'import.meta.env.VITE_PORTAL_MODE': '"customer"',
      'import.meta.env.VITE_CASHIER_JOURNAL': '"TEST"',
      'import.meta.env.VITE_CASHIER_STATION_ID': JSON.stringify(id(41)),
      'import.meta.env.VITE_CASHIER_STATION_NAME': JSON.stringify('Trạm kiểm thử'),
      'import.meta.env.VITE_CASHIER_TIME_ZONE': '"Asia/Ho_Chi_Minh"',
      'import.meta.env.VITE_RECONCILIATION_ORGANIZATION_ID': JSON.stringify(id(1)),
      'import.meta.env.VITE_RECONCILIATION_PREVIEW': '"TEST"',
      'import.meta.env.VITE_RECONCILIATION_READ': '"TEST"',
      'import.meta.env.VITE_SETTLEMENT_HISTORY': '"TEST"',
      'import.meta.env.VITE_SETTLEMENT_PAYOUT': '"TEST"',
      'import.meta.env.VITE_MERCHANT_STATEMENTS': '"TEST"',
      'import.meta.env.VITE_FINANCE_REVIEW_EVIDENCE': '"TEST"',
      'import.meta.env.VITE_FINANCE_CONTROL_REVISIONS': '"TEST"',
      'import.meta.env.VITE_FINANCE_DISCREPANCY_RESOLUTION': '"TEST"',
      'import.meta.env.VITE_FREIGHT_DEDUCTION_APPROVAL': '"TEST"',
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

for (const width of [1280,390]) test('Finance review keeps one original write and looks up before freight approval at '+width,async({page})=>{
  await page.setViewportSize({width,height:844});
  const calls:{path:string;body:unknown;key:string|undefined}[]=[];
  const unexpected:string[]=[];
  await page.route('**/*',route=>{
    const request=route.request(),url=new URL(request.url()),path=url.pathname;
    if(url.origin!==origin || url.search){unexpected.push('foreign/query');return route.abort();}
    if(!path.startsWith('/api/')){
      const asset=assets.get(path.startsWith('/finance/')?'/index.html':path);
      return asset?route.fulfill(asset):route.abort();
    }
    if(path==='/api/v1/finance-auth/csrf')return route.fulfill({json:{csrfToken:'s'.repeat(24)}});
    if(path==='/api/v1/finance-auth/login')return route.fulfill({json:{accountId:id(60),accessToken:'x'.repeat(120),expiresAt:new Date(Date.now()+300000).toISOString()}});
    calls.push({path,body:request.postDataJSON(),key:request.headers()['idempotency-key']});
    if(path.endsWith('/exceptions/resolve'))return route.fulfill({headers:{'Cache-Control':'no-store'},
      json:{caseId:id(76),revision:2,receiptId:id(79),recordedAt:'2026-12-20T05:44:34Z'}});
    if(path.endsWith('/review-evidence/record'))return route.abort('failed');
    if(path.endsWith('/review-evidence/receipt'))return route.fulfill({headers:{'Cache-Control':'no-store'},json:{id:id(66),revision:2}});
    if(path===`/api/v1/finance-operations/freight/${id(67)}/approve`)
      return route.fulfill({headers:{'Cache-Control':'no-store'},json:{id:id(69),revision:1,approvedVnd:'53000'}});
    unexpected.push(path);return route.abort();
  });
  await page.goto(origin+'/finance/reconciliation');
  await page.getByLabel('Email nhân viên').fill('reviewer@example.invalid');
  await page.getByLabel('Mật khẩu',{exact:true}).fill('Synthetic-Password-Only');
  await page.getByRole('button',{name:'Đăng nhập',exact:true}).click();
  const form=page.getByRole('region',{name:'Xác nhận hồ sơ Finance',exact:true});
  await form.getByLabel('Mã hồ sơ được phân công').fill(id(61));
  await form.getByLabel('Phiên bản hồ sơ',{exact:true}).fill('1');
  await form.getByLabel('Mã chứng từ đối chứng').fill(id(62));
  await form.getByLabel('Phiên bản chứng từ',{exact:true}).fill('1');
  await form.getByLabel('Mã thao tác được phân công').fill(id(65));
  await form.getByRole('checkbox').check();
  await form.getByRole('button',{name:'Xác nhận hồ sơ',exact:true}).click();
  await expect(form.getByText('Yêu cầu đang chờ xác minh kết quả')).toBeVisible();
  await expect(form.getByRole('button',{name:'Xác nhận hồ sơ',exact:true})).toHaveCount(0);
  await form.getByRole('button',{name:'Tra biên nhận gốc',exact:true}).click();
  await expect(form.getByRole('status')).toHaveText('Đã có biên nhận xác nhận');
  await form.getByRole('combobox',{name:'Nghiệp vụ',exact:true}).selectOption('FREIGHT');
  await form.getByLabel('Mã nghĩa vụ cước').fill(id(67));
  await form.getByLabel('Mã biên nhận đối chứng số dư').fill(id(68));
  await form.getByLabel('Phiên bản chứng từ',{exact:true}).fill('1');
  await form.getByLabel('Mã thao tác được phân công').fill(id(70));
  await form.getByRole('checkbox').check();
  await form.getByLabel('Phiên bản chứng từ',{exact:true}).fill('2');
  await expect(form.getByRole('checkbox')).not.toBeChecked();
  await form.getByLabel('Phiên bản chứng từ',{exact:true}).fill('1');
  await form.getByRole('checkbox').check();
  await form.getByRole('button',{name:'Duyệt cước khấu trừ',exact:true}).click();
  await expect(form.getByRole('status')).toHaveText('Đã có biên nhận xác nhận');
  await expect(form.getByText(/53.000/)).toBeVisible();
  expect(calls.map(c=>c.path.split('/').at(-1))).toEqual(['record','receipt','approve']);
  expect(calls[0].body).toEqual(calls[1].body);
  expect(calls.map(c=>c.key)).toEqual([id(65),id(65),id(70)]);
  expect(calls[2].body).toEqual({reviewId:id(68),reviewRevision:1});
  await form.getByRole('combobox',{name:'Nghiệp vụ',exact:true}).selectOption('RESOLVE');
  await form.getByLabel('Mã hồ sơ được phân công').fill(id(76));
  await form.getByLabel('Mã biên nhận điều chỉnh').fill(id(77));
  await form.getByLabel('Mã thao tác được phân công').fill(id(78));
  const resolve = form.getByRole('button',{name:'Giải quyết chênh lệch',exact:true});
  await expect(resolve).toBeDisabled();
  await form.getByRole('checkbox').check();
  await resolve.click();
  await expect(form.getByText(id(79))).toBeVisible();
  await expect(resolve).toBeDisabled();
  expect(calls[3]).toEqual({path:'/api/v1/finance-operations/organizations/'+id(1)+'/reconciliation/exceptions/resolve',
    body:{caseId:id(76),caseRevision:1,correctingReceiptId:id(77)},key:id(78)});
  expect(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth)).toBe(true);
  expect(unexpected).toEqual([]);
});

for (const width of [1280, 390]) test('Cashier and reconciliation keep their own admission after navigation at ' + width, async ({page}) => {
  await page.setViewportSize({width, height: 844});
  const unexpected: string[] = [];
  let denied = 0;
  await page.route('**/*', route => {
    const request = route.request(), url = new URL(request.url());
    if (url.origin !== origin || url.search) { unexpected.push('foreign'); return route.abort(); }
    const path = url.pathname;
    if (!path.startsWith('/api/')) {
      const asset = assets.get(path.startsWith('/finance/') ? '/index.html' : path);
      return asset ? route.fulfill(asset) : route.abort();
    }
    if (path === '/api/v1/finance-auth/csrf') return route.fulfill({ json: {csrfToken:'s'.repeat(24)} });
    if (path === '/api/v1/finance-auth/refresh' && request.method() === 'POST') {
      denied++;
      return route.fulfill({status:401, json:{code:'SESSION_INVALID'}});
    }
    unexpected.push(path);
    return route.abort();
  });
  await page.goto(origin + '/finance/reconciliation');
  const menu = page.getByRole('navigation',{name:'Menu phân hệ'});
  for (const [hint, name, target] of [
    ['Đăng nhập để tra cứu các kỳ đối soát', 'Sổ nộp COD', 'cashier'],
    ['Dùng tài khoản Finance được phân công tại trạm', 'Đối soát COD', 'reconciliation'],
  ]) {
    await expect(page.getByText(hint,{exact:false})).toBeVisible();
    await expect(page.getByLabel('Email nhân viên')).toBeVisible();
    await expect(page.getByRole('button',{name:/Kích hoạt/})).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    const toggle = page.getByRole('button',{name:'Mở menu nội bộ'});
    if (await toggle.isVisible()) await toggle.click();
    await menu.getByRole('link',{name,exact:true}).click();
    await expect(page).toHaveURL(origin + '/finance/' + target);
  }
  await expect(page.getByText('Đăng nhập để tra cứu các kỳ đối soát',{exact:false})).toBeVisible();
  expect(denied).toBe(1);
  expect(unexpected).toEqual([]);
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
  const dialog = page.getByRole('dialog', { name: 'Xác nhận chi mô phỏng' });
  await expect(dialog).toBeVisible();
  await dialog.getByRole('button', { name: 'Quay lại' }).click();
  expect(calls.filter(c => c.operation === 'payout')).toHaveLength(0);
  await pay.click();
  await dialog.getByRole('button', { name: 'Chi mô phỏng', exact: true }).click();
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

test('Merchant links COD to the exact shipment and whole period, hides mismatches and revoked data', async ({ page, context }) => {
  await businessToolsFixture(context);
  const item = toolsItem(), shipment = item.record.shipment, amountVnd = '345678';
  const summary = { organization: organizationA, settlement: id(3), businessDate: '2026-12-18',
    grossVnd: '691356', deductionsVnd: '50000', netVnd: '641356', payment: 'PAID' };
  const prefix = '/api/v1/customer/organizations/' + organizationA + '/cod-statements/';
  let response: 'hold' | 'paid' | 'other' | 'revoked' = 'hold';
  let financeRead = false;
  await page.route('**/*', route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    if (url.origin !== origin) return route.abort();
    if (!path.startsWith('/api/')) {
      const file = assets.get(path.startsWith('/merchant/') ? '/index.html' : path);
      return file ? route.fulfill(file) : route.abort();
    }
    const reply = (json: unknown, status = 200, etag?: string) => route.fulfill({ status, json,
      headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) } });
    if (path.endsWith('/business-contexts')) return reply({ schemaVersion: 'BUSINESS_CONTEXTS_V1',
      items: [{ ...toolsContext, permissions: [...toolsContext.permissions, 'cod.statement.read', ...(financeRead ? ['shipment.finance.read'] : [])] }] });
    if (path.endsWith('/shipments/' + shipment.id)) return reply(item.record, 200, '"v1"');
    if (path.endsWith('/shipments')) return reply(toolsPage([item]));
    if (path.endsWith('/shipment-preparations/' + shipment.preparationId))
      return reply({ ...toolsDraft(), input: shipment.input, state: 'BOOKED', version: 2, allowedActions: [] }, 200, '"v2"');
    if (!path.startsWith(prefix)) return route.fallback();
    expect(url.search).toBe('');
    expect(request.method()).toBe('POST');
    expect(request.headers()['x-csrf-token']).toBe('synthetic-csrf');
    if (path === prefix + 'shipment') {
      expect(request.postDataJSON()).toEqual({ shipment: shipment.id });
      if (response === 'revoked') return reply({ code: 'RESOURCE_NOT_FOUND' }, 404);
      const hold = response === 'hold';
      return reply({ organization: organizationA, shipment: shipment.id, amountVnd, collected: true, remitted: !hold,
        reconciliation: hold ? 'HOLD' : 'MATCHED', settlement: hold ? null : summary.settlement,
        businessDate: hold ? null : summary.businessDate, payment: hold ? null : summary.payment });
    }
    expect(path).toBe(prefix + 'detail');
    expect(request.postDataJSON()).toEqual({ settlementId: summary.settlement });
    return reply({ summary, shipments: [{ reference: response === 'other' ? id(27) : shipment.id, amountVnd },
      { reference: id(28), amountVnd }], deductions: [{ reference: id(5), amountVnd: '50000' }] });
  });
  await page.setViewportSize({ width: 360, height: 820 });
  const path = '/merchant/' + organizationA + '/shipments/' + shipment.id + '?tab=fees';
  await page.goto(origin + path);
  const panel = page.getByRole('region', { name: 'Đối soát COD' });
  await expect(page.getByRole('heading', { name: 'Cước & COD', exact: true })).toBeVisible();
  await expect(panel).toHaveCount(0);
  financeRead = true;
  await page.reload();
  await panel.getByRole('button', { name: 'Tra cứu COD theo vận đơn' }).click();
  await expect(panel).toContainText('Tạm giữ');
  const statement = panel.getByRole('button', { name: 'Xem bản kê cả kỳ' });
  await expect(statement).toHaveCount(0);
  response = 'paid';
  await panel.getByRole('button', { name: 'Tải lại thông tin COD' }).click();
  await statement.click();
  await expect(panel.getByRole('link', { name: shipment.id })).toHaveAttribute('href', path);
  await expect(panel).toContainText('641.356');
  if (process.env.GOAL25_SCREENSHOTS) await page.screenshot({
    path: process.env.GOAL25_SCREENSHOTS + '/merchant-cod.png', fullPage: true, animations: 'disabled',
  });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  response = 'other';
  await statement.click();
  await expect(panel.getByRole('alert')).toContainText('Chưa đối chiếu');
  await expect(panel.getByRole('table')).toHaveCount(0);
  response = 'revoked';
  await panel.getByRole('button').click();
  await expect(panel).toContainText('Không có thông tin COD');
  await expect(panel).not.toContainText('345.678');
});

test('bản kê theo tổ chức chỉ hiện số đã đối chiếu và xóa kết quả khi mất quyền', async ({ page }) => {
  const businessDate = '2026-12-17';
  const summary = { organization: organizationA, settlement: id(3), businessDate, grossVnd: '36000',
    deductionsVnd: '6000', netVnd: '30000', payment: 'AWAITING_RESULT' };
  const prefix = '/api/v1/customer/organizations/' + organizationA + '/cod-statements/';
  const calls: string[] = [];
  let response: 'paid' | 'other' | 'revoked' = 'paid';
  await page.route('**/*', route => {
    const req = route.request(), url = new URL(req.url());
    if (url.origin === origin && req.method() === 'GET'
        && url.pathname === '/api/v1/merchant-organizations/' + organizationA + '/shipping-finance') {
      return route.fulfill({ json: financeFixture(url.searchParams), headers: { 'Cache-Control': 'no-store' } });
    }
    if (url.origin !== origin || url.search) return route.abort();
    const path = url.pathname;
    if (!path.startsWith('/api/')) {
      const file = assets.get(path.startsWith('/merchant/') ? '/index.html' : path);
      return file ? route.fulfill(file) : route.abort();
    }
    const json = (value: unknown, status = 200) => route.fulfill({ status, json: value,
      headers: { 'Cache-Control': 'no-store' } });
    if (path.endsWith('/csrf')) return json({ challenge: 'synthetic-business-csrf' });
    if (path.endsWith('/refresh')) return json({ accountId: id(1), accessToken: 'synthetic-business-access',
      expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return json({ accountId: id(1), displayName: 'Synthetic Customer',
      verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
    if (path.endsWith('/business-contexts')) return json({ schemaVersion: 'BUSINESS_CONTEXTS_V1',
      items: businessContextsFixture.map(c => c.organizationId === organizationA
        ? { ...c, permissions: [...reportingContext.permissions, 'cod.statement.read'] } : c) });
    if (!path.includes('/cod-statements/')) return json({ code: 'RESOURCE_NOT_FOUND' }, 404);
    calls.push(path);
    expect(req.method()).toBe('POST');
    expect(req.headers()['x-csrf-token']).toBe('synthetic-business-csrf');
    if (path === prefix + 'list') {
      expect(req.postDataJSON()).toEqual({ businessDate });
      return json([summary]);
    }
    expect(path).toBe(prefix + 'detail');
    expect(req.postDataJSON()).toEqual({ settlementId: summary.settlement });
    if (response === 'revoked') return json({ code: 'RESOURCE_NOT_FOUND' }, 404);
    return json({ summary: { ...summary, payment: 'PAID',
      organization: response === 'other' ? organizationB : organizationA },
      shipments: [{ reference: id(4), amountVnd: '36000' }],
      deductions: [{ reference: id(5), amountVnd: '6000' }] });
  });
  const view = page.getByRole('region', { name: 'Bản kê COD' });
  const search = view.getByRole('button');
  await page.goto(origin + '/merchant/' + organizationA + '/finance');
  await page.getByRole('button', { name: 'COD & Đối soát', exact: true }).click();
  await page.getByRole('link', { name: 'Xem bản kê COD', exact: true }).click();
  await expect(page).toHaveURL(origin + '/merchant/' + organizationA + '/statements');
  await expect(page.getByRole('link', { name: 'Bản kê COD', exact: true })).toHaveAttribute('href', '/merchant/' + organizationA + '/statements');
  await view.getByLabel('Ngày đối soát').fill(businessDate);
  await search.click();
  await expect(view.getByText('Đã chi', { exact: true })).toBeVisible();
  await expect(view.locator('dd')).toHaveText([/36\.000/, /6\.000/, /30\.000/]);
  await expect(view.getByRole('table')).toHaveCount(2);
  await page.setViewportSize({ width: 360, height: 800 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  response = 'other';
  await search.click();
  await expect(view.getByRole('alert')).toContainText('Chưa xác minh');
  await expect(view.getByRole('table')).toHaveCount(0);
  response = 'paid';
  await view.getByRole('button', { name: 'Thử lại' }).click();
  await expect(view.getByRole('table')).toHaveCount(2);
  response = 'revoked';
  await search.click();
  await expect(view.getByRole('alert')).toContainText('Không thể xem');
  await expect(view).not.toContainText(summary.settlement);
  await expect(view.getByRole('table')).toHaveCount(0);
  await page.goto(origin + '/merchant/' + organizationB + '/statements');
  await expect(page.getByRole('heading', { name: 'Bản kê COD không khả dụng' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Bản kê COD' })).toHaveCount(0);
  expect(calls).toEqual(Array(4).fill([prefix + 'list', prefix + 'detail']).flat());
});

test('COD overview keeps the business date, shows only verified rows and clears them on denial', async ({ page }) => {
  let denied = false;
  let releasePreview!: () => void;
  const pendingPreview = new Promise<void>(resolve => { releasePreview = resolve; });
  const businessDate = '2026-12-19';
  const lines = ['MATCHED', 'COUNT_PENDING', 'DISCREPANCY'].map((outcome, n) => ({
    shipmentId: id(101+n), expectedVnd: '345678', collectionId: id(201+n), collectedVnd: '345678',
    countReceiptId: n === 1 ? null : id(301+n), acceptedVnd: n === 1 ? null : n === 2 ? '345000' : '345678', outcome,
  }));
  await page.route('**/*', async route => {
    const request = route.request(), url = new URL(request.url()), path = url.pathname;
    if (url.origin !== origin) return route.abort();
    if (!path.startsWith('/api/')) {
      const asset = assets.get(path.startsWith('/finance/') ? '/index.html' : path);
      return asset ? route.fulfill(asset) : route.abort();
    }
    if (path === '/api/v1/finance-auth/csrf') return route.fulfill({json:{csrfToken:'s'.repeat(24)}});
    if (path === '/api/v1/finance-auth/login') return route.fulfill({json:{accountId:id(60), accessToken:'x'.repeat(120), expiresAt:new Date(Date.now()+300000).toISOString()}});
    if (request.method() !== 'POST' || request.postDataJSON().businessDate !== businessDate) return route.abort();
    const headers = { 'Cache-Control':'no-store' };
    if (denied) return route.fulfill({status:403, headers, json:{code:'AUTHORITY_REQUIRED'}});
    if (path.endsWith('/reconciliation/preview')) {
      await pendingPreview;
      return route.fulfill({headers, json:{ businessDate, lineCount:3, matchedCount:1, matchedVnd:'345678', snapshotDigest:'a'.repeat(64) }});
    }
    if (path.endsWith('/reconciliation/history')) return route.fulfill({headers, json:{
      period:{businessDate, periodId:id(80), matchedVnd:'345678', lineCount:3, closedAt:'2026-12-19T15:00:00Z'}, lines, nextShipment:null,
    }});
    return route.abort();
  });
  await page.goto(origin + '/finance/reconciliation?view=overview');
  await page.getByLabel('Email nhân viên').fill('overview@example.invalid');
  await page.getByLabel('Mật khẩu',{exact:true}).fill('Synthetic-Password-Only');
  await page.getByRole('button',{name:'Đăng nhập',exact:true}).click();
  await page.getByLabel('Ngày nghiệp vụ').fill(businessDate);
  const show = page.getByRole('button',{name:'Xem tổng quan'});
  const requested = page.waitForRequest('**/reconciliation/preview');
  await show.click();
  await requested;
  await page.evaluate(() => {
    Object.defineProperty(document, 'hidden', { configurable: true, value: true });
    document.dispatchEvent(new Event('visibilitychange'));
    Reflect.deleteProperty(document, 'hidden');
    document.dispatchEvent(new Event('visibilitychange'));
  });
  await expect(show).toBeEnabled();
  const finished = page.waitForEvent('requestfinished', r => r.url().endsWith('/reconciliation/preview'));
  releasePreview();
  await finished;
  await page.evaluate(() => new Promise<void>(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve()))));
  await expect(page.getByRole('progressbar')).toHaveCount(0);
  await show.click();
  await expect(page.getByRole('progressbar')).toHaveAttribute('value','1');
  await page.getByLabel('Trạng thái kỳ').selectOption('closed');
  await expect(page.getByRole('progressbar')).toHaveCount(0);
  await show.click();
  await expect(page.locator('tbody tr')).toHaveCount(3);
  await expect(page.getByRole('link',{name:/Xem kỳ đối soát/})).toHaveAttribute('href', '/finance/reconciliation?view=history&day=' + businessDate);
  await page.setViewportSize({width:390,height:844});
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  denied = true;
  await show.click();
  await expect(page.getByRole('alert')).toBeVisible();
  await expect(page.locator('tbody tr')).toHaveCount(0);
});
