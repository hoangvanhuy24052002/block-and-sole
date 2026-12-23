import { defineConfig, devices } from '@playwright/test';

/**
 * Browser checks against a running stack (API on :8080, Vite on :5173). Start them first;
 * see docs/setup.md. BASE_URL points the checks at another environment.
 */
const onlyWhenNamed = ['speed.spec', 'rehearsal.spec'];

export default defineConfig({
  testDir: './e2e',
  // Those two run against another shop, where there is nothing of ours to take away.
  globalTeardown: onlyWhenNamed.some((name) => process.argv.some((arg) => arg.includes(name))) ? undefined : './e2e/teardown.ts',
  // Run only when named: the slow, throttled speed run (D122, npm run speed) and the first day of an empty
  // production shop (npm run rehearsal, docs/setup.md).
  testIgnore: onlyWhenNamed.filter((name) => !process.argv.some((arg) => arg.includes(name)))
    .map((name) => `**/${name}.ts`),
  fullyParallel: false,
  // One at a time: the specs share one database, rate limiter and test product.
  workers: 1,
  forbidOnly: !!process.env.CI,
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: process.env.BASE_URL ?? 'http://localhost:5173',
    trace: 'retain-on-failure',
    // The rehearsal of the production setup signs its own certificate.
    ignoreHTTPSErrors: process.env.BASE_URL?.startsWith('https://shop.localhost') ?? false,
    // Chromium keeps nothing in its cache on a site whose certificate it had to excuse, which spoils speed runs.
    // TRUST_CERT is the certificate's fingerprint (docs/setup.md): with it the certificate counts as a real one.
    launchOptions: process.env.TRUST_CERT
      ? { args: [`--ignore-certificate-errors-spki-list=${process.env.TRUST_CERT}`] }
      : {},
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
