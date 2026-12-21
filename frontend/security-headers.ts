/**
 * Security headers for the shop's pages (D119). The one list used by `vite preview` and checked against
 * nginx.conf by `src/securityHeaders.test.ts`, so production and local checks never drift apart.
 *
 * Scripts: only our own bundle and Stripe.js (loaded at payment). Frames: Stripe's card fields and 3-D Secure,
 * and our own campaign preview. No inline scripts; inline styles stay allowed for positioning set by React.
 */
export const CONTENT_SECURITY_POLICY = [
  "default-src 'self'",
  "script-src 'self' https://js.stripe.com",
  "frame-src 'self' https://js.stripe.com https://hooks.stripe.com",
  "connect-src 'self' https://api.stripe.com",
  "img-src 'self' data: blob: https://res.cloudinary.com https://*.stripe.com",
  "style-src 'self' 'unsafe-inline'",
  "font-src 'self'",
  "object-src 'none'",
  "frame-ancestors 'none'",
  "base-uri 'self'",
  "form-action 'self'",
].join('; ');

export const SECURITY_HEADERS = {
  'Content-Security-Policy': CONTENT_SECURITY_POLICY,
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'strict-origin-when-cross-origin',
  'X-Frame-Options': 'DENY',
  'Permissions-Policy': 'camera=(), microphone=(), geolocation=(), payment=(self "https://js.stripe.com")',
  // Browsers ignore this over plain HTTP, so local runs are unaffected.
  'Strict-Transport-Security': 'max-age=31536000; includeSubDomains',
};
