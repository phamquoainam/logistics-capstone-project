import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { resolve } from 'node:path';
import { build } from 'vite';
import react from '@vitejs/plugin-react';

// Isolated routing units only. Compile the actual private hook without changing
// production exports or exposing a global router/test endpoint in the product.
const files = new Map<string, { body: string | Buffer; contentType: string }>();
test.beforeAll(async () => {
  const hook = resolve('src/customer/ShippingDrafts.tsx').replaceAll('\\', '/');
  const entry = '\0personal-navigation-probe.mjs';
  const result = await build({
    configFile: false, root: process.cwd(), logLevel: 'error',
    plugins: [{
      name: 'isolated-personal-navigation-probe', enforce: 'pre',
      resolveId(id) { if (id === 'virtual:personal-navigation-probe') return entry; },
      load(id) {
        if (id !== entry) return;
        return `import React from 'react';
import { createRoot } from 'react-dom/client';
import { createMemoryRouter, RouterProvider, Link, useLocation, useNavigate } from 'react-router-dom';
import { useLeaveWarning } from ${JSON.stringify(hook)};
const h = React.createElement;
function Form() {
  const [value, setValue] = React.useState('');
  const release = useLeaveWarning(value.length > 0), navigate = useNavigate();
  return h('section', null,
    h('input', { id: 'probe-input', 'aria-label': 'Unsaved input', value, onChange: e => setValue(e.target.value) }),
    h('button', { onClick: () => navigate('/away') }, 'Programmatic leave'),
    h('button', { onClick: () => { release('/away'); navigate('/away'); } }, 'Known committed result'));
}
function Screen() {
  const location = useLocation();
  return location.pathname === '/edit' ? h(Form) : h('main', null,
    h('h1', null, 'Away'), h(Link, { to: '/edit' }, 'Edit again'));
}
const router = createMemoryRouter([{ path: '*', element: h(Screen) }], { initialEntries: ['/edit'] });
createRoot(document.getElementById('probe')).render(h(React.StrictMode, null, h(RouterProvider, { router })));
`;
      },
      transform(code, id) {
        if (id.split('?')[0].replaceAll('\\', '/') === hook) return code + '\nexport { useLeaveWarning };';
      },
    }, react()],
    build: { write: false, minify: false, rolldownOptions: { input: 'virtual:personal-navigation-probe', output: { entryFileNames: 'probe.mjs' } } },
  });
  for (const output of Array.isArray(result) ? result : [result]) {
    if (!('output' in output)) throw new Error('ISOLATED_PROBE_OUTPUT_REQUIRED');
    for (const file of output.output) files.set(file.fileName, file.type === 'chunk'
      ? { body: file.code, contentType: 'text/javascript' }
      : { body: typeof file.source === 'string' ? file.source : Buffer.from(file.source), contentType: 'text/css' });
  }
  if (!files.has('probe.mjs')) throw new Error('ACTUAL_NAVIGATION_HOOK_PROBE_REQUIRED');
});

async function probe(page: Page) {
  await page.route('**/__personal_navigation_probe', route => route.fulfill({ contentType: 'text/html', body: '<div id="probe"></div><script type="module" src="/__personal_navigation_probe/probe.mjs"></script>' }));
  await page.route('**/__personal_navigation_probe/*', route => {
    const file = files.get(new URL(route.request().url()).pathname.replace('/__personal_navigation_probe/', ''));
    return file ? route.fulfill(file) : route.fulfill({ status: 404, body: 'ISOLATED_ASSET_NOT_FOUND' });
  });
  await page.goto('/__personal_navigation_probe');
  await expect(page.getByLabel('Unsaved input')).toBeVisible();
}

test('programmatic navigation Cancel retains the dirty form, Confirm leaves without an implicit save', async ({ page }) => {
  await probe(page); await page.getByLabel('Unsaved input').fill('Synthetic unsaved programmatic input');
  const dialogs: string[] = []; page.on('dialog', async dialog => { dialogs.push(dialog.type()); await dialog.dismiss(); });
  await page.getByRole('button', { name: 'Programmatic leave', exact: true }).click();
  await expect.poll(() => dialogs.length).toBe(1);
  await expect(page.getByLabel('Unsaved input')).toHaveValue('Synthetic unsaved programmatic input');
  await expect(page.getByRole('heading', { name: 'Away', exact: true })).toHaveCount(0);
  page.removeAllListeners('dialog'); page.once('dialog', dialog => dialog.accept());
  await page.getByRole('button', { name: 'Programmatic leave', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Away', exact: true })).toBeVisible();
});

test('pristine and committed programmatic navigation do not warn and a remounted clean form has no stale blocker', async ({ page }) => {
  await probe(page); const dialogs: string[] = [];
  page.on('dialog', async dialog => { dialogs.push(dialog.type()); await dialog.dismiss(); });
  await page.getByRole('button', { name: 'Programmatic leave', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Away', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Edit again', exact: true }).click();
  await page.getByLabel('Unsaved input').fill('Synthetic committed value');
  await page.getByRole('button', { name: 'Known committed result', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Away', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Edit again', exact: true }).click();
  await page.getByRole('button', { name: 'Programmatic leave', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Away', exact: true })).toBeVisible();
  expect(dialogs).toEqual([]);
});
