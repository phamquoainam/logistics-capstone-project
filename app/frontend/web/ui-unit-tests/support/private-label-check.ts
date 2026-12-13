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
    await await expect.poll(readable).toBe(false);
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
