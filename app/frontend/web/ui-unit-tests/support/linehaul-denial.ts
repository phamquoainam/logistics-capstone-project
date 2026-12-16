import { expect, type Page } from '@playwright/test';

/** Hold one refresh until the revoked scope is handled, then deliver stale success. */
export async function checkReceiptDenial(page: Page, held: string, denied: string, submit: () => Promise<void>, site: string | RegExp) {
  let resume!: () => void;
  const pending = new Promise<void>(resolve => { resume = resolve; });
  const delayed = (url: URL) => url.pathname.endsWith(held);
  await page.route(delayed, async route => {
    if (route.request().method() !== 'GET') return route.fallback();
    await pending;
    await route.fallback();
  });
  await page.route(url => url.pathname.endsWith(denied), route =>
    route.request().method() !== 'GET' ? route.fallback() : route.fulfill({ status: 403, json: { code: 'AUTHORITY_REQUIRED' } }));
  const revoked = page.waitForResponse(r => r.status() === 403 && new URL(r.url()).pathname.endsWith(denied));
  const late = page.waitForResponse(response => response.request().method() === 'GET' && delayed(new URL(response.url())));
  try {
    await submit();
    await revoked;
    await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
    await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu' })).toHaveCount(0);
    await expect(page.getByRole('combobox', { name: site })).toHaveValue('');
  } finally {
    resume();
    const response = await late;
    expect(response.status()).toBe(200);
    await response.finished();
  }
  await expect(page.getByRole('alert')).toContainText('không còn hiệu lực');
  await expect(page.getByRole('heading', { name: 'Biên nhận yêu cầu' })).toHaveCount(0);
  await expect(page.getByLabel('Mã quét', { exact: true })).toHaveCount(0);
}

export async function submitSeal(page: Page, seal: string) {
  await page.getByLabel('Mã quét', { exact: true }).fill(seal);
  await page.getByRole('button', { name: 'Đối chiếu mã đã quét', exact: true }).click();
}
