import { expect, test } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

type Input = {
  email: string;
  password: string;
  siteId: string;
  siteCode: string;
  manifestId: string;
  manifestCode: string;
  heldBarcode: string;
  heldParcelId: string;
  movedBarcode: string;
};

test('Manifest Draft lists only the parcel still held at its Hub after a second physical leg', async ({ page }) => {
  const dir = process.env.S003_BROWSER_PRIVATE_DIRECTORY!;
  const data: Input = JSON.parse(readFileSync(resolve(dir, 'manifest-custody-private.json'), 'utf8'));
  const eligiblePath = '/api/v1/ops/sites/' + data.siteId + '/manifests/eligible';
  const mutations: string[] = [];
  const scans: string[] = [];
  page.on('request', request => {
    const url = new URL(request.url());
    if (url.pathname === eligiblePath && url.searchParams.has('barcode')) scans.push(url.searchParams.get('barcode')!);
    if (url.pathname.startsWith('/api/v1/ops/') && request.method() !== 'GET') {
      mutations.push(request.method());
    }
  });
  const eligibleResponse = (barcode?: string) => page.waitForResponse(response => {
    const url = new URL(response.url());
    return url.pathname === eligiblePath && url.searchParams.get('manifestId') === data.manifestId
      && url.searchParams.get('barcode') === (barcode ?? null) && response.request().method() === 'GET';
  });

  await page.goto('/ops/login');
  await page.getByLabel('Email nhân viên').fill(data.email);
  await page.getByLabel('Mật khẩu', { exact: true }).fill(data.password);
  await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click();
  await page.getByRole('link', { name: 'Manifest Station', exact: true }).click();
  const assigned = page.getByLabel('Station/Hub được phân công', { exact: true });
  await expect(page.locator('output#manifest-site, select#manifest-site:enabled')).toBeVisible();
  if (await assigned.evaluate(node => node.tagName === 'OUTPUT')) {
    await expect(assigned).toHaveText(data.siteCode);
  } else {
    await assigned.selectOption(data.siteCode);
    await expect(assigned).toHaveValue(data.siteCode);
  }

  await page.route(
    url => url.pathname === eligiblePath && url.searchParams.get('manifestId') === data.manifestId,
    fault => fault.fulfill({ status: 503, json: { code: 'MANIFEST_UNAVAILABLE' } }),
    { times: 1 },
  );
  const unavailable = eligibleResponse();
  const draft = page.getByRole('row').filter({ hasText: data.manifestCode });
  await draft.getByRole('button', { name: 'Xem Manifest', exact: true }).click();
  expect((await unavailable).status()).toBe(503);
  await expect(page.getByRole('heading', { name: data.manifestCode, exact: true })).toBeVisible();
  await expect(page.getByRole('alert')).toContainText('Chưa đọc được nguồn Manifest hiện hành');
  await expect(page.getByText('Không có kiện đủ điều kiện trong kết quả này.')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Thêm kiện', exact: true })).toHaveCount(0);
  const initial = eligibleResponse();
  await page.getByRole('button', { name: 'Tải lại tập đủ điều kiện', exact: true }).click();
  const first = await initial;
  expect(first.status()).toBe(200);
  expect(await first.json()).toMatchObject({
    total: 1, nextAfter: null,
    items: [{ barcode: data.heldBarcode, reference: { parcelId: data.heldParcelId } }],
  });
  const eligible = page.getByRole('region', { name: 'Kiện đủ điều kiện · 1' });
  await expect(eligible.getByText(data.heldBarcode, { exact: true })).toBeVisible();
  await expect(eligible.getByText(data.movedBarcode, { exact: true })).toHaveCount(0);
  await expect(eligible.getByRole('button', { name: 'Thêm kiện', exact: true })).toBeEnabled();

  const moved = eligibleResponse(data.movedBarcode);
  await page.getByLabel('Quét hoặc nhập mã kiện đủ điều kiện').fill(data.movedBarcode);
  await page.getByRole('button', { name: 'Quét / thêm kiện', exact: true }).click();
  const denied = await moved;
  expect(denied.status()).toBe(404);
  expect(await denied.json()).toMatchObject({ code: 'RESOURCE_NOT_FOUND' });
  await expect(page.getByRole('alert')).toContainText('Không tìm thấy Manifest hoặc kiện trong phạm vi Station/Hub được phép xem.');
  await expect(page.getByRole('button', { name: 'Thêm kiện', exact: true })).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 0 kiện' })).toBeVisible();

  const reload = eligibleResponse();
  await page.getByRole('button', { name: 'Tải lại tập đủ điều kiện', exact: true }).click();
  expect((await reload).status()).toBe(200);
  await expect(eligible.getByText(data.heldBarcode, { exact: true })).toBeVisible();
  await expect(eligible.getByText(data.movedBarcode, { exact: true })).toHaveCount(0);
  const scan = page.getByLabel('Quét hoặc nhập mã kiện đủ điều kiện');
  const clear = page.getByRole('button', { name: 'Xóa mã đang nhập', exact: true });
  const save = page.getByRole('button', { name: 'Lưu Draft', exact: true });
  await expect(scan).toHaveValue(data.movedBarcode);
  await clear.click();
  await expect(scan).toBeFocused();
  await scan.pressSequentially(data.heldBarcode + 'f');
  await scan.press('Enter');
  await expect(scan).toHaveValue(data.heldBarcode + 'f');
  expect(await scan.evaluate((field: HTMLInputElement) => field.validity.patternMismatch)).toBe(true);
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 0 kiện' })).toBeVisible();
  await clear.click();
  const held = eligibleResponse(data.heldBarcode);
  await scan.fill(data.heldBarcode);
  await scan.press('Enter');
  const accepted = await held;
  expect(accepted.status()).toBe(200);
  expect(await accepted.json()).toMatchObject({
    total: 1, items: [{ barcode: data.heldBarcode, reference: { parcelId: data.heldParcelId } }],
  });
  const edited = page.getByRole('table', { name: 'Danh sách kiện của Manifest' });
  await expect(edited.getByRole('cell', { name: data.heldBarcode, exact: true })).toBeVisible();
  await expect(scan).toHaveValue('');
  await expect(save).toBeEnabled();
  await scan.fill(data.movedBarcode);
  await expect(save).toBeDisabled();
  await clear.click();
  await expect(scan).toBeFocused();
  await expect(save).toBeEnabled();
  await expect(edited.getByRole('cell', { name: data.heldBarcode, exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Danh sách đang chỉnh sửa · 1 kiện' })).toBeVisible();
  expect(scans).toEqual([data.movedBarcode, data.heldBarcode]);
  expect(mutations).toEqual([]);
  writeFileSync(resolve(dir, 'manifest-draft-availability-proof-safe.json'), JSON.stringify({
    initialEligibilityFault: 503, verifiedDraftRemainedVisible: true, recoveredEligibilityStatus: 200,
    overlongRejectedBeforeLookup: true, heldScanStatus: 200, pendingScanBlocksSave: true, clearPreservesDraft: true,
    heldParcelCount: 1, movedParcelExcluded: true, manifestMutations: 0,
  }), { flag: 'wx' });
});
