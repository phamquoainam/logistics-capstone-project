import type { Page } from '@playwright/test';

// Deliver the original POST to the real server and consume its committed response
// before surfacing a network failure to this page only. No synthetic success.
export async function loseCommittedResponse(page: Page, path: string, status: 200 | 201) {
  await page.evaluate(({ path, status }) => {
    const send = window.fetch;
    window.fetch = async (...args) => {
      const response = await send.apply(window, args);
      if (args[1]?.method === 'POST' && response.status === status && response.url === location.origin + path) {
        window.fetch = send;
        await response.arrayBuffer();
        throw new TypeError('Lost command response');
      }
      return response;
    };
  }, { path, status });
}
