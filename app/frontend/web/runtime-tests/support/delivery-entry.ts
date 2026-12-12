import type { Page, Request, Response } from '@playwright/test';

const auth = new Map([
  ['GET /api/v1/customer-auth/csrf', 'CSRF'],
  ['POST /api/v1/customer-auth/login', 'LOGIN'],
  ['POST /api/v1/customer-auth/refresh', 'REFRESH'],
  ['GET /api/v1/customer-auth/me', 'ME'],
  ['POST /api/v1/customer-auth/logout', 'LOGOUT'],
]);

function parseUrl(value: string) {
  try { return new URL(value); } catch { return undefined; }
}

type Stage = 'LOGIN_PAGE' | 'SIGN_IN' | 'OPEN_DETAIL';
type Entry = { stage: Stage; step: string; startedMs: number; status?: number; failed?: boolean };

/** Passive observation only. Never retain a URL, header, payload, error or account identifier. */
export function observeDeliveryEntry(page: Page, origin: string, shipmentPath: string, detail: string) {
  const start = performance.now();
  const requests: Entry[] = [];
  const pending = new WeakMap<Request, Entry>();
  let stage: Stage = 'LOGIN_PAGE';
  let truncated = false;

  function requested(request: Request) {
    const url = parseUrl(request.url());
    if (!url || url.origin !== origin) return;
    const method = request.method();
    let step = auth.get(method + ' ' + url.pathname);
    if (method === 'GET' && url.pathname === shipmentPath) step = 'SHIPMENT';
    if (method === 'GET' && url.pathname === shipmentPath + '/tracking') {
      const schema = url.searchParams.get('schemaVersion');
      if (schema === 'PRIVATE_DELIVERY_TRACKING_1') step = 'DELIVERY';
      if (schema === 'PRIVATE_LINEHAUL_TRACKING_1' || schema === 'PRIVATE_LINEHAUL_TRACKING_2') step = 'LINEHAUL';
    }
    if (!step) return;
    if (requests.length >= 32) { truncated = true; return; }
    const entry = { stage, step, startedMs: Math.round(performance.now() - start) };
    pending.set(request, entry);
    requests.push(entry);
  }
  function responded(response: Response) {
    const entry = pending.get(response.request());
    if (entry) entry.status = response.status();
  }
  function failed(request: Request) {
    const entry = pending.get(request);
    if (entry) entry.failed = true;
  }
  page.on('request', requested);
  page.on('response', responded);
  page.on('requestfailed', failed);
  return {
    signingIn() { stage = 'SIGN_IN'; },
    openingDetail() { stage = 'OPEN_DETAIL'; },
    finish() {
      page.off('request', requested);
      page.off('response', responded);
      page.off('requestfailed', failed);
      const url = parseUrl(page.url());
      const screen = url?.origin !== origin ? 'OTHER' : url.pathname === '/login' ? 'LOGIN'
        : url.href === origin + detail ? 'DETAIL' : url.pathname === '/personal' ? 'PERSONAL' : 'OTHER';
      return { stage, screen, truncated, requests };
    },
  };
}
