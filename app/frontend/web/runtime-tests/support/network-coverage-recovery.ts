import { expect } from '@playwright/test';
import type { Locator, Response } from '@playwright/test';

// Explicit user recovery for the finite read-admission busy response. No command
// is retried. A detail selected after reload must be reselected after list refresh.
export async function coverageReady(coverage: Locator, goal: Locator, reopen?: Locator) {
  const alert = coverage.getByRole('alert');
  const refresh = coverage.getByRole('button', { name: 'Làm mới vùng phục vụ', exact: true });
  async function refreshList() {
    // Refresh schedules its read in a React effect. The previous alert can
    // still be visible after click: do not count it as another failed attempt.
    const page = coverage.page();
    let completed = false;
    const response = (value: Response) => {
      if (value.request().method() === 'GET' && new URL(value.url()).pathname === '/api/v1/admin/network-coverage') {
        void value.finished().then(error => { if (!error) completed = true; }, () => {});
      }
    };
    page.on('response', response);
    try {
      await refresh.click();
      await expect.poll(async () => completed && await refresh.isEnabled()).toBe(true);
    } finally { page.off('response', response); }
  }
  async function observe(target: Locator) {
    let outcome: string | null = 'PENDING';
    await expect.poll(async () => {
      outcome = await target.isVisible() ? 'READY' : await alert.evaluateAll(nodes => nodes.length === 1 ? nodes[0].getAttribute('data-error-code') : nodes.length ? 'INVALID_ERROR_STATE' : 'PENDING');
      return outcome;
    }).not.toBe('PENDING');
    return outcome;
  }
  let needsSelection = false;
  for (let attempt = 0; attempt < 3; attempt++) {
    if (needsSelection && reopen) {
      const list = await observe(coverage.getByRole('table'));
      if (list !== 'READY') {
        expect(list).toBe('SERVICE_UNAVAILABLE');expect(attempt).toBeLessThan(2);
        await refreshList();
        continue;
      }
      if (await goal.isVisible()) { await expect(goal).toBeVisible();return; }
      await reopen.click();needsSelection = false;
    }
    const outcome = await observe(goal);
    if (outcome === 'READY') { await expect(goal).toBeVisible();return; }
    expect(outcome).toBe('SERVICE_UNAVAILABLE');expect(attempt).toBeLessThan(2);
    if (await goal.isVisible()) { await expect(goal).toBeVisible();return; }
    await refreshList();
    needsSelection = !!reopen;
  }
}
