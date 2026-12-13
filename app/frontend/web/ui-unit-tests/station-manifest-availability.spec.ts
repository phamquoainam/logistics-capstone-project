import { failThenDeny } from './support/ops-read-denial';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

const id = (n: number) => '30000000-0000-4000-8000-' + String(n).padStart(12, '0');
const site = id(1), manifest = id(2), actor = id(3), time = '2026-12-04T00:00:00Z';
const code = 'AP-M-' + manifest.replaceAll('-', '');
const barcode = (parcel: string) => 'AP-P-' + parcel.replaceAll('-', '');
const saved = { parcelId: id(4), shipmentId: id(5), decisionId: id(6), decisionVersion: 1, handlingVersion: 1 };
const candidate = { parcelId: id(7), shipmentId: id(8), decisionId: id(9), decisionVersion: 2, handlingVersion: 1 };
const route = {
  originSiteId: site, originSiteVersion: 1, destinationSiteId: id(10), destinationCode: 'DEST-01',
  destinationSiteVersion: 1, linkId: id(11), linkVersion: 1, datasetVersion: 'TEST-DATASET',
  serviceCode: 'ROAD_STANDARD', originAreaCode: 'ORIGIN-AREA', destinationAreaCode: 'DEST-AREA',
  effectiveFrom: time, effectiveTo: null,
};

async function openFixture(page: Page, canWrite: boolean, eligibilityStatus: number, options: { secondSite?: 'offline' | 'online'; directoryDown?: boolean; canSeal?: boolean } = {}) {
  let directoryReads = 0;
  const secondReads: (string | null)[] = [];
  let status = eligibilityStatus;
  const eligibility: (string | null)[] = [];
  const writes: string[] = [];
  const base = '/api/v1/ops/sites/' + site + '/manifests';
  const summary = { id: manifest, code, version: 3, state: 'DRAFT', route, createdAt: time, updatedAt: time };
  await page.route('**/api/v1/**', async request => {
    const url = new URL(request.request().url()), path = url.pathname;
    const reply = (json: object, status = 200) => request.fulfill({ status, json });
    if (path.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-manifest-csrf' });
    if (path.endsWith('/refresh')) return reply({ accessToken: 'm'.repeat(128), accountId: actor, expiresAt: new Date(Date.now() + 900000).toISOString() });
    if (path.endsWith('/me')) return reply({ accountId: actor, displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
    if (request.request().method() !== 'GET') {
      writes.push(path);
      return reply({ code: 'UNEXPECTED_MUTATION' }, 500);
    }
    if (path === '/api/v1/ops/sites') {
      directoryReads++;
      if (options.directoryDown && directoryReads === 1) return reply({ code: 'UNAVAILABLE' }, 503);
      const station = { id: site, code: 'STATION-01', name: 'Synthetic Station', type: 'STATION', state: 'ACTIVE', version: 1, capabilities: ['SITE_READ', 'STATION_INTAKE'], effectiveFrom: time, effectiveTo: null };
      const otherStation = { ...station, id: id(12), code: 'STATION-02', name: 'Second Station' };
      return reply({ sites: options.secondSite ? [station, otherStation] : [station] });
    }
    if (path.startsWith('/api/v1/ops/sites/' + id(12) + '/manifests')) {
      secondReads.push(url.searchParams.get('linkId'));
      if (options.secondSite === 'offline') return reply({ code: 'UNAVAILABLE' }, 503);
      if (path.endsWith('/routes')) return reply({ items: [], nextAfter: null });
      return reply({ siteId: id(12), items: [], total: 0, nextAfter: null, canWrite, canSeal: options.canSeal ?? false });
    }
    if (path === base) return reply({ siteId: site, items: [{ ...summary, itemCount: 1 }], total: 1, nextAfter: null, canWrite, canSeal: options.canSeal ?? false });
    if (path === base + '/routes') return reply({ items: [route], nextAfter: null });
    if (path === base + '/eligible') {
      expect(url.searchParams.get('view')).toBe('LEG_2');
      eligibility.push(url.searchParams.get('manifestId'));
      if (status === 403) return reply({ code: 'AUTHORITY_REQUIRED' }, status);
      if (status !== 200) return reply({ code: 'MANIFEST_UNAVAILABLE' }, status);
      return reply({ items: [{ reference: candidate, barcode: barcode(candidate.parcelId) }], total: 1, nextAfter: null });
    }
    if (path === base + '/' + manifest) {
      return reply({
        manifest: { ...summary, siteId: site, items: [saved], createdBy: actor, updatedBy: actor, seal: null, provenance: 'LOCAL_TEST' },
        canWrite, canSeal: options.canSeal ?? false,
        parcels: [{ parcelId: saved.parcelId, shipmentId: saved.shipmentId, barcode: barcode(saved.parcelId) }],
      });
    }
    return reply({ code: 'ISOLATED_UI_ROUTE_UNSUPPORTED' }, 404);
  });
  await page.goto('/ops/manifests');
  if (!options.directoryDown) await page.getByRole('button', { name: 'Xem Manifest', exact: true }).click();
  return { eligibility, writes, secondReads, directoryReads: () => directoryReads, recover: () => { status = 200; } };
}

test('keeps the verified Draft visible while initial eligibility is unavailable and reloads the same Manifest', async ({ page }) => {
  const { eligibility, writes, recover } = await openFixture(page, true, 503);
  const savedItems = page.getByRole('table', { name: 'Danh sách kiện của Manifest', exact: true });
  await expect(page.getByRole('alert')).toContainText('Chưa đọc được nguồn Manifest hiện hành');
  await expect(page.getByRole('heading', { name: code, exact: true })).toBeVisible();
  await expect(savedItems.getByText(barcode(saved.parcelId), { exact: true })).toBeVisible();
  await expect(page.getByText('Không có kiện đủ điều kiện trong kết quả này.')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Thêm kiện', exact: true })).toHaveCount(0);
  recover();
  await page.getByRole('button', { name: 'Tải lại tập đủ điều kiện', exact: true }).click();
  const eligible = page.getByRole('region', { name: 'Kiện đủ điều kiện · 1', exact: true });
  await expect(eligible.getByText(barcode(candidate.parcelId), { exact: true })).toBeVisible();
  await expect(savedItems.getByText(barcode(saved.parcelId), { exact: true })).toBeVisible();
  expect(eligibility).toEqual([manifest, manifest]);
  expect(writes).toEqual([]);
});

test('opens a read-only Draft without requesting editor eligibility', async ({ page }) => {
  const { eligibility, writes } = await openFixture(page, false, 200);
  await expect(page.getByRole('heading', { name: code, exact: true })).toBeVisible();
  await expect(page.getByText('Draft đang được xem theo quyền hiện hành.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Thêm kiện', exact: true })).toHaveCount(0);
  expect(eligibility).toEqual([]);
  expect(writes).toEqual([]);
});

test('clears private Draft and list when current eligibility authorization is denied', async ({ page }) => {
  const { eligibility, writes } = await openFixture(page, true, 403);
  await expect(page.getByRole('alert')).toContainText('Quyền Manifest tại Station/Hub này không còn hiệu lực');
  await expect(page.getByText(code, { exact: true })).toHaveCount(0);
  await expect(page.getByText(barcode(saved.parcelId), { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Tải lại tập đủ điều kiện' })).toHaveCount(0);
  expect(eligibility).toEqual([manifest]);
  expect(writes).toEqual([]);
});

test('never offers a previous Station route when the new Station cannot load', async ({ page }) => {
  const { secondReads, writes } = await openFixture(page, true, 200, { secondSite: 'offline' });
  const filter = page.getByLabel('Tuyến', { exact: true });
  await filter.selectOption(route.linkId);
  await page.getByLabel('Station/Hub được phân công').selectOption('STATION-02');
  await expect(page.getByRole('alert')).toContainText('Chưa đọc được nguồn Manifest');
  await expect(filter.locator('option')).toHaveCount(1);
  await expect(filter).toHaveValue('');
  await expect(page.getByText(code, { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Tạo Manifest' })).toBeDisabled();
  expect(secondReads).toEqual([null, null]);
  expect(writes).toEqual([]);
});

test('rechecks the directory after losing Draft access and awaits explicit selection of a different Station', async ({ page }) => {
  const { secondReads, directoryReads, writes } = await openFixture(page, true, 403, { secondSite: 'online' });
  const select = page.getByLabel('Station/Hub được phân công');
  await expect(page.getByRole('alert')).toContainText('Quyền Manifest');
  await expect(select.locator('option[value="STATION-01"]')).toHaveCount(0);
  await expect(select.locator('option[value="STATION-02"]')).toHaveCount(1);
  await expect(select).toHaveValue('');
  expect(secondReads).toEqual([]);
  expect(directoryReads()).toBe(2);
  await select.selectOption('STATION-02');
  await expect(page.getByRole('button', { name: 'Tạo Manifest' })).toBeEnabled();
  await expect(page.getByRole('alert')).toHaveCount(0);
  expect(secondReads).toEqual([null, null]);
  expect(writes).toEqual([]);
});

test('recovers a failed Station directory without a full reload or Manifest write', async ({ page }) => {
  const { directoryReads, writes } = await openFixture(page, true, 200, { directoryDown: true });
  await expect(page.getByRole('alert')).toBeVisible();
  await page.getByRole('button', { name: 'Tải lại danh sách điểm' }).click({ timeout: 3500 });
  await expect(page.getByRole('button', { name: 'Xem Manifest', exact: true })).toBeVisible();
  expect(directoryReads()).toBe(2);
  expect(writes).toEqual([]);
});


test('keeps a changed Draft when the operator cancels a site change or reload', async ({ page }) => {
  const { secondReads, writes } = await openFixture(page, true, 200, { secondSite: 'online' });
  await page.getByRole('button', { name: 'Thêm kiện', exact: true }).click();
  const changes = page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 2 kiện' });
  await expect(changes).toBeVisible();
  const dialogs: string[] = [];
  page.on('dialog', async dialog => {
    dialogs.push(dialog.message());
    if (dialogs.length < 3) await dialog.dismiss();
    else await dialog.accept();
  });
  const station = page.getByLabel('Station/Hub được phân công');
  await station.selectOption('STATION-02');
  await expect(station).toHaveValue('STATION-01');
  await page.getByRole('button', { name: 'Tải lại chi tiết' }).click();
  await expect(changes).toBeVisible();
  expect(secondReads).toEqual([]);
  await station.selectOption('STATION-02');
  await expect(changes).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Tạo Manifest' })).toBeEnabled();
  expect(dialogs).toHaveLength(3);
  expect(secondReads).toEqual([null, null]);
  expect(writes).toEqual([]);
});

test('keeps keyboard focus for successive parcel scans and does not append a duplicate', async ({ page }) => {
  const { writes } = await openFixture(page, true, 200);
  const scan = page.getByLabel('Quét hoặc nhập mã kiện đủ điều kiện');
  await scan.fill(barcode(candidate.parcelId));
  await scan.press('Enter');
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 2 kiện' })).toBeVisible();
  await expect(scan).toBeFocused();
  await expect(scan).toHaveValue('');
  await page.keyboard.type(barcode(candidate.parcelId));
  await page.keyboard.press('Enter');
  await expect(page.getByRole('alert')).toContainText('Kiện đã có');
  await expect(scan).toBeFocused();
  await expect(page.getByRole('table', { name: 'Danh sách kiện của Manifest' }).getByRole('row')).toHaveCount(3);
  expect(writes).toEqual([]);
});

test('opens detail in view, shows a single verified Site and keeps actions accessible on narrow screens', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const { writes } = await openFixture(page, true, 200);
  const heading = page.getByRole('heading', { name: code, exact: true });
  await expect(heading).toBeInViewport();
  await expect(heading).toBeFocused();
  await expect(page.getByLabel('Station/Hub được phân công')).toHaveText('STATION-01');
  await expect(page.locator('select#manifest-site')).toHaveCount(0);
  for (const width of [390, 320, 1024, 1440]) {
    await page.setViewportSize({ width, height: 844 });
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
    const parcels = page.getByRole('table', { name: 'Danh sách kiện của Manifest' });
    expect(await parcels.evaluate(table => table.scrollWidth <= table.parentElement!.clientWidth + 1)).toBe(true);
    const open = page.getByRole('button', { name: 'Xem Manifest', exact: true });
    expect(await open.evaluate(button => {
      const area = button.closest('.si-table')!;
      return button.getBoundingClientRect().right - area.getBoundingClientRect().left + area.scrollLeft <= area.clientWidth + 1;
    })).toBe(true);
  }
  expect(writes).toEqual([]);
});

test('an overlong scan cannot add the parcel identified by its prefix to the Draft', async ({ page }) => {
  const { eligibility, writes } = await openFixture(page, true, 200);
  const scan = page.getByLabel('Quét hoặc nhập mã kiện đủ điều kiện');
  const valid = barcode(candidate.parcelId);
  await expect(scan).toBeEnabled();
  const reads = eligibility.length;
  await scan.pressSequentially(valid + 'f');
  await scan.press('Enter');
  await expect(scan).toHaveValue(valid + 'f');
  await expect(scan).toBeFocused();
  expect(await scan.evaluate(input => (input as HTMLInputElement).validity.patternMismatch)).toBe(true);
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 1 kiện' })).toBeVisible();
  expect(eligibility).toHaveLength(reads);
  await scan.press('End');
  await scan.press('Backspace');
  await scan.press('Enter');
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 2 kiện' })).toBeVisible();
  expect(eligibility).toHaveLength(reads + 1);
  expect(writes).toEqual([]);
});

test('an overlong Manifest filter cannot open results for just its prefix', async ({ page }) => {
  const { writes } = await openFixture(page, true, 200);
  const field = page.getByLabel('Mã Manifest', { exact: true });
  await expect(page.getByRole('heading', { name: code, exact: true })).toBeFocused();
  await expect(field).toBeEnabled();
  await field.pressSequentially(code + '0');
  await field.press('Enter');
  await expect(field).toHaveValue(code + '0');
  expect(await field.evaluate(input => (input as HTMLInputElement).validity.patternMismatch)).toBe(true);
  await expect(page.getByRole('heading', { name: code, exact: true })).toBeVisible();
  await field.fill(code);
  await field.press('Enter');
  await expect(page.getByRole('button', { name: 'Xem Manifest', exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: code, exact: true })).toHaveCount(0);
  expect(writes).toEqual([]);
});

test('a failed Manifest list cannot mask a later denial of the current Station routes', async ({ page }) => {
  const { directoryReads, writes } = await openFixture(page, true, 200, { secondSite: 'online' });
  await expect(page.getByRole('heading', { name: code, exact: true })).toBeFocused();
  await failThenDeny(page, '/manifests', '/manifests/routes');
  await page.getByRole('button', { name: 'Tải lại danh sách', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Quyền Manifest');
  const station = page.getByLabel('Station/Hub được phân công');
  await expect(station.locator('option[value="STATION-01"]')).toHaveCount(0);
  await expect(station.locator('option[value="STATION-02"]')).toHaveCount(1);
  await expect(station).toHaveValue('');
  await expect(page.getByText(code, { exact: true })).toHaveCount(0);
  expect(directoryReads()).toBe(2);
  expect(writes).toEqual([]);
});

test('a pending barcode must be resolved before sealing the saved set or saving a changed Draft', async ({ page }, info) => {
  const { eligibility, writes } = await openFixture(page, true, 200, { canSeal: true });
  const input = page.getByLabel('Quét hoặc nhập mã kiện đủ điều kiện');
  const seal = page.getByRole('button', { name: 'Seal Manifest', exact: true });
  const save = page.getByRole('button', { name: 'Lưu Draft', exact: true });
  await expect(seal).toBeEnabled();
  const reads = eligibility.length;
  await input.fill(barcode(candidate.parcelId));
  await expect(seal).toBeDisabled();
  await expect(input).toHaveAccessibleDescription(/Ô quét còn mã/);
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 1 kiện' })).toBeVisible();
  const clear = page.getByRole('button', { name: 'Xóa mã đang nhập' });
  await clear.click();
  await expect(input).toBeFocused();
  await expect(seal).toBeEnabled();
  await expect(save).toBeDisabled();
  await page.getByRole('button', { name: 'Thêm kiện', exact: true }).click();
  await expect(save).toBeEnabled();
  await input.fill(barcode(saved.parcelId) + '9');
  await expect(save).toBeDisabled();
  await expect(seal).toBeDisabled();
  await page.setViewportSize({ width: 390, height: 844 });
  await clear.scrollIntoViewIfNeeded();
  await expect(clear).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: info.outputPath('manifest-pending-scan.png') });
  await clear.click();
  await expect(save).toBeEnabled();
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 2 kiện' })).toBeVisible();
  expect(eligibility).toHaveLength(reads);
  expect(writes).toEqual([]);
});
