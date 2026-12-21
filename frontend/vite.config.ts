/// <reference types="vitest/config" />
import { fileURLToPath, URL } from 'node:url';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';
import { defineConfig } from 'vite';
import { SECURITY_HEADERS } from './security-headers.ts';
import { seoHead } from './seo-head.ts';

const apiTarget = process.env.VITE_API_PROXY_TARGET ?? 'http://localhost:8080';


export default defineConfig({
  plugins: [react(), tailwindcss(), seoHead(apiTarget)],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  server: {
    port: 5173,
    strictPort: true,
    // Same-site setup: the browser only ever talks to :5173, so session cookies stay first-party.
    proxy: {
      '/api': { target: apiTarget, changeOrigin: false },
      '/media': { target: apiTarget, changeOrigin: false },
      '/sitemap.xml': { target: apiTarget, rewrite: () => '/api/v1/seo/sitemap.xml' },
      '/robots.txt': { target: apiTarget, rewrite: () => '/api/v1/seo/robots.txt' },
    },
  },
  // D121: the libraries every page needs get their own chunks, so the shop's code stays small and the
  // libraries stay cached between releases. Only libraries the first page loads anyway are named here: a
  // broad node_modules group would pull checkout-only libraries (Stripe, forms) into the first load.
  build: {
    rolldownOptions: {
      output: {
        codeSplitting: {
          groups: [
            { name: 'react', test: /node_modules[\\/](react|react-dom|scheduler|react-router)[\\/]/ },
            { name: 'libs', test: /node_modules[\\/](@tanstack|i18next|react-i18next|zustand)[\\/]/ },
          ],
        },
      },
    },
  },
  // `vite preview` serves the production build with the same headers as nginx (D119), so local checks see
  // the real Content Security Policy. The dev server has none: its hot reload needs inline scripts.
  preview: {
    port: 4173,
    strictPort: true,
    headers: SECURITY_HEADERS,
    proxy: {
      '/api': { target: apiTarget, changeOrigin: false },
      '/media': { target: apiTarget, changeOrigin: false },
      '/sitemap.xml': { target: apiTarget, rewrite: () => '/api/v1/seo/sitemap.xml' },
      '/robots.txt': { target: apiTarget, rewrite: () => '/api/v1/seo/robots.txt' },
    },
  },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}'],
    globals: false,
    setupFiles: ['./src/test/setup.ts'],
    css: false,
    restoreMocks: true,
  },
});
