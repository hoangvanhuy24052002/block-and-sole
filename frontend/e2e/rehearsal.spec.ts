import { expect, test, type Page } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { signInWithNewTwoStep } from './admin-helpers';
import { linkFromEmail, PASSWORD, solidPng, sqlRows } from './helpers';

/**
 * The first day of an empty production shop (Phase 17b): the owner is invited from the server, signs in with
 * two-step, adds a warehouse, a brand and a shoe, and everything survives a restart and an update of the API.
 * Runs against the rehearsal copy only (docs/setup.md): `npm run rehearsal`.
 */
test.setTimeout(240_000);

const OWNER = 'owner@example.com';

const compose = (...args: string[]) => execFileSync('docker', ['compose', ...args], { cwd: '..', stdio: 'pipe' }).toString('utf8');

/** Calls the API from inside the page, as the site itself does. */
async function api<T>(page: Page, method: 'POST' | 'PUT', path: string, data?: object, file?: Buffer): Promise<T> {
  const token = (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
  const answer = await page.evaluate(async (call) => {
    const headers: Record<string, string> = { 'X-XSRF-TOKEN': call.token };
    let body: BodyInit;
    if (call.file) {
      const bytes = Uint8Array.from(atob(call.file), (c) => c.charCodeAt(0));
      body = new FormData();
      body.append('file', new File([bytes], 'side.png', { type: 'image/png' }));
    } else {
      headers['Content-Type'] = 'application/json';
      body = JSON.stringify(call.data);
    }
    const response = await fetch(`/api/v1/admin${call.path}`, { method: call.method, headers, body });
    return { status: response.status, text: await response.text() };
  }, { method, path, data, token, file: file?.toString('base64') });
  if (answer.status >= 300) throw new Error(`${method} ${path}: ${answer.status} ${answer.text}`);
  return JSON.parse(answer.text) as T;
}

type Product = {
  id: number; version: number; slug: string;
  colourways: { id: number; variants: { id: number }[]; images: { id: number; version: number }[] }[];
};

test('an empty shop is set up, sells its first shoe and survives a restart', async ({ page, browser }) => {
  test.skip(!process.env.COMPOSE_FILE?.includes('rehearsal'), 'Only against the rehearsal copy (docs/setup.md)');
  const refused: string[] = [];
  page.on('console', (m) => { if (m.type() === 'error' && /Content Security Policy|Mixed Content/.test(m.text())) refused.push(m.text()); });

  await test.step('the shop opens empty, over HTTP/2', async () => {
    await page.goto('/');
    await expect(page.getByRole('main')).toBeVisible();
    expect(await page.evaluate(() => (performance.getEntriesByType('navigation')[0] as PerformanceNavigationTiming).nextHopProtocol))
      .toMatch(/^h[23]$/);
    expect(sqlRows("SELECT count(*) FROM app_user WHERE email LIKE '%@blockandsole.test'")).toEqual(['0']);
  });

  await test.step('the owner accepts the invitation and turns on two-step sign-in', async () => {
    await page.goto(await linkFromEmail(page, OWNER, 'invited'));
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('textbox', { name: /^(Confirm|Repeat)/ }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Create my password' }).click();
    await expect(page.getByText('Your account is ready.')).toBeVisible();
    await signInWithNewTwoStep(page, OWNER);
    await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
    const cookies = await page.context().cookies();
    expect(cookies.length).toBeGreaterThan(1);
    for (const c of cookies) expect(c.secure, c.name).toBe(true);
  });

  let slug = '';
  await test.step('adds a warehouse, a brand and a shoe with a photo over 1 MB', async () => {
    const warehouse = await api<{ id: number }>(page, 'POST', '/inventory/locations', {
      code: 'WH-ON-01', name: 'First warehouse', type: 'WAREHOUSE', shipsOnline: true, city: 'Mississauga', province: 'ON', active: true,
    });
    const brand = await api<{ id: number }>(page, 'POST', '/brands', { name: 'Kerbline', slug: 'kerbline', description: 'First brand', featured: true, active: true });
    const [men] = sqlRows("SELECT id FROM category WHERE path = 'men'");
    let p = await api<Product>(page, 'POST', '/products', {
      name: 'First Runner', slug: '', brandId: brand.id, gender: 'MEN', taxCategory: 'FOOTWEAR_ADULT', categoryIds: [Number(men)],
      description: 'The first shoe.', waterproof: false, featured: true, tags: [],
    });
    p = await api<Product>(page, 'POST', `/products/${p.id}/colourways`, {
      styleCode: 'KB-1001', name: 'Night', filterColour: 'black', regularPrice: 120, salePrice: null, costPrice: 50, active: true,
    });
    const colour = p.colourways[0]?.id ?? 0;
    await api(page, 'POST', `/colourways/${colour}/sizes`, { sizeSystem: 'US_M', from: '9', to: '10', width: 'STANDARD' });
    // Extra bytes after the picture's end make a small image a big file, like a photo from a camera.
    p = await api<Product>(page, 'POST', `/colourways/${colour}/images`, undefined, Buffer.concat([solidPng(1200, 1200, [60, 70, 90]), randomBytes(3_000_000)]));
    const image = p.colourways[0]?.images[0];
    p = await api<Product>(page, 'PUT', `/images/${image?.id}`, { imageType: 'MAIN', altText: 'First Runner, side view', illustrative: false, version: image?.version });
    p = await api<Product>(page, 'PUT', `/colourways/${colour}/stock`, {
      locationId: warehouse.id, quantities: p.colourways[0]?.variants.map((v) => ({ variantId: v.id, onHand: 5, seenOnHand: 0 })),
    });
    p = await api<Product>(page, 'POST', `/products/${p.id}/status`, { status: 'ACTIVE', version: p.version });
    slug = p.slug;
  });

  const seesTheShoe = async () => {
    const context = await browser.newContext();
    const visitor = await context.newPage();
    for (const [path, title] of [['/men', /^Men/], ['/fr/men', /^Hommes/]] as const) {
      await visitor.goto(path);
      await expect(visitor).toHaveTitle(title);
      await expect(visitor.getByRole('link', { name: /First Runner/ }).first()).toBeVisible();
      const photo = visitor.getByRole('img', { name: /First Runner/ }).first();
      await expect.poll(() => photo.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
    }
    await visitor.goto(`/products/${slug}`);
    await expect(visitor.getByRole('heading', { level: 1, name: /First Runner/ })).toBeVisible();
    await context.close();
  };
  const stillSignedIn = async () => {
    await page.goto('/admin');
    await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  };

  await test.step('shoppers see it in English and French', seesTheShoe);

  await test.step('everything survives a restart of the whole shop', async () => {
    compose('stop');
    compose('up', '-d', '--wait', '--no-build');
    await seesTheShoe();
    await stillSignedIn();
  });

  await test.step('a new API container is found without touching the website', async () => {
    compose('up', '-d', '--wait', '--no-build', '--no-deps', '--force-recreate', 'backend');
    await seesTheShoe();
    await stillSignedIn();
  });

  expect(refused).toEqual([]);
});
