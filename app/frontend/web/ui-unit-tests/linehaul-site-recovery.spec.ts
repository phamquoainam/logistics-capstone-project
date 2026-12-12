import { expect, test } from '@playwright/test';
import { id, stamp } from '../unit-tests/fixtures/linehaul-receiving';
import { routedPartialFixture } from '../unit-tests/fixtures/linehaul-routed-receiving';

// Intercepted list responses exercise site selection and cursor binding only.
for (const screen of ['transfers', 'handovers', 'receiving'] as const) {
  test(`${screen} retries the new site from its first page after an outage`, async ({ page }) => {
    const receiving = screen === 'receiving';
    const planning = screen === 'transfers';
    const { trip, effectiveRoute, destinationSiteId } = routedPartialFixture();
    const first = receiving ? destinationSiteId : trip.route.originSiteId;
    const second = id(99);
    const point = (siteId: string, code: string) => ({
      id: siteId, code, name: code, type: receiving ? 'HUB' : 'STATION', state: 'ACTIVE', version: 1,
      capabilities: ['SITE_READ', receiving ? 'LINEHAUL_RECEIVING' : 'STATION_INTAKE'], effectiveFrom: stamp, effectiveTo: null,
    });
    const endpoint = receiving ? 'incoming-trips' : screen;
    const shape = planning ? { canPrepare: true } : receiving
      ? { schemaVersion: 'LINEHAUL_RECEIVING_PAGE_ROUTING_2' }
      : { schemaVersion: 'LINEHAUL_HANDOVER_PAGE_ROUTING_2', canHandover: true };
    const { seal, items, provenance, ...head } = trip;
    expect(provenance).toBe('LOCAL_TEST');
    const records = Array.from({ length: 26 }, (_, n) => {
      const tripId = id(100 + n);
      const row = { ...head, id: tripId, code: 'AP-T-' + tripId.replaceAll('-', ''), sealId: seal.id, itemCount: items.length };
      return planning ? row : { trip: row, effectiveRoute: { ...effectiveRoute, tripId } };
    });
    const reads: URLSearchParams[] = [];
    await page.route('**/api/v1/**', async route => {
      const { pathname, searchParams } = new URL(route.request().url());
      const reply = (json: object, status = 200) => route.fulfill({ status, json, headers: { 'Cache-Control': 'no-store' } });
      if (pathname.endsWith('/csrf')) return reply({ csrfToken: 'synthetic-ops-csrf-token' });
      if (pathname.endsWith('/refresh')) return reply({ accessToken: 'o'.repeat(128), accountId: id(88), expiresAt: new Date(Date.now() + 900000).toISOString() });
      if (pathname.endsWith('/me')) return reply({ accountId: id(88), displayName: 'Synthetic Ops', principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST' });
      if (pathname === '/api/v1/ops/sites') return reply({ sites: [point(first, 'SITE-A'), point(second, 'SITE-B')] });
      if (pathname === `/api/v1/ops/sites/${first}/${endpoint}`) {
        const next = searchParams.get('after') === id(124);
        return reply({ ...shape, siteId: first, items: next ? records.slice(25) : records.slice(0, 25), total: 26, nextAfter: next ? null : id(124) });
      }
      if (pathname === `/api/v1/ops/sites/${second}/${endpoint}`) {
        reads.push(searchParams);
        if (reads.length === 1) return reply({ code: 'TRANSFER_UNAVAILABLE' }, 503);
        return reply({ ...shape, siteId: second, items: [], total: 0, nextAfter: null });
      }
      return reply({ code: 'UNEXPECTED_TEST_PATH' }, 404);
    });
    await page.goto('/ops/' + screen);
    if (planning) {
      await page.getByLabel('ID tài xế', { exact: true }).fill(trip.assignment.driverId);
      await page.getByRole('button', { name: 'Lọc', exact: true }).click();
    }
    const back = page.getByRole('button', { name: 'Trang trước', exact: true });
    await page.getByRole('button', { name: 'Trang sau', exact: true }).click();
    await expect(back).toBeEnabled();
    await page.getByRole('combobox', { name: receiving ? 'Điểm tiếp nhận' : 'Station', exact: true }).selectOption('SITE-B');
    await expect(page.getByRole('alert')).toBeVisible();
    await page.getByRole('button', { name: planning ? 'Tải lại' : 'Tải lại danh sách', exact: true }).click();
    await expect(back).toBeVisible();
    expect(reads.map(query => Object.fromEntries(query))).toEqual(Array(2).fill({ limit: '25', view: planning ? 'LIFECYCLE_2' : 'ROUTING_2' }));
    await expect(back).toBeDisabled();
  });
}
