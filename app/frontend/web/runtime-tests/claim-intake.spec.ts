import { test, expect } from '@playwright/test';
import { readFileSync } from 'node:fs';

test('Merchant and assigned Staff process real Claim intake without compensation authority', async ({ browser }) => {
  const origin = process.env.S003_BROWSER_ORIGIN!, org = '10000000-0000-4000-8000-000000009705';
  const merchant = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false }), carrier = await browser.newContext({ baseURL: origin, ignoreHTTPSErrors: false });
  try {
    const page = await merchant.newPage(), staff = await carrier.newPage();
    await page.goto('/login'); await page.getByLabel('Email đã xác minh').fill('customer@example.invalid'); await page.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await page.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(page.getByRole('heading', { name: 'Tổng quan', exact: true })).toBeVisible();
    await page.goto('/merchant/' + org + '/support?view=tickets'); await page.getByRole('button', { name: 'Thông báo của tôi', exact: true }).click(); const preferenceSaved = page.waitForResponse(r => r.url().includes('/support-notification-preferences') && r.request().method() === 'PUT'); await page.getByLabel('Nhận thông báo Ticket trong ứng dụng', { exact: true }).check(); expect((await preferenceSaved).status()).toBe(200); await page.getByRole('button', { name: 'Danh sách Ticket', exact: true }).click(); await page.getByRole('button', { name: 'Synthetic browser Claim ticket', exact: true }).click(); await page.getByRole('button', { name: 'Hồ sơ sự cố vận đơn', exact: true }).click();
    const intake = page.getByRole('region', { name: 'Hồ sơ sự cố', exact: true }); await intake.getByLabel('Loại sự cố').selectOption('DAMAGE'); await intake.getByLabel('Mô tả sự cố').fill('Synthetic browser damage allegation'); await intake.getByRole('button', { name: 'Gửi hồ sơ sự cố', exact: true }).click(); await expect(intake.locator('.os-conversation')).toContainText('Synthetic browser damage allegation');
    const png = await page.evaluate(() => { const canvas = document.createElement('canvas'); canvas.width = 2; canvas.height = 2; return canvas.toDataURL('image/png').split(',')[1]; });
    await intake.getByLabel('Tệp bằng chứng cần gửi').setInputFiles({ name: 'synthetic-evidence.png', mimeType: 'image/png', buffer: Buffer.from(png, 'base64') }); await intake.getByRole('button', { name: 'Tải tệp bằng chứng', exact: true }).click(); await expect(intake.getByText(/Đã kiểm tra/, { exact: false })).toBeVisible();
    const received = page.waitForEvent('download'); await intake.getByRole('button', { name: 'Tải bằng chứng 1', exact: true }).click(); const download = await received; expect(download.suggestedFilename()).toMatch(/^argopost-evidence-[a-f0-9-]+\.png$/); const copy = process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/synthetic-evidence-download.png'; await download.saveAs(copy); expect(readFileSync(copy)).toEqual(Buffer.from(png, 'base64'));
    await staff.goto('/staff/login'); await staff.getByLabel('Email nhân viên').fill('dedicated-staff@example.invalid'); await staff.getByLabel('Mật khẩu', { exact: true }).fill('synthetic-session-password'); await staff.getByRole('button', { name: 'Đăng nhập', exact: true }).click(); await expect(staff.getByRole('heading', { name: 'Hỗ trợ doanh nghiệp', exact: true })).toBeVisible();
    await staff.goto('/staff/cases?organization=' + org); await staff.getByRole('button', { name: 'Nhận xử lý doanh nghiệp', exact: true }).click(); await staff.getByRole('button', { name: 'Xác nhận phân công', exact: true }).click(); await expect(staff.getByRole('button', { name: 'Hồ sơ sự cố vận đơn', exact: true })).toBeVisible();
    await staff.goto('/staff/cases?view=claims&organization=' + org);
    await staff.locator('.sd-list .sd-link').first().click();
    const review = staff.getByRole('region', { name: 'CSKH hồ sơ sự cố', exact: true }); await review.getByRole('button', { name: /Hàng hư hỏng/ }).click(); await expect(review.getByRole('button', { name: 'Tải bằng chứng 1', exact: true })).toBeVisible(); await review.getByLabel('Nội dung xử lý hồ sơ').fill('Synthetic request for additional record'); await review.getByRole('button', { name: 'Yêu cầu bổ sung hồ sơ', exact: true }).click(); await expect(review.locator('.os-conversation')).toContainText('Synthetic request for additional record');
    await page.getByRole('button', { name: 'Cập nhật hội thoại', exact: true }).click(); await intake.getByRole('button', { name: /Hàng hư hỏng/ }).click(); await intake.getByLabel('Thông tin bổ sung').fill('Synthetic additional documentation description'); await intake.getByRole('button', { name: 'Gửi bổ sung hồ sơ', exact: true }).click(); await expect(intake.locator('.os-conversation')).toContainText('Synthetic additional documentation description');
    await review.getByRole('button', { name: 'Cập nhật hồ sơ sự cố', exact: true }).click(); await expect(review.locator('.os-conversation')).toContainText('Synthetic additional documentation description'); await review.getByLabel('Nội dung xử lý hồ sơ').fill('Synthetic document review closed without award'); await review.getByRole('button', { name: 'Đóng hồ sơ không quyết định bồi thường', exact: true }).click(); await expect(review.getByRole('heading', { name: /Đã đóng hồ sơ/ })).toBeVisible();
    await expect(review.getByRole('button', { name: /Phê duyệt|Chi trả|Hoàn tiền/ })).toHaveCount(0); await expect(intake.getByText(/không phải quyết định bồi thường/)).toBeVisible();
    await page.goto('/merchant/' + org + '/support?view=claims'); await page.getByRole('button', { name: 'Thống kê hồ sơ', exact: true }).click(); await expect(page.locator('.os-claim-metrics article').filter({ hasText: 'Hồ sơ đã nhận' }).getByText('1', { exact: true })).toBeVisible(); await expect(page.locator('.os-claim-metrics article').filter({ hasText: 'Tệp đã kiểm tra' }).getByText('1', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Cập nhật của tôi', exact: true }).click(); await expect(page.getByRole('link', { name: 'Xem cập nhật', exact: true })).toHaveCount(2); await page.getByRole('link', { name: 'Xem cập nhật', exact: true }).first().click(); await expect(page.getByRole('region', { name: 'Hồ sơ sự cố', exact: true }).getByRole('heading', { name: /Hàng hư hỏng.*Đã đóng hồ sơ/ })).toBeVisible(); await expect(page.getByRole('button', { name: 'Tải tệp bằng chứng', exact: true })).toHaveCount(0);
    await page.setViewportSize({ width: 390, height: 844 });
    const closeMenu = page.getByRole('button', { name: 'Đóng menu cá nhân', exact: true });
    if (await closeMenu.isVisible()) await closeMenu.click();
    await expect(page.getByRole('button', { name: 'Tải bằng chứng 1', exact: true })).toBeVisible();
    await expect(page.getByText('Đang tải danh sách tệp…', { exact: true })).toHaveCount(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1)).toBe(true);
    await page.screenshot({ path: process.env.S003_BROWSER_PRIVATE_DIRECTORY! + '/claim-intake-mobile.png', fullPage: true, animations: 'disabled' });
    // Closing a Claim does not close its parent ticket. Revisit the same assigned
    // ticket in each state, using fresh reads in both browser contexts.
    const subject = 'Synthetic browser Claim ticket';
    const staffButton = (name: string) => staff.getByRole('button', { name, exact: true });
    const merchantButton = (name: string) => page.getByRole('button', { name, exact: true });
    const history = staff.getByRole('list', { name: 'Lịch sử trao đổi' });
    async function fromQueue(state: string) {
      await staff.goto('/staff/cases?organization=' + org + '&box=MINE&state=' + state);
      await staffButton(subject).click();
      await expect(history).toBeVisible();
    }
    async function respond(action: string, text: string, confirm?: string) {
      await staff.getByLabel('Nội dung công khai cho doanh nghiệp').fill(text);
      await staffButton(action).click();
      if (confirm) await staffButton(confirm).click();
      await expect(history).toContainText(text);
    }
    await fromQueue('NEW');
    await respond('Bắt đầu xử lý', 'Synthetic intake reviewed');
    await fromQueue('IN_PROGRESS');
    await respond('Gửi phản hồi CSKH', 'Synthetic public reply');
    await respond('Gửi kết quả giải quyết', 'Synthetic first decision', 'Gửi kết quả');
    await fromQueue('RESOLVED');
    await expect(staffButton('Chấp nhận xem xét lại')).toHaveCount(0);
    await page.goto('/merchant/' + org + '/support?view=tickets');
    await merchantButton(subject).click();
    await expect(page.locator('.os-conversation')).toContainText('Synthetic public reply');
    await page.getByLabel('Nội dung phản hồi', { exact: true }).fill('Synthetic request for review');
    await merchantButton('Yêu cầu xem xét lại').click();
    await expect(page.locator('.os-conversation')).toContainText('Synthetic request for review');
    await fromQueue('RESOLVED');
    await respond('Chấp nhận xem xét lại', 'Synthetic review accepted', 'Xác nhận mở lại');
    await fromQueue('IN_PROGRESS');
    await respond('Gửi kết quả giải quyết', 'Synthetic second decision', 'Gửi kết quả');
    await merchantButton('Cập nhật hội thoại').click();
    await expect(page.locator('.os-conversation')).toContainText('Synthetic second decision');
    page.once('dialog', dialog => dialog.message().startsWith('Xác nhận kết quả và đóng Ticket?')
      ? dialog.accept() : dialog.dismiss());
    await merchantButton('Xác nhận kết quả và đóng').click();
    await expect(page.locator('.os-context-facts').getByText('Đã đóng', { exact: true })).toBeVisible();
    await fromQueue('CLOSED');
    await staff.reload();
    await expect(history).toContainText('Synthetic review accepted');
    await expect(staff.locator('.sd-facts')).toContainText('Đã đóng');
    await expect(staffButton('Chấp nhận xem xét lại')).toHaveCount(0);
    await expect(staff.locator('.sd-compose')).toHaveCount(0);
  } finally { await Promise.allSettled([carrier.close(), merchant.close()]); }
});
