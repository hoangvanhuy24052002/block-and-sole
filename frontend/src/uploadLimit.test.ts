import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, it } from 'vitest';

/** nginx's own default is 1 MB: product photos and support images would fail on the real site only (I42). */
it('nginx lets through every upload the API accepts', () => {
  const nginx = readFileSync(resolve(process.cwd(), 'nginx.conf'), 'utf8');
  const api = readFileSync(resolve(process.cwd(), '../backend/src/main/resources/application.yml'), 'utf8');
  const limits = [...nginx.matchAll(/client_max_body_size\s+(\d+)m;/g)].map((m) => Number(m[1]));
  const accepted = Number(/max-request-size:\s*(\d+)MB/.exec(api)?.[1]);
  expect(accepted).toBeGreaterThan(0);
  expect(limits.length).toBeGreaterThan(0);
  expect(Math.min(...limits)).toBeGreaterThanOrEqual(accepted);
});
