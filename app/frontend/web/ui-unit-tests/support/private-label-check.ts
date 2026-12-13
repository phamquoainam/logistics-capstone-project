import { expect, type Page } from '@playwright/test';

// Intercepted UI fixture. The real HTTPS flow independently checks private PDF contents.
export async function checkLabelReauthorization(page: Page) {
  let reads = 0;
  let finish!: () => void;
  const pending = new Promise<void>(resolve => { finish = resolve; });
  await page.route('**/labels.pdf', async route => {
    expect(route.request().method()).toBe('GET');
    if (++reads === 2) {
      await pending;
      return route.fulfill({ status: 403, json: { code: 'DENIED' } });
    }
    return route.fulfill({ contentType: 'application/pdf', body: '%PDF-1.7\nSynthetic label' });
  });
  const prepare = page.getByRole('button', { name: 'Tải / In nhãn', exact: true });
  const save = page.getByRole('link', { name: 'Lưu PDF', exact: true });
  const print = page.getByRole('link', { name: 'Mở bản in PDF', exact: true });
  await prepare.click();
  await expect(save).toHaveAttribute('href', /^blob:/);
  const first = await save.getAttribute('href');
  if (!first) throw new Error('Missing private label');
  await expect(print).toHaveAttribute('href', first);
  const readable = () => page.evaluate(async url => {
    try { return (await fetch(url)).ok; } catch { return false; }
  }, first);
  expect(await readable()).toBe(true);
  try {
    await prepare.click();
    await expect.poll(() => reads).toBe(2);
    await expect(save).toHaveCount(0);
    await expect(print).toHaveCount(0);
    await expect.poll(readable).toBe(false);
  } finally {
    finish();
  }
  await expect(page.locator('.sl-label').getByRole('alert')).toContainText('Không thể tải nhãn');
  await expect(save).toHaveCount(0);
  await expect(print).toHaveCount(0);
  await expect.poll(readable).toBe(false);
  expect(reads).toBe(2);
  await prepare.click();
  await expect(save).toHaveAttribute('href', /^blob:/);
  await expect(save).not.toHaveAttribute('href', first);
  await expect(print).toHaveAttribute('href', /^blob:/);
  expect(reads).toBe(3);
}

export async function checkBundleReauthorization(page: Page, business: boolean) {
  const open = page.getByRole('button', { name: business ? 'Xem / In PDF' : 'Xem / In nhãn', exact: true });
  const save = page.getByRole('link', { name: 'Lưu PDF', exact: true });
  const preview = async () => {
    await open.first().click();
    if (!business) await page.getByRole('button', { name: 'Tải / In nhãn', exact: true }).click();
    await expect(save).toHaveAttribute('href', /^blob:/);
  };
  await preview();
  const old = await save.getAttribute('href');
  if (!old) throw new Error('Missing private preview');
  const readable = () => page.evaluate(async url => {
    try { return (await fetch(url)).ok; } catch { return false; }
  }, old);
  expect(await readable()).toBe(true);
  const table = page.locator(business ? '.om-table' : '.st-label-list table');
  const select = table.locator('tbody tr').first().getByRole('checkbox');
  await select.check();
  let finish!: () => void;
  const pending = new Promise<void>(resolve => { finish = resolve; });
  const path = business ? '**/labels' : '**/labels.pdf';
  await page.route(path, async route => {
    await pending;
    await route.fulfill({ status: 404, json: { code: 'RESOURCE_NOT_FOUND' } });
  }, { times: 1 });
  const request = page.waitForRequest(path);
  await page.getByRole('button', { name: 'Tải nhãn đã chọn (.zip)', exact: true }).click();
  try {
    expect((await request).method()).toBe('GET');
    await expect(save).toHaveCount(0);
    await expect.poll(readable).toBe(false);
  } finally { finish(); }
  await expect(page.getByRole('alert')).toContainText('Chưa tạo ZIP');
  await expect(save).toHaveCount(0);
  await expect.poll(readable).toBe(false);
  await preview();
  await expect(save).not.toHaveAttribute('href', old);
}
