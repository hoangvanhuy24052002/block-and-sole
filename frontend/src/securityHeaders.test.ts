import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';
import { CONTENT_SECURITY_POLICY, SECURITY_HEADERS } from '../security-headers.ts';

/** nginx (production) and `vite preview` must send the same security headers (D119). */
describe('security headers', () => {
  const nginx = readFileSync(resolve(process.cwd(), 'nginx-security-headers.conf'), 'utf8');
  const site = readFileSync(resolve(process.cwd(), 'nginx.conf'), 'utf8');

  it('nginx sends every header with the same value', () => {
    for (const [name, value] of Object.entries(SECURITY_HEADERS)) {
      expect(nginx).toContain(`add_header ${name} "${value.split('"').join('\\"')}" always;`);
    }
    expect(nginx.match(/add_header/g)).toHaveLength(Object.keys(SECURITY_HEADERS).length);
  });

  it('every nginx location that sets its own headers also includes the security headers', () => {
    expect(site).toContain('include /etc/nginx/security-headers.conf;');
    for (const block of site.split(/\n\s*location /).slice(1)) {
      if (block.includes('add_header')) expect(block).toContain('include /etc/nginx/security-headers.conf;');
    }
  });

  it('allows Stripe and nothing inline for scripts', () => {
    expect(CONTENT_SECURITY_POLICY).toContain("script-src 'self' https://js.stripe.com");
    expect(CONTENT_SECURITY_POLICY).toContain('connect-src \'self\' https://api.stripe.com');
    expect(CONTENT_SECURITY_POLICY).not.toMatch(/script-src[^;]*'unsafe-(inline|eval)'/);
    expect(CONTENT_SECURITY_POLICY).toContain("frame-ancestors 'none'");
  });
});
