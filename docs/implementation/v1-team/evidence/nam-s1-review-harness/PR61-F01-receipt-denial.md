# PR61-F01 — current receipt denial retains stale private intake detail

Independent Nam consumer review at exact producer
`7622c1f7c54d695a9dce6a5e58b4fd698244ba33` (runtime `26be7885503cf1a1cbea24042a6f4e37084437a0`).
Owner/code writer: Hoang V1-B. No producer source was modified by this review.

`app/frontend/web/src/customer/StationOperations.tsx`, `resolve()` catch reports
an error without calling its existing `clearDenied(e)`. After unknown Acceptance,
a current receipt GET denial (403) leaves the prior `.so-intake`, contacts, Parcel
details and prepared-label action visible. Current grants must still be enforced
by the server; this is a reproduced UI invalidation/privacy defect, not a claim
that server authorization was bypassed.

Independent existing Station/Business-reader regressions: **9/9 PASS**. Additional
negative UI regression reusing the producer's existing `fixture`: **FAIL** after
the actual intercepted receipt response status was asserted 403; expected detail
count zero, observed one. It uses a synthetic intercepted transport solely to
test real component denial behavior, not physical E2E evidence. Initial isolated
review-config/selector setup errors were corrected and are not defect evidence.

Reproduce by appending this test to the existing Station UI test under Hoang's
writer scope (the shared `fixture` is already defined there):

```ts
test('current receipt denial clears stale private Station detail', async ({ page, context }) => {
  const f = await fixture(context);
  await context.route('**/receipts/*', route => route.fulfill({
    status: 403, contentType: 'application/json', body: '{"code":"AUTHORITY_REQUIRED"}'
  }));
  await page.goto('/operations/station');
  await page.locator('#intake-barcode').fill(f.barcode);
  await page.locator('.so-scan button.pw-primary').click();
  await expect(page.locator('.so-intake')).toBeVisible();
  await page.getByRole('checkbox').check();
  await page.locator('.so-intake fieldset button.pw-primary').click();
  await expect(page.getByRole('heading', { name: 'Kết quả chưa xác định', exact: true })).toBeVisible();
  const denied = page.waitForResponse(r => new URL(r.url()).pathname.includes('/receipts/'));
  await page.getByRole('button', { name: 'Kiểm tra kết quả đã lưu', exact: true }).click();
  expect((await denied).status()).toBe(403);
  await expect(page.locator('.so-intake')).toHaveCount(0);
  expect(f.writes()).toBe(1);
});
```

Smallest expected correction: clear denied view/matched/receipt through the
existing invalidation function on current 401/403/404 recovery errors, while
preserving the uncertain operation/key and prohibiting another physical command.
Add this regression and retain wrong-receipt/unknown/replay assertions. Do not
change grants, expected denial, assertions, timeouts or Station engine policy.

REQUEST_CHANGES applies to this finding. Source/trace correlation agreement can
be acknowledged separately; full product/review acceptance remains blocked until
Hoang's correction and relevant current-source verification.
