import { openStationTracking } from './support/station-only-tracking';
import { test, expect } from '@playwright/test';
import type { Request, Response, Page } from '@playwright/test';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { observeAssignmentTiming } from './support/customer-facility-timing';

let timing: ReturnType<typeof observeAssignmentTiming> | undefined;
test.beforeEach(({ page }) => { timing = observeAssignmentTiming(page, 'intake'); });
test.afterEach(({}, info) => { timing?.finish(info.status ?? 'interrupted'); });

test('verified Operations Staff accepts both real Customer parcels at its assigned Station without changing UNPAID', async ({ browser, page, context }) => {
  const origin = new URL(process.env.S003_BROWSER_ORIGIN ?? '').origin;
  const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const organization = process.env.S003_OPERATIONS_BUSINESS_ORGANIZATION;
  const cancellationTest = process.env.S003_PRE_INTAKE_TEST === 'true';
  const returnSource = process.env.S003_RETURN_SOURCE === 'true';
  const batch = process.env.S003_COD_BATCH === 'BL501';
  if (batch && (!organization || process.env.S003_COD_INTAKE !== '1' || process.env.V1B_CAPTURE_OWNED_PG18 === '1'))
    throw new Error('COD_BATCH_REQUIRES_BUSINESS_TEST');
  if (returnSource && (!organization || cancellationTest || process.env.S003_COD_INTAKE === '1')) throw new Error('RETURN_SOURCE_SCOPE');
  if (cancellationTest && process.env.S003_COD_INTAKE === '1') throw new Error('MIXED_TEST_SCOPE');
  if (organization && !/^[a-f0-9-]{36}$/.test(organization)) throw new Error('OWNED_BUSINESS_CONTEXT_REQUIRED');
  const protocol: { method: string; path: string; status: number; etag: string | null; key: string | null }[] = [];
  const trace = { phase: 'STARTED', actorId: '', siteId: '', shipmentId: '', otherShipmentId: '', otherParcelIds: [] as string[], parcelIds: [] as string[], scanIds: [] as string[], acceptanceId: '', eventIds: [] as string[], labelSha256: '', protocol };
  const saveTrace = (phase: string) => { trace.phase = phase;writeFileSync(directory + '/personal-operations-trace.json', JSON.stringify(trace)); };
  // Closed HTTP metadata only: retain causal session-reload evidence without tokens,
  // cookies, bodies, snippets or private UI values when an upstream assertion fails.
  const sessionProtocol: { method: string; path: string; status: number }[] = [];
  page.on('response', response => {
    const path = new URL(response.url()).pathname;
    if (!/^\/api\/v1\/ops-auth\/(csrf|login|refresh|me)$/.test(path) && path !== '/api/v1/ops/sites') return;
    sessionProtocol.push({ method: response.request().method(), path, status: response.status() });
    writeFileSync(directory + '/operations-session-protocol-safe.json', JSON.stringify({ sessionProtocol }));
  });
  async function observe(response: Response) {
    protocol.push({ method: response.request().method(), path: new URL(response.url()).pathname, status: response.status(), etag: response.headers().etag ?? null, key: response.request().headers()['idempotency-key'] ?? null });
  }
  async function capturedDatabase(phase: 'before' | 'after') {
    if (process.env.V1B_CAPTURE_OWNED_PG18 !== '1') return;
    const file = directory + '/personal-pg18-' + phase + '.json';
    await expect.poll(() => existsSync(file), { timeout: 10000 }).toBe(true);
    const db = JSON.parse(readFileSync(file, 'utf8')) as { shipmentId: string; actorId: string; siteId: string; parcelIds: string[]; acceptanceCount: number; custodyCount: number; trackingCount: number; bookingCarrierState: string; paymentState: string; acceptanceId: string | null; eventId: string | null; receiptTargetId: string | null; auditCount: number };
    expect(db.shipmentId).toBe(trace.shipmentId);expect(db.actorId).toBe(trace.actorId);expect(db.siteId).toBe(trace.siteId);expect(db.parcelIds.slice().sort()).toEqual(trace.parcelIds.slice().sort());expect(db.bookingCarrierState).toBe('NOT_ACCEPTED');expect(db.paymentState).toBe('UNPAID');
    expect(db.acceptanceCount).toBe(phase === 'before' ? 0 : 1);expect(db.custodyCount).toBe(phase === 'before' ? 0 : 2);expect(db.trackingCount).toBe(phase === 'before' ? 0 : 1);
    if (phase === 'after') { expect(db.acceptanceId).toBe(trace.acceptanceId);expect(db.receiptTargetId).toBe(trace.acceptanceId);expect(trace.eventIds).toContain(db.eventId);expect(db.auditCount).toBe(1); }
  }
  const inbox = new URL(process.env.S003_BROWSER_INBOX ?? '');
  if (inbox.protocol !== 'http:' || inbox.hostname !== '127.0.0.1' || inbox.pathname !== '/') throw new Error('OWNED_INBOX_REQUIRED');
  let invitation = '', access = '';
  await expect.poll(async () => {
    const response = await fetch(new URL('/mail/0', inbox), { headers: { 'X-Owned-Inbox-Nonce': process.env.S003_BROWSER_INBOX_NONCE ?? '' }, signal: AbortSignal.timeout(3000) }).catch((failure: unknown) => {
      if (failure instanceof DOMException && failure.name === 'TimeoutError') return undefined;
      throw failure;
    });
    if (!response || response.status === 202) return false;
    if (response.status !== 200) throw new Error('OPS_INBOX_FAILED');
    const v: unknown = await response.json();
    if (!v || typeof v !== 'object' || !('invitation' in v) || typeof v.invitation !== 'string' || !v.invitation.startsWith(origin + '/ops/activate#proofId=')) throw new Error('OPS_INBOX_INVALID');
    invitation = v.invitation; return true;
  }, { timeout: 15000 }).toBe(true);
  await page.goto(invitation); invitation = '';
  await expect(page).toHaveURL(origin + '/ops/activate');
  await page.getByLabel('Mật khẩu mới', { exact: true }).fill('Synthetic browser Operations password!9');
  await page.getByLabel('Nhập lại mật khẩu', { exact: true }).fill('Synthetic browser Operations password!9');
  await page.getByRole('button', { name: 'Kích hoạt tài khoản', exact: true }).click();
  await expect(page).toHaveURL(origin + '/ops/login');
  page.on('response', response => { if (response.url() === origin + '/api/v1/ops-auth/login' && response.ok()) void response.json().then((v: { accessToken: string }) => { access = v.accessToken; }); });
  await page.getByLabel('Email nhân viên').fill('browser-operations@example.invalid');
  await page.getByLabel('Mật khẩu', { exact: true }).fill('Synthetic browser Operations password!9');
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Tiếp nhận tại Station', exact: true })).toBeVisible();
  await expect.poll(() => access.length > 100).toBe(true);
  const me = await page.request.get('/api/v1/ops-auth/me', { headers: { Authorization: 'Bearer ' + access, Origin: origin } });expect(me.status()).toBe(200);trace.actorId = (await me.json() as { accountId: string }).accountId;
  await expect.poll(async () => {
    const r = await page.request.get('/api/v1/ops/sites', { headers: { Authorization: 'Bearer ' + access, Origin: origin } });
    if (r.status() !== 200) return false;
    const sites = (await r.json() as { sites: { id: string }[] }).sites;if (sites.length === 1) trace.siteId = sites[0].id;return sites.length === 1;
  }).toBe(true);
  await page.reload(); await expect(page.locator('#intake-station')).toHaveValue('SIM-DROP-A1');
  for (const name of ['__Host-argopost.ops.csrf', '__Host-argopost.ops.refresh']) expect((await context.cookies()).find(c => c.name === name)).toMatchObject({ secure: true, httpOnly: true, sameSite: 'Strict', path: '/' });
  expect((await context.cookies()).some(c => c.name.includes('customer.refresh') || c.name.includes('staff.refresh'))).toBe(false);
  expect(await page.evaluate(() => [localStorage.length, sessionStorage.length])).toEqual([0, 0]);
  expect((await page.request.get('/api/v1/customer-auth/me', { headers: { Authorization: 'Bearer ' + access, Origin: origin } })).status()).toBe(401);
  expect((await page.request.get('/api/v1/staff-auth/me', { headers: { Authorization: 'Bearer ' + access, Origin: origin } })).status()).toBe(401);
  const customer = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });
  try {
    const sender = await customer.newPage();
    await sender.goto('/login'); await sender.getByLabel('Email đã xác minh').fill('customer@example.invalid'); await sender.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await sender.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
    await expect(sender).toHaveURL(/\/personal/);
    type BookingSource = 'PRIMARY' | 'SHADOW' | 'THIRD';
    async function openBookingForm(creator: Page, source: BookingSource) {
      const started = performance.now();
      const events: { endpoint: string; event: 'REQUEST' | 'RESPONSE' | 'FAILED'; elapsedMs: number; status?: number }[] = [];
      const record = (request: Request, event: 'REQUEST' | 'RESPONSE' | 'FAILED', status?: number) => {
        const url = new URL(request.url());
        if (url.origin !== origin || events.length >= 18) return;
        const endpoint = !organization && url.pathname === '/api/v1/customer/shipping-catalog'
          ? 'shipping-catalog' : /^\/api\/v1\/customer-auth\/(csrf|refresh|me)$/.exec(url.pathname)?.[1];
        if (!endpoint || request.method() !== (endpoint === 'refresh' ? 'POST' : 'GET')) return;
        events.push({ endpoint, event, elapsedMs: Math.round(performance.now() - started), status });
      };
      const requested = (request: Request) => record(request, 'REQUEST');
      const responded = (response: Response) => record(response.request(), 'RESPONSE', response.status());
      const failed = (request: Request) => record(request, 'FAILED');
      creator.on('request', requested);
      creator.on('response', responded);
      creator.on('requestfailed', failed);
      let stage: 'NAVIGATION' | 'WAITING_FOR_FORM' | 'FORM_READY' = 'NAVIGATION';
      try {
        await creator.goto(organization ? '/merchant/' + organization + '/create' : '/personal/lookup?view=estimate');
        stage = 'WAITING_FOR_FORM';
        if (organization) {
          await expect(creator.locator('#sender-name')).toBeEditable();
        } else {
          await creator.getByLabel('Nơi gửi', { exact: true }).selectOption('SIM-A1');
          await creator.getByLabel('Nơi nhận', { exact: true }).selectOption('SIM-A2');
        }
        stage = 'FORM_READY';
      } finally {
        creator.off('request', requested);
        creator.off('response', responded);
        creator.off('requestfailed', failed);
        // Diagnostic only. Never include credentials, IDs, URLs or response contents.
        try {
          const prefix = organization ? '/business-create-session-' : '/personal-estimate-session-';
          writeFileSync(directory + prefix + source.toLowerCase() + '-safe.json',
            JSON.stringify({ source, stage, elapsedMs: Math.round(performance.now() - started), events }));
        } catch {
          console.warn(organization ? 'BUSINESS_CREATE_SESSION_TRACE_UNAVAILABLE' : 'PERSONAL_ESTIMATE_SESSION_TRACE_UNAVAILABLE');
        }
      }
    }
    async function reviewPreparation(creator: Page, source: BookingSource) {
      const started = performance.now();
      const events: { method: 'POST' | 'GET'; event: string; elapsedMs: number; status?: number }[] = [];
      const elapsedMs = () => Math.round(performance.now() - started);
      const record = (request: Request, event: string, status?: number) => {
        if (!organization || events.length >= 24) return;
        const url = new URL(request.url());
        if (url.origin !== origin) return;
        const method = request.method();
        const path = '/api/v1/merchant-organizations/' + organization + '/shipment-preparations';
        if (method !== 'POST' && method !== 'GET') return;
        if (method === 'POST' ? url.pathname !== path :
          method !== 'GET' || !url.pathname.startsWith(path + '/') ||
          !/^[\da-f-]{36}$/i.test(url.pathname.slice(path.length + 1))) return;
        events.push({ method, event, elapsedMs: elapsedMs(), status });
      };
      const requested = (request: Request) => record(request, 'REQUEST');
      const responded = (response: Response) => record(response.request(), 'RESPONSE', response.status());
      const finished = (request: Request) => record(request, 'FINISHED');
      const failed = (request: Request) => record(request,
        /ABORTED|CANCELLED|CANCELED/i.test(request.failure()?.errorText ?? '') ? 'CANCELLED' : 'FAILED');
      let stage = 'SUBMIT';
      if (organization) {
        creator.on('request', requested);
        creator.on('response', responded);
        creator.on('requestfinished', finished);
        creator.on('requestfailed', failed);
      }
      try {
        await creator.getByRole('button', { name: organization ? 'Xem lại thông tin' : 'Tiếp tục báo giá →', exact: true }).click();
        stage = 'WAITING_FOR_REVIEW';
        await expect(creator.getByRole('heading', { name: organization ? 'Xác nhận thông tin doanh nghiệp' : 'Xác nhận thông tin & báo giá', exact: true })).toBeVisible();
        stage = 'REVIEW_READY';
      } finally {
        if (organization) {
          creator.off('request', requested);
          creator.off('response', responded);
          creator.off('requestfinished', finished);
          creator.off('requestfailed', failed);
          try {
            writeFileSync(directory + '/business-review-' + source.toLowerCase() + '-safe.json',
              JSON.stringify({ source, stage, elapsedMs: elapsedMs(), events }), { flag: 'wx', mode: 0o600 });
          } catch { console.warn('BUSINESS_REVIEW_TRACE_UNAVAILABLE'); }
        }
      }
    }
    async function createBooking(creator: Page, source: BookingSource) {
    if (returnSource && source === 'PRIMARY') {
      await creator.goto('/merchant/' + organization + '/facilities');
      await creator.getByRole('button', { name: 'Thêm địa điểm', exact: true }).click();
      await creator.getByLabel('Tên địa điểm', { exact: true }).fill('Synthetic site');
      await creator.getByLabel('Mã địa điểm', { exact: true }).fill('RETURN-SOURCE');
      for (const [field, value] of [['name', 'Synthetic sender'], ['phone', '0901234567'], ['addressLine', 'Synthetic origin'],
        ['administrativeArea', 'Synthetic area'], ['locality', 'Synthetic locality']])
        await creator.locator('#facility-contact-' + field).fill(value);
      await creator.getByLabel('Khai báo thông tin người gửi', { exact: true }).check();
      await creator.getByLabel('Khai báo liên hệ nhận hoàn riêng', { exact: true }).check();
      const saved = creator.waitForResponse(r => new URL(r.url()).pathname.endsWith('/facilities') && r.request().method() === 'POST');
      await creator.getByRole('button', { name: 'Lưu địa điểm', exact: true }).click();
      expect((await saved).status()).toBe(201);
      await expect(creator.locator('.wf-editor')).toHaveCount(0);
    }
    await openBookingForm(creator, source);
    if (organization) {
      if (cancellationTest || returnSource) {
        await creator.getByRole('button', { name: 'Chọn kho / địa điểm', exact: true }).click();
        creator.once('dialog', async dialog => {
          if (!dialog.message().startsWith('Đổi địa điểm')) { await dialog.dismiss(); return; }
          await dialog.accept();
        });
        await creator.getByRole('button', { name: /Synthetic site/ }).click();
        await expect(creator.getByRole('button', { name: 'Gỡ liên kết địa điểm' })).toBeVisible();
      }
      await creator.getByRole('button', { name: '+ Thêm kiện (tối đa 5)', exact: true }).click();
      for (let i = 0; i < 2; i++) {
        await creator.locator('#weightGrams' + i).fill(i === 0 ? '501' : '500');
        for (const dimension of ['lengthMm', 'widthMm', 'heightMm']) await creator.locator('#' + dimension + i).fill('10');
      }
    } else {
    await creator.getByLabel('Khối lượng kiện 1', { exact: true }).fill('501'); for (const field of ['Dài', 'Rộng', 'Cao']) await creator.getByLabel(field + ' kiện 1', { exact: true }).fill('10');
    await creator.getByRole('button', { name: 'Thêm kiện', exact: true }).click(); await creator.getByLabel('Khối lượng kiện 2', { exact: true }).fill('500'); for (const field of ['Dài', 'Rộng', 'Cao']) await creator.getByLabel(field + ' kiện 2', { exact: true }).fill('10');
    await creator.getByRole('button', { name: 'Tính cước tham khảo', exact: true }).click(); await expect(creator.locator('.st-estimate-total')).toContainText('53.000'); await creator.getByRole('button', { name: 'Dùng thông tin này tạo vận đơn' }).click();
    }
    for (const prefix of ['sender', 'recipient']) for (const [field, value] of [['name', 'Synthetic ' + prefix], ['phone', '0901234567'], ['administrativeArea', 'Synthetic area'], ['locality', 'Synthetic locality'], ['addressLine', 'Synthetic test location']]) await creator.locator('#' + prefix + '-' + field).fill(value);
    for (let i = 0; i < 2; i++) await creator.locator('#parcel-description-' + i).fill('Synthetic ordinary parcel ' + (i + 1));
    await reviewPreparation(creator, source);
    await creator.locator('#pilot-origin').selectOption('SIM-A1'); await creator.locator('#pilot-destination').selectOption('SIM-A2');
    const cod = process.env.S003_COD_INTAKE === '1' && (source === 'PRIMARY' || batch);
    if (cod) {
      expect(organization).toBeTruthy();
      await creator.getByRole('checkbox', { name: 'Thu hộ người gửi (COD)', exact: true }).check();
      await creator.locator('#business-cod-amount').fill('345678');
    }
    await creator.getByLabel('Tôi xác nhận chỉ khai hàng thông thường', { exact: false }).check(); await creator.getByRole('button', { name: 'Lấy báo giá mô phỏng', exact: true }).click(); await expect(creator.locator('.pb-total')).toContainText('53.000');
    if (cod) await expect(creator.locator('.pb-quote .pb-fee-line').filter({ hasText: 'COD' })).toContainText('345.678');
    // Preserve the original UI assertion/timeout; retain only existing private
    // protocol metadata if fresh Booking fails before the Operations/native flow.
    const bookingResponse = creator.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).origin === origin && new URL(response.url()).pathname.endsWith('/bookings'));
    await creator.getByRole('button', { name: 'Xác nhận đặt vận đơn mô phỏng', exact: true }).click(); await creator.getByRole('dialog').getByRole('button', { name: 'Xác nhận tạo đơn', exact: true }).click();
    const booking = await bookingResponse; await observe(booking); saveTrace('BOOKING_RESPONSE');
    expect([200, 201], 'GENUINE_BOOKING_HTTP_SUCCESS').toContain(booking.status());
    await expect(creator.getByRole('heading', { name: organization ? 'Chi tiết vận đơn doanh nghiệp' : 'Chi tiết vận đơn', exact: true })).toBeVisible();
      await creator.getByRole('tab', { name: 'Kiện hàng', exact: true }).click();const parcelCodes = creator.getByRole('tabpanel').locator(organization ? 'code.om-parcel-code' : 'code.sl-code');await expect(parcelCodes).toHaveCount(2);const codes = await parcelCodes.allTextContents();return { id: new URL(creator.url()).pathname.split('/').at(-1)!, codes };
    }
    const booked = await createBooking(sender, 'PRIMARY'), codes = booked.codes;
    trace.shipmentId = new URL(sender.url()).pathname.split('/').at(-1)!;trace.parcelIds = codes.map(code => { const id = code.slice(5);return [id.slice(0, 8), id.slice(8, 12), id.slice(12, 16), id.slice(16, 20), id.slice(20)].join('-'); });
    if (organization) {
      await sender.getByRole('tab', { name: 'Chứng từ', exact: true }).click();
      const downloaded = sender.waitForEvent('download');
      await sender.getByRole('button', { name: 'Tải nhãn tất cả kiện', exact: true }).click();
      const label = await downloaded;expect(label.suggestedFilename()).toBe('argopost-' + trace.shipmentId + '.pdf');
      await label.saveAs(directory + '/business-operations-labels.pdf');
      const bytes = readFileSync(directory + '/business-operations-labels.pdf');expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');trace.labelSha256 = createHash('sha256').update(bytes).digest('hex');
    } else {
    const labelResponse = sender.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/customer/shipments/' + trace.shipmentId + '/labels.pdf');
    await sender.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click();const pdf = await labelResponse;await observe(pdf);expect(pdf.status()).toBe(200);expect(pdf.headers()['content-type']).toBe('application/pdf');expect(pdf.headers()['cache-control']).toContain('no-store');
    const downloaded = sender.waitForEvent('download');await sender.getByRole('link', { name: 'Lưu PDF', exact: true }).click();const label = await downloaded;expect(label.suggestedFilename()).toBe('argopost-simulation-' + trace.shipmentId + '.pdf');await label.saveAs(directory + '/personal-operations-labels.pdf');const bytes = readFileSync(directory + '/personal-operations-labels.pdf');expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');trace.labelSha256 = createHash('sha256').update(bytes).digest('hex');
    }
    saveTrace('BOOKED');await capturedDatabase('before');
    const shadow = await customer.newPage();let other: { id: string; codes: string[] };try { other = await createBooking(shadow, 'SHADOW'); } finally { await shadow.close(); }trace.otherShipmentId = other.id;trace.otherParcelIds = other.codes.map(code => { const id = code.slice(5);return [id.slice(0, 8), id.slice(8, 12), id.slice(12, 16), id.slice(16, 20), id.slice(20)].join('-'); });
    let scanPosts = 0, acceptancePosts = 0;page.on('request', r => { if (r.method() === 'POST') { const path = new URL(r.url()).pathname;if (path.endsWith('/scans')) scanPosts++;if (path.endsWith('/acceptance')) acceptancePosts++; } });
    async function receive(codes: string[], other: { codes: string[] }) {
    scanPosts = 0;
    acceptancePosts = 0;
    await page.locator('#intake-barcode').fill('AP-SIM-' + trace.shipmentId.replaceAll('-', ''));await page.getByRole('button', { name: 'Tra cứu vận đơn', exact: true }).click();await expect(page.locator('.so-intake')).toContainText('0/2 kiện đã scan');expect(scanPosts).toBe(0);
    for (let i = 0; i < codes.length; i++) {
      const scanned = page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname.endsWith('/scans'));
      await page.locator('#intake-barcode').fill(codes[i]); await page.locator('#intake-barcode').press('Enter');const scan = await scanned;await observe(scan);expect(scan.status()).toBe(200);const value = await scan.json() as { id: string; shipmentId: string; parcelId: string };expect(value.shipmentId).toBe(trace.shipmentId);expect(value.parcelId).toBe(trace.parcelIds[i]);trace.scanIds.push(value.id);await expect(page.locator('.so-intake')).toContainText((i + 1) + '/2 kiện đã scan');
      if (i === 0) {
        await expect(page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled();
        await page.locator('#intake-barcode').fill(codes[0]);await page.locator('#intake-barcode').press('Enter');await expect(page.getByRole('status')).toContainText('không ghi scan trùng');await expect(page.locator('.so-intake')).toContainText('1/2 kiện đã scan');expect(scanPosts).toBe(1);
        await page.locator('#intake-barcode').fill(other.codes[0]);await page.locator('#intake-barcode').press('Enter');await expect(page.getByRole('alert')).toContainText('không thuộc vận đơn đang đối chiếu');await expect(page.locator('.so-intake h2')).toContainText(trace.shipmentId.replaceAll('-', ''));await expect(page.locator('.so-intake')).toContainText('1/2 kiện đã scan');expect(scanPosts).toBe(1);
      }
    }
    expect(scanPosts).toBe(2);
    await expect(page.locator('.so-intake .so-heading')).toContainText('Chưa tiếp nhận');
    const historyPath = '/api/v1/ops/sites/' + trace.siteId + '/shipments/' + trace.shipmentId + '/intake-receipt';
    const isHistory = (r: Response) => r.request().method() === 'GET' && r.url() === origin + historyPath;
    async function checkHistory(response: Response) {
      expect(response.status()).toBe(200);
      const history = await response.json();
      expect(history).toMatchObject({ shipmentId: trace.shipmentId, stationCode: 'SIM-DROP-A1',
        acceptance: { actorId: trace.actorId, receipt: { operation: 'ACCEPT', targetId: trace.acceptanceId, shipmentId: trace.shipmentId, outcome: 'COMMITTED' } } });
      expect(history.acceptance.parcels).toHaveLength(2);
      expect(history.acceptance.parcels).toEqual(expect.arrayContaining(trace.parcelIds.map((parcelId, i) =>
        ({ parcelId, scanId: trace.scanIds[i], stationCode: 'SIM-DROP-A1' }))));
    }
    const historyResponse = page.waitForResponse(isHistory);
    const accepted = page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname.endsWith('/acceptance'));
    const receiptResponse = page.waitForResponse(response => new URL(response.url()).pathname.includes('/receipts/'));
    await page.getByRole('checkbox', { name: /Tôi đã đối chiếu đủ kiện/ }).check(); await page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true }).click();const acceptance = await accepted;await observe(acceptance);expect(acceptance.status()).toBe(200);
    expect(acceptancePosts).toBe(1);const actual = await acceptance.json() as { cargo: { handling: { events: { id: string }[] } } };trace.eventIds = actual.cargo.handling.events.map(event => event.id);
    const receipt = await receiptResponse;await observe(receipt);expect(receipt.status()).toBe(200);const committed = await receipt.json() as { operation: string; targetId: string; shipmentId: string; outcome: string };expect(committed).toMatchObject({ operation: 'ACCEPT', shipmentId: trace.shipmentId, outcome: 'COMMITTED' });trace.acceptanceId = committed.targetId;
    await checkHistory(await historyResponse);
    await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toContainText(trace.acceptanceId);await expect(page.locator('.so-intake .so-heading')).toContainText('Đã tiếp nhận tại Station'); await expect(page.locator('.so-intake')).toContainText('UNPAID');saveTrace('ACCEPTED');await capturedDatabase('after');
    const readBack = page.waitForResponse(response => response.request().method() === 'GET' && new URL(response.url()).pathname.endsWith('/shipments/' + trace.shipmentId));
    const historyReload = page.waitForResponse(isHistory);
    await page.reload();await observe(await readBack);await checkHistory(await historyReload);await expect(page.locator('.so-intake')).toContainText('Đã tiếp nhận tại Station');await expect(page.getByRole('region', { name: 'Sự kiện tiếp nhận đã lưu', exact: true })).toContainText(trace.eventIds[0]);
    await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toContainText(trace.acceptanceId);await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toContainText('Tiếp nhận bởi bạn');await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toContainText('Đã nhận đủ 2 kiện');
    return { shipmentId: trace.shipmentId, acceptanceId: trace.acceptanceId };
    }
    const firstReceipt = await receive(codes, other);
    await page.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click(); await expect(page.getByRole('link', { name: 'Lưu PDF', exact: true })).toBeVisible();
    await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/operations-real-desktop.png', fullPage: true, animations: 'disabled' });
    await page.setViewportSize({ width: 390, height: 844 }); expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/operations-real-mobile.png', fullPage: true, animations: 'disabled' });
    if (cancellationTest) {
      // Keep the accepted order's genuine pre-intake view open until the server has committed Intake.
      const late = sender.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname.endsWith('/' + trace.shipmentId + '/cancellation'));
      await sender.getByRole('button', { name: 'Hủy vận đơn', exact: true }).click();
      await sender.getByRole('button', { name: 'Xác nhận hủy vận đơn', exact: true }).click();
      expect((await late).status()).toBe(409);
      await expect(sender.getByRole('alert')).toContainText('không đủ điều kiện hủy');
      saveTrace('LATE_CANCELLATION_DENIED');
      const pending = await customer.newPage();
      await pending.setViewportSize({ width: 390, height: 844 });
      await pending.goto((organization ? '/merchant/' + organization : '/personal') + '/shipments/' + other.id);
      await pending.getByRole('button', { name: 'Hủy vận đơn', exact: true }).click();
      await pending.getByRole('button', { name: 'Giữ vận đơn', exact: true }).click();
      await pending.getByRole('button', { name: 'Hủy vận đơn', exact: true }).click();
      // Both views are genuine pre-intake reads. Only the first command can own the receipt.
      const stale = await customer.newPage();
      await stale.goto(pending.url());
      await stale.getByRole('button', { name: 'Hủy vận đơn', exact: true }).click();
      const confirmStale = stale.getByRole('button', { name: 'Xác nhận hủy vận đơn', exact: true });
      await expect(confirmStale).toBeVisible();
      const cancelled = pending.waitForResponse(r => new URL(r.url()).pathname.endsWith('/' + other.id + '/cancellation'));
      await pending.getByRole('button', { name: 'Xác nhận hủy vận đơn', exact: true }).click();
      const cancellation = await cancelled;
      expect(cancellation.status()).toBe(200);
      expect(cancellation.headers()['cache-control']).toBe('no-store');
      const saved = await cancellation.json();
      expect(Object.keys(saved).sort()).toEqual(['id', 'recordedAt']);
      await expect(pending.getByRole('heading', { name: /Đã hủy vận đơn/ })).toBeVisible();
      await expect(pending.getByRole('status').filter({ hasText: 'Biên nhận hủy' }).getByText(saved.id, { exact: true })).toBeVisible();
      expect(await pending.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      const cancellationUrl = cancellation.url();
      let attempts = 0;
      stale.on('request', request => {
        if (request.url() === cancellationUrl || request.url() === cancellationUrl + '/receipt') attempts++;
      });
      const otherCommand = stale.waitForResponse(r => r.request().method() === 'POST' && r.url() === cancellationUrl);
      await confirmStale.click();
      const conflict = await otherCommand;
      expect(conflict.status()).toBe(409);
      expect((await conflict.json()).code).toBe('SHIPMENT_CANCELLED');
      await expect(stale.getByRole('alert')).toContainText('không tạo biên nhận mới');
      await expect(stale.getByRole('button', { name: /hủy vận đơn|tra cứu biên nhận hủy/i })).toHaveCount(0);
      await expect(stale.getByRole('heading', { name: /Đã hủy vận đơn/ })).toHaveCount(0);
      await expect(stale.getByText(saved.id, { exact: true })).toHaveCount(0);
      expect(attempts).toBe(1);
      await stale.close();
      let reloadCommands = 0;
      pending.on('request', r => { if (r.method() === 'POST' && r.url().startsWith(cancellationUrl)) reloadCommands++; });
      const reloadStatus = pending.waitForResponse(r => r.request().method() === 'GET' && r.url() === cancellationUrl);
      await pending.reload();
      const status = await reloadStatus;
      expect(status.status()).toBe(200);
      expect(status.headers()['cache-control']).toBe('no-store');
      expect(await status.json()).toEqual({ status: 'CANCELLED', ...saved });
      await expect(pending.getByRole('heading', { name: /Đã hủy vận đơn/ })).toBeVisible();
      await expect(pending.getByText(saved.id, { exact: true })).toBeVisible();
      await expect(pending.getByRole('button', { name: /hủy vận đơn|Tải \/ In nhãn/i })).toHaveCount(0);
      expect(reloadCommands).toBe(0);
      await pending.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/cancelled-after-reload.png', fullPage: true });
      if (!organization) {
        // Receipt history still includes the cancelled Booking. It is not a handover queue.
        await pending.goto('/personal/overview');
        for (const [key, count] of [['BOOKED_SHIPMENTS', 2], ['ACCEPTED_SHIPMENTS', 1], ['AWAITING_HANDOVER', 1]]) {
          await expect(pending.locator(`[data-metric="${key}"] .an-kpi-value`)).toHaveText(new RegExp('^' + count + '\\s*vận đơn$'));
        }
        await expect(pending.getByText('Nhóm chưa tiếp nhận gồm cả đơn đã hủy trước khi gửi hàng.', { exact: true })).toBeVisible();
        await pending.locator('.an-status-legend').getByRole('link', { name: /Chưa tiếp nhận/ }).click();
        const row = pending.locator('.an-source tbody tr');
        await expect(row).toHaveCount(1);
        await expect(row.locator('td:first-child a')).toHaveAttribute('href', '/personal/shipments/' + other.id);
        await pending.goto('/personal/billing');
        await expect(pending.locator('.sf-page header')).toContainText('chưa phản ánh các lần hủy hoặc thanh toán sau đó');
        await expect(pending.locator('.sf-list tbody tr')).toHaveCount(2);
        for (const shipment of [other.id, trace.shipmentId]) {
          const charge = pending.locator('.sf-list tbody tr').filter({ has: pending.locator(`a[href="/personal/shipments/${shipment}?tab=fees"]`) });
          await expect(charge).toHaveCount(1);
          await expect(charge.locator('td:nth-child(5) small')).toHaveText('UNPAID · Khi đặt đơn');
          const detail = charge.getByRole('button', { name: 'Chi tiết cước', exact: true });
          await detail.click();
          const total = pending.locator('.sf-snapshot .se-facts > div').filter({ hasText: 'Tổng cước xác nhận' }).locator('dd');
          const amount = (await charge.locator('td:nth-child(4)').innerText()).replace(/^Cước xác nhận\s*/, '').trim();
          expect(amount).toMatch(/^[0-9]/);
          await expect(total).toHaveText(amount);
          await detail.click();
          await expect(total).toHaveCount(0);
        }
        expect(reloadCommands).toBe(0);
      }
      await pending.close();
      // Keep the original Ops session and both labels. The first order's receipt must disappear.
      const previousScans = scanPosts, previousAcceptances = acceptancePosts;
      const blockedScan = page.waitForResponse(r => r.request().method() === 'POST' &&
        r.url() === origin + '/api/v1/ops/sites/' + trace.siteId + '/scans');
      const field = page.locator('#intake-barcode');
      await field.fill(other.codes[0]);
      await field.press('Enter');
      const denial = await blockedScan;
      expect(denial.status()).toBe(409);
      expect((await denial.json()).code).toBe('INTAKE_POLICY_BLOCKED');
      await expect(page.getByRole('alert')).toContainText('Đọc lại dữ liệu đã lưu');
      await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toHaveCount(0);
      await expect(page.getByRole('button', { name: 'Xác nhận tiếp nhận đủ kiện', exact: true })).toBeDisabled();
      await expect(field).toBeDisabled();
      const reopened = page.waitForResponse(r => r.request().method() === 'GET' &&
        r.url() === origin + '/api/v1/ops/sites/' + trace.siteId + '/shipments/' + other.id);
      await page.getByRole('button', { name: 'Đọc lại dữ liệu đã lưu', exact: true }).click();
      expect((await reopened).status()).toBe(200);
      await expect(page.getByRole('status')).toContainText('Đã đọc lại');
      await expect(page.locator('.so-intake')).toContainText('0/2 kiện đã scan');
      await expect(page.getByRole('region', { name: 'Receipt tiếp nhận', exact: true })).toHaveCount(0);
      expect([scanPosts, acceptancePosts]).toEqual([previousScans + 1, previousAcceptances]);
      saveTrace('CANCELLATION_CONFIRMED');
    }
    const readbackProtocol: { endpoint: string; method: string; status: number }[] = [];
    const recordReadback = (response: Response) => {
      const path = new URL(response.url()).pathname;
      const endpoint = /^\/api\/v1\/customer-auth\/(csrf|refresh|me)$/.exec(path)?.[1]
        ?? (path === '/api/v1/customer/shipments/' + trace.shipmentId ? 'SHIPMENT' : undefined);
      if (endpoint && readbackProtocol.length < 12)
        readbackProtocol.push({ endpoint, method: response.request().method(), status: response.status() });
    };
    sender.on('response', recordReadback);
    try {
      await sender.reload();
      await expect(sender.locator('.pb-shipment-heading')).toContainText('UNPAID');
    } catch (failure) {
      writeFileSync(directory + '/accepted-readback-protocol-safe.json', JSON.stringify(readbackProtocol));
      await sender.screenshot({ path: directory + '/accepted-readback-failure-private.png', fullPage: true });
      throw failure;
    } finally { sender.off('response', recordReadback); }
    const panel = await openStationTracking(sender, trace.shipmentId, organization);
    await expect(panel).toContainText(organization ? 'Carrier đã tiếp nhận tại SIM-DROP-A1' : 'Carrier tiếp nhận tại Station');
    saveTrace('CUSTOMER_READBACK_PASS');
    if (batch) {
      // Same Merchant and Station sessions. Each receipt is tied to the original two scans.
      const third = await createBooking(sender, 'THIRD');
      expect(new Set([booked.id, other.id, third.id]).size).toBe(3);
      expect(new Set([...codes, ...other.codes, ...third.codes]).size).toBe(6);
      const receipts = [firstReceipt];
      trace.otherShipmentId = booked.id;
      trace.otherParcelIds = trace.parcelIds;
      trace.labelSha256 = '';
      for (const order of [other, third]) {
        trace.shipmentId = order.id;
        trace.parcelIds = order.codes.map(code => code.slice(5).replace(
          /^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5'));
        trace.scanIds = [];
        trace.acceptanceId = '';
        trace.eventIds = [];
        receipts.push(await receive(order.codes, booked));
      }
      expect(new Set(receipts.map(r => r.acceptanceId)).size).toBe(3);
      writeFileSync(directory + '/cod-batch-intake-private.json', JSON.stringify(receipts), { flag: 'wx', mode: 0o600 });
    }
    await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Đăng nhập Operations', exact: true })).toBeVisible();
    expect((await page.request.get('/api/v1/ops-auth/me', { headers: { Authorization: 'Bearer ' + access, Origin: origin } })).status()).toBe(401); access = '';
  } finally { await customer.close(); }
});
