import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { appendFile, readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { parseNetworkHistory } from '../src/admin/network-data';
import { coverageReady } from './support/network-coverage-recovery';
const directory = process.env.S003_BROWSER_PRIVATE_DIRECTORY;
if (!directory) throw new Error('OWNED_NETWORK_BROWSER_CONTEXT_REQUIRED');
type Fixture = { username: string; password: string; readerUsername: string; readerPassword: string; siteId: string };
const metadata = new Map<Page, unknown[]>();
const phase = (name: string) => appendFile(resolve(directory!, 'network-browser-phases.jsonl'), JSON.stringify({ phase: name, time: Date.now() }) + '\n');
test.beforeEach(async ({ page }) => {
  const events: unknown[] = [];metadata.set(page, events);
  page.on('response', async response => { const path = new URL(response.url()).pathname;if (!['/api/v1/admin/network-coverage', '/api/v1/auth/csrf', '/api/v1/auth/login', '/api/v1/auth/refresh', '/api/v1/auth/me', '/api/v1/admin/dashboard/context'].includes(path)) return;
    const entry: Record<string, unknown> = { path, status: response.status(), time: Date.now() };events.push(entry);void phase('HTTP ' + path + ' ' + response.status());try { const body: unknown = await response.json();if (body && typeof body === 'object' && !Array.isArray(body)) { const value = body as Record<string, unknown>;entry.keys = Object.keys(value).sort();if (typeof value.code === 'string' && /^[A-Z_]{1,64}$/.test(value.code)) entry.code = value.code;if (value.user && typeof value.user === 'object' && !Array.isArray(value.user)) entry.userKeys = Object.keys(value.user).sort(); } } catch { entry.json = false; }
  });
});
test.afterEach(async ({ page }, info) => { if (info.status !== info.expectedStatus) { await page.screenshot({ path: resolve(directory!, 'network-failure-' + info.line + '.png'), fullPage: true }).catch(() => {});await writeFile(resolve(directory!, 'network-auth-metadata-' + info.line + '.json'), JSON.stringify({ events: metadata.get(page), code: await page.getByRole('alert').count() ? await page.getByRole('alert').first().getAttribute('data-error-code').catch(() => null) : null })); }metadata.delete(page); });
const fixture = async (): Promise<Fixture> => JSON.parse(await readFile(resolve(directory!, 'fixture-login.json'), 'utf8')) as Fixture;
// Match the configured browser timezone without relying on the Node process timezone.
const local = (minutes: number) => {
  const value = new Date(Date.now() + (minutes + 420) * 60000).toISOString().slice(0, 19);
  // Native datetime-local omits zero seconds; Playwright rejects a non-canonical :00 value.
  return value.endsWith(':00') ? value.slice(0, 16) : value;
};
async function login(page: Page, username: string, password: string) {
  await phase('LOGIN_BEGIN');await page.goto('/admin/login');await page.getByLabel('Tên đăng nhập', { exact: true }).fill(username);await page.getByLabel('Mật khẩu', { exact: true }).fill(password);
  const contextResponse = () => page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/dashboard/context');let pending = contextResponse();await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();await expect(page).toHaveURL(/\/admin$/);let response = await pending;await phase('CONTEXT ' + response.status());
  for (let attempt = 0; response.status() === 503 && attempt < 2; attempt++) { await expect(page.getByRole('button', { name: 'Thử lại quyền truy cập', exact: true })).toBeVisible();pending = contextResponse();await page.getByRole('button', { name: 'Thử lại quyền truy cập', exact: true }).click();response = await pending;await phase('MANUAL_CONTEXT ' + response.status()); }
  expect(response.status()).toBe(200);await page.locator('summary').filter({ hasText: /^Dịch vụ & Mạng lưới$/ }).click();await page.getByRole('link', { name: 'Station, Hub & Mạng lưới', exact: true }).click();await expect(page).toHaveURL(/\/admin\/network$/);await expect(page.getByRole('heading', { name: 'Danh mục Station & Hub', exact: true })).toBeVisible();
}
async function reloadNetwork(page: Page, destination?: '/admin?tab=network') {
  const contextResponse = () => page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/admin/dashboard/context');
  let pending = contextResponse();
  if (destination) await page.goto(destination);
  else await page.reload();
  let response = await pending;
  for (let attempt = 0; response.status() === 503 && attempt < 2; attempt++) {
    const retry = page.getByRole('button', { name: 'Thử lại quyền truy cập', exact: true });await expect(retry).toBeVisible();pending = contextResponse();await retry.click();response = await pending;await phase('MANUAL_RELOAD_CONTEXT ' + response.status());
  }
  expect(response.status()).toBe(200);
  if (!destination) await expect(page.getByRole('heading', { name: 'Danh mục Station & Hub', exact: true })).toBeVisible();
}
async function readHistory(page: Page) {
  const editor = page.getByRole('region', { name: 'Cấu hình và lịch sử mạng lưới', exact: true });
  for (let attempt = 0; ; attempt++) {
    const pending = page.waitForResponse(response => response.request().method() === 'GET' && /^\/api\/v1\/admin\/carrier-(sites|links)\/[a-f0-9-]{36}\/versions$/.test(new URL(response.url()).pathname));
    await editor.getByRole('button', { name: 'Đọc lịch sử', exact: true }).click();const response = await pending;
    if (response.status() === 200) return response;
    expect(response.status()).toBe(503);await expect(editor.locator(':scope > [role="alert"]')).toHaveAttribute('data-error-code', 'SERVICE_UNAVAILABLE');expect(attempt).toBeLessThan(2);await phase('MANUAL_HISTORY_SERVICE_UNAVAILABLE');
  }
}
async function save(page: Page, path: string) {
  await phase('SAVE_BEGIN');
  const response = page.waitForResponse(r => new URL(r.url()).pathname === path && r.request().method() === 'POST');await page.getByRole('button', { name: 'Lưu phiên bản', exact: true }).click();const result = await response;await phase('SAVE_RESPONSE ' + result.status());expect(result.status()).toBe(201);const receipt = await result.json() as { targetId: string; committedVersion: number };await expect(page.getByRole('status').filter({ hasText: 'Đã ghi nhận phiên bản' })).toBeVisible();return receipt;
}
async function createSite(page: Page, code: string, type: 'STATION' | 'HUB', area: string) {
  await page.getByRole('button', { name: 'Tạo điểm', exact: true }).click();const form = page.getByRole('form', { name: 'Chỉnh sửa cấu hình mạng lưới' });
  await form.getByLabel('Mã điểm', { exact: true }).fill(code);await form.getByLabel('Loại địa điểm', { exact: true }).selectOption(type);await form.getByLabel('Tên địa điểm', { exact: true }).fill('Địa điểm trình duyệt ' + code);await form.getByLabel('Địa chỉ công khai', { exact: true }).fill('Địa điểm kiểm thử cô lập');await form.getByLabel('Vùng cấu hình', { exact: true }).fill(area);await form.getByLabel('Thứ hai', { exact: true }).fill('08:00-17:00');await form.getByLabel('Bắt đầu hiệu lực', { exact: true }).fill(local(10));await form.getByLabel('Lý do thay đổi', { exact: true }).fill('Genuine browser owned registry creation');return save(page, '/api/v1/admin/carrier-sites');
}
if (process.env.PICKUP_SLOT_TEST_DATE) test('Station pickup capacity persists across reload and read-only login', async ({ page }) => {
  const f = await fixture();
  const calendar = page.getByRole('region', { name: 'Lịch lấy hàng' });
  const click = (name: string) => calendar.getByRole('button', { name, exact: true }).click();
  async function load() {
    await page.getByRole('button', { name: 'Xem SIM-DROP-A1', exact: true }).click();
    await expect(calendar, 'Build the customer portal with VITE_PICKUP_CALENDAR=1').toBeVisible();
    await calendar.getByLabel(/Ngày lấy hàng/).fill(process.env.PICKUP_SLOT_TEST_DATE!);
    await click('Xem lịch');
  }
  await login(page, f.username, f.password);
  await load();
  const checks = page.getByRole('region', { name: 'Điều kiện vận hành' });
  const route = checks.getByRole('combobox', { name: 'Tuyến cần kiểm tra' });
  const capacityRow = checks.locator('dl > div').filter({ hasText: 'Lịch lấy và sức chứa' });
  await expect(capacityRow.locator('[data-state=MISSING]')).toBeVisible();
  const routes = await route.locator('option').evaluateAll(options => options.map(o => (o as HTMLOptionElement).value));
  expect(new Set(routes).size).toBe(6);
  const verified = new Set<string>();
  for (const id of routes) {
    await route.selectOption(id);
    await checks.getByRole('button', { name: 'Kiểm tra tuyến' }).click();
    await expect(checks).toContainText('Có giá công bố.');
    const destination = await checks.getByText(/ · SIM-DROP-A[23]$/).innerText();
    const price = await checks.getByText(/ · Có giá công bố\.$/).innerText();
    verified.add(destination.split(' · ').at(-1) + '/' + price.split(' · ')[0]);
  }
  expect(verified).toEqual(new Set(['SIM-DROP-A2', 'SIM-DROP-A3'].flatMap(code =>
    ['ROAD_STANDARD', 'ROAD_ECO', 'ROAD_EXPRESS'].map(service => code + '/' + service))));
  await route.selectOption(routes[0]);
  for (const capacity of [4, 5]) {
    await click(capacity === 4 ? 'Thêm khung giờ' : 'Sửa khung giờ');
    if (capacity === 4) {
      await calendar.getByLabel('Dịch vụ và bộ dữ liệu').selectOption('0');
      await calendar.getByLabel('Giờ bắt đầu').fill('11:00');
      await calendar.getByLabel('Giờ kết thúc').fill('12:00');
    }
    await calendar.getByLabel('Sức chứa').fill(String(capacity));
    await calendar.getByLabel('Lý do cập nhật lịch').fill('Station capacity check');
    const result = page.waitForResponse(r => r.request().method() === 'POST' &&
      new URL(r.url()).pathname === '/api/v1/admin/carrier-sites/' + f.siteId + '/pickup-calendar');
    await click('Lưu lịch');
    expect((await result).status()).toBe(200);
    await expect(calendar.getByRole('table')).toContainText('0 / ' + capacity);
    await expect(capacityRow.locator('[data-state=READY]')).toBeVisible();
  }
  await reloadNetwork(page);
  await load();
  await expect(calendar.getByRole('table')).toContainText('0 / 5');
  await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click();
  await expect(page).toHaveURL(/\/admin\/login/);
  await login(page, f.readerUsername, f.readerPassword);
  await load();
  await expect(calendar.getByRole('table')).toContainText('0 / 5');
  await expect(capacityRow.locator('[data-state=READY]')).toBeVisible();
  await expect(checks.locator('dl > div').filter({ hasText: 'Nhân sự và quyền' })).toContainText('Chưa xác minh');
  await expect(calendar.getByRole('button', { name: /Sửa khung giờ|Thêm khung giờ/ })).toHaveCount(0);
});

test('READ-only Admin can inspect scheduled history and has no Network write actions', async ({ page }) => {
  const f = await fixture();await login(page, f.readerUsername, f.readerPassword);await expect(page.getByRole('button', { name: 'Tạo điểm', exact: true })).toHaveCount(0);await page.getByLabel('Mã định danh cấu hình', { exact: true }).fill(f.siteId);const result = await readHistory(page);expect(result.status()).toBe(200);expect(result.headers()['cache-control']).toBe('no-store');expect(parseNetworkHistory(await result.json(), 'site', f.siteId).items[0].version).toBe(2);const history = page.getByRole('region', { name: 'Lịch sử cấu hình' });await expect(history.getByRole('heading', { name: 'Phiên bản 2 · SIM-DROP-A1', exact: true })).toBeVisible();await expect(history.getByRole('button', { name: 'Tạo phiên bản từ cấu hình này' })).toHaveCount(0);
  await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('coverage');const coverage = page.getByRole('region', { name: 'Cấu hình vùng phục vụ', exact: true });await coverageReady(coverage, coverage.getByRole('table'));await expect(coverage.getByRole('button', { name: 'Tạo bản nháp vùng phục vụ', exact: true })).toHaveCount(0);await expect(coverage.getByRole('button', { name: 'Công bố vùng phục vụ', exact: true })).toHaveCount(0);

  const directory = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/carrier-sites' && r.request().method() === 'GET');
  await reloadNetwork(page, '/admin?tab=network');
  const response = await directory;
  expect(response.status()).toBe(200);
  expect(response.headers()['cache-control']).toContain('no-store');
  const { total, items } = await response.json();
  expect(items).toEqual(expect.arrayContaining([
    expect.objectContaining({ code: 'PUBLIC-STATION-A1', type: 'STATION' }),
    expect.objectContaining({ code: 'PUBLIC-HUB-B1', type: 'HUB' }),
  ]));
  await expect(page.getByText(`${total} địa điểm trong phạm vi hiện tại`, { exact: true })).toBeVisible();
  await expect(page.getByRole('row').filter({ hasText: 'PUBLIC-HUB-B1' })).toBeVisible();
  await page.getByRole('button', { name: 'Xem PUBLIC-STATION-A1', exact: true }).click();
  const detail = page.getByRole('region', { name: 'Chi tiết điểm Carrier' });
  await expect(detail).toContainText('ROAD_STANDARD');
  await expect(detail).toContainText(items.find((site: { code: string }) => site.code === 'PUBLIC-HUB-B1').id);
  await expect(page.getByRole('heading', { name: 'Cấu hình và lịch sử' })).toHaveCount(0);
});
test('explicit writer creates Station and Hub, revises latest committed history, and creates directed link through genuine UI', async ({ page }) => {
  const f = await fixture();await login(page, f.username, f.password);const station = await createSite(page, 'BROWSER-STATION-A', 'STATION', 'SIM-A1');expect(station.committedVersion).toBe(1);
  await readHistory(page);
  await page.getByRole('button', { name: 'Tạo phiên bản từ cấu hình này', exact: true }).click();
  let form = page.getByRole('form', { name: 'Chỉnh sửa cấu hình mạng lưới' });
  await expect(form.getByLabel('Mã điểm', { exact: true })).toBeDisabled();
  await form.getByLabel('Tên địa điểm', { exact: true }).fill('Station đã sửa từ lịch sử');
  await form.getByLabel('Bắt đầu hiệu lực', { exact: true }).fill(local(20));
  await form.getByLabel('Lý do thay đổi', { exact: true }).fill('Genuine browser version revision');

  const versions = '/api/v1/admin/carrier-sites/' + station.targetId + '/versions';
  let versionWrites = 0;
  page.on('request', request => {
    if (request.method() === 'POST' && new URL(request.url()).pathname === versions) versionWrites++;
  });
  const read = form.getByRole('checkbox', { name: 'Cho phép đọc địa điểm' });
  const state = form.getByLabel('Trạng thái cấu hình', { exact: true });
  const confirm = form.getByRole('checkbox', { name: /Tôi đã kiểm tra ảnh hưởng/ });
  await read.uncheck();
  await confirm.check();
  await state.selectOption('INACTIVE');
  await expect(confirm).not.toBeChecked();
  await expect(confirm).toHaveAccessibleDescription(/BROWSER-STATION-A sẽ ngừng hoạt động/);
  await form.getByRole('button', { name: 'Lưu phiên bản', exact: true }).click();
  await expect(confirm).toBeFocused();
  expect(versionWrites).toBe(0);

  await state.selectOption('ACTIVE');
  await read.check();
  await expect(confirm).toHaveCount(0);
  expect((await save(page, versions)).committedVersion).toBe(2);
  expect(versionWrites).toBe(1);
  const hub = await createSite(page, 'BROWSER-HUB-B', 'HUB', 'SIM-B1');await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('link');await page.getByRole('button', { name: 'Tạo liên kết', exact: true }).click();form = page.getByRole('form', { name: 'Chỉnh sửa cấu hình mạng lưới' });
  await form.getByLabel('Địa điểm đi', { exact: true }).fill(station.targetId);await form.getByLabel('Địa điểm đến', { exact: true }).fill(hub.targetId);await form.getByLabel('Mã dịch vụ', { exact: true }).fill('ROAD_STANDARD');await form.getByLabel('Phiên bản danh mục vùng', { exact: true }).fill('ARGO-SIM-COVERAGE-1');await form.getByLabel('Mã điểm gửi trong danh mục', { exact: true }).fill('SIM-DROP-A1');await form.getByLabel('Vùng cấu hình', { exact: true }).fill('SIM-A1');await form.getByLabel('Bắt đầu hiệu lực', { exact: true }).fill(local(30));await form.getByLabel('Lý do thay đổi', { exact: true }).fill('Genuine browser directed configuration');const link = await save(page, '/api/v1/admin/carrier-links');expect(link.committedVersion).toBe(1);
  await readHistory(page);await expect(page.getByRole('region', { name: 'Lịch sử cấu hình' })).toContainText(station.targetId);await page.getByRole('button', { name: 'Tạo phiên bản từ cấu hình này', exact: true }).click();await expect(form.getByLabel('Địa điểm đi', { exact: true })).toBeDisabled();
  await reloadNetwork(page);await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('link');await page.getByLabel('Mã định danh cấu hình', { exact: true }).fill(link.targetId);await readHistory(page);await expect(page.getByRole('region', { name: 'Lịch sử cấu hình' })).toContainText(station.targetId);await page.getByRole('button', { name: 'Tạo phiên bản từ cấu hình này', exact: true }).click();
  await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('coverage');const coverage = page.getByRole('region', { name: 'Cấu hình vùng phục vụ', exact: true });await coverageReady(coverage, coverage.getByRole('table'));await coverage.getByRole('button', { name: 'Tạo bản nháp vùng phục vụ', exact: true }).click();
  const draft = coverage.getByRole('form', { name: 'Tạo bản nháp vùng phục vụ', exact: true });await draft.getByLabel('Phiên bản danh mục vùng', { exact: true }).fill('ARGO-SIM-COVERAGE-1');await draft.getByLabel('Vùng đi', { exact: true }).fill('SIM-A1');await draft.getByLabel('Vùng đến', { exact: true }).fill('SIM-B1');await draft.getByLabel('Địa điểm đi', { exact: true }).fill(station.targetId);await draft.getByLabel('Địa điểm đến', { exact: true }).fill(hub.targetId);await draft.getByLabel('Mã liên kết', { exact: true }).fill(link.targetId);await draft.getByLabel('Vùng phục vụ hiệu lực từ', { exact: true }).fill(local(60));await draft.getByLabel('Lý do tạo vùng phục vụ', { exact: true }).fill('Genuine browser coverage draft');
  let receiptResponse = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/network-coverage' && r.request().method() === 'POST');await draft.getByRole('button', { name: 'Lưu bản nháp vùng phục vụ', exact: true }).click();let result = await receiptResponse;expect(result.status()).toBe(201);const saved = await result.json() as { targetId: string; committedVersion: number };expect(saved.committedVersion).toBe(1);
  await coverageReady(coverage, coverage.getByRole('button', { name: 'Công bố vùng phục vụ', exact: true }));await coverage.getByRole('button', { name: 'Công bố vùng phục vụ', exact: true }).click();const publication = coverage.getByRole('form', { name: 'Xác nhận công bố vùng phục vụ', exact: true });await publication.getByLabel('Lý do công bố', { exact: true }).fill('Genuine browser coverage publication');await publication.getByRole('checkbox').check();receiptResponse = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/admin/network-coverage/' + saved.targetId + '/publish');await publication.getByRole('button', { name: 'Xác nhận công bố', exact: true }).click();result = await receiptResponse;expect(result.status()).toBe(200);expect((await result.json() as { committedVersion: number }).committedVersion).toBe(2);await coverageReady(coverage, coverage.getByRole('heading', { name: 'SIM-A1 → SIM-B1 · Đã công bố', exact: true }));
  await reloadNetwork(page);
  await page.getByLabel('Loại cấu hình', { exact: true }).selectOption('coverage');
  await coverageReady(coverage, coverage.getByRole('table'));
  const reopenedCoverage = coverage.getByRole('button', { name: 'Xem vùng ' + saved.targetId, exact: true });
  await reopenedCoverage.click();
  await coverageReady(coverage, coverage.getByRole('heading', { name: 'SIM-A1 → SIM-B1 · Đã công bố', exact: true }), reopenedCoverage);
  await expect(coverage.getByRole('button', { name: 'Công bố vùng phục vụ', exact: true })).toHaveCount(0);
  for (const width of [1440, 1024]) { await page.setViewportSize({ width, height: 1000 });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);await page.screenshot({ path: resolve(directory!, 'network-editor-' + width + '.png'), fullPage: true }); }
});


test('guest uses the existing public quotation page to inspect genuine published coverage and station hours', async ({ page }) => {
  const requests: Promise<{ method: string; path: string; credentialed: boolean }>[] = [];
  page.on('request', request => { const path = new URL(request.url()).pathname;if (path.startsWith('/api/v1/public/network/')) requests.push(request.allHeaders().then(headers => ({ method: request.method(), path, credentialed: !!headers.authorization || !!headers.cookie }))); });
  await phase('PUBLIC_BEGIN');await page.goto('/quote');await phase('PUBLIC_LOADED');await expect(page.getByRole('heading', { name: 'Ước tính cước phí', exact: true })).toBeVisible();const lookup = page.getByRole('region', { name: 'Tra cứu mạng lưới công khai', exact: true });await lookup.getByRole('combobox', { name: 'Khu vực gửi', exact: true }).selectOption('SIM-A1');await lookup.getByRole('combobox', { name: 'Khu vực nhận', exact: true }).selectOption('SIM-B1');await lookup.getByRole('button', { name: 'Kiểm tra tuyến công khai', exact: true }).click();await expect(lookup.getByRole('region', { name: 'Kết quả vùng phục vụ', exact: true })).toContainText('Đã có tuyến và nguồn bảng giá phù hợp');
  await lookup.getByRole('combobox', { name: 'Lọc điểm theo khu vực', exact: true }).selectOption('SIM-A1');await lookup.getByRole('button', { name: 'Tìm điểm phục vụ', exact: true }).click();const stations = lookup.getByRole('region', { name: 'Kết quả điểm phục vụ', exact: true });await expect(stations).toContainText('08:00-17:00');await expect(stations).toContainText('Asia/Ho_Chi_Minh');expect(requests).toHaveLength(2);expect((await Promise.all(requests)).every(r => r.method === 'GET' && !r.credentialed)).toBe(true);
  await page.setViewportSize({ width: 390, height: 844 });await page.evaluate(() => { (document.activeElement as HTMLElement | null)?.blur();window.scrollTo(0, 0); });expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);await page.screenshot({ path: resolve(directory!, 'network-public-mobile.png'), fullPage: true });
});
