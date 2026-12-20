import type { Page } from '@playwright/test';

// Release the denial only after the sibling request has finished with a 503.
export async function failThenDeny(page: Page, unavailable: string, denied: string) {
  const failed = page.waitForResponse(response => response.status() === 503
    && new URL(response.url()).pathname.endsWith(unavailable));
  await page.route(url => url.pathname.endsWith(unavailable), route => route.request().method() === 'GET'
    ? route.fulfill({ status: 503, json: { code: 'SERVICE_UNAVAILABLE' } }) : route.fallback());
  await page.route(url => url.pathname.endsWith(denied), async route => {
    if (route.request().method() !== 'GET') return route.fallback();
    await (await failed).finished();
    await route.fulfill({ status: 403, json: { code: 'AUTHORITY_REQUIRED' } });
  });
}
