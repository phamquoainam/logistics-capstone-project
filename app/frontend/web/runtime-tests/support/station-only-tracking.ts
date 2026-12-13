import { expect, type Page } from '@playwright/test';

export async function openStationTracking(page: Page, shipmentId: string, organization?: string) {
  const origin = new URL(page.url()).origin;
  const scope = organization ? 'merchant-organizations/' + organization : 'customer';
  const endpoint = '/api/v1/' + scope + '/shipments/' + shipmentId + '/tracking';
  // This host serves real Station events but has no later journey producers.
  // A missing route (404) would revoke the entire detail, even for its owner.
  const [projection] = await Promise.all([
    page.waitForResponse(response => {
      const url = new URL(response.url());
      return response.request().method() === 'GET' && url.origin === origin &&
        url.pathname === endpoint &&
        url.searchParams.get('schemaVersion') === 'PRIVATE_LINEHAUL_TRACKING_2';
    }),
    page.getByRole('tab', { name: 'Hành trình', exact: true }).click(),
  ]);
  expect(projection.status()).toBe(503);
  expect((await projection.json()).code).toBe('TRACKING_SOURCE_UNAVAILABLE');
  const panel = page.getByRole('tabpanel');
  await expect(panel.getByRole('region', { name: 'Hành trình vận chuyển đã ghi nhận' }).getByRole('alert')).toContainText('Chưa tải được nguồn hành trình');
  await expect(panel.getByRole('region', { name: 'Xác nhận giao hàng đã ghi nhận' }).getByRole('alert')).toContainText('Chưa đọc được nguồn xác nhận giao hàng');
  return panel;
}
