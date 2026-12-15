import { lazy, Suspense } from 'react';
import { createBrowserRouter, Outlet, type RouteObject } from 'react-router';
import { StorefrontLayout } from '@/layouts/StorefrontLayout';
import { HomePage } from '@/pages/HomePage';
import { BrandListPage, CategoryListPage } from '@/pages/ProductListPage';
import { NewArrivalsPage, ReleasesPage, SalePage, SearchPage, UnderHundredPage } from '@/pages/CataloguePages';
import { NotFoundPage, RouteErrorPage } from '@/pages/ErrorPages';

// Loaded on first visit to keep the first download small.
const ProductPage = lazy(() => import('@/pages/ProductPage').then((m) => ({ default: m.ProductPage })));
const BrandsPage = lazy(() => import('@/pages/BrandsPage').then((m) => ({ default: m.BrandsPage })));
const SizeGuidePage = lazy(() => import('@/pages/SizeGuidePage').then((m) => ({ default: m.SizeGuidePage })));

// Developer reference: the condition is false in production builds, so the page is not bundled.
const devRoutes: RouteObject[] = import.meta.env.DEV
  ? [
      {
        path: 'design-system',
        Component: lazy(() => import('@/pages/DesignSystemPage').then((m) => ({ default: m.DesignSystemPage }))),
      },
    ]
  : [];

export const routes: RouteObject[] = [
  {
    path: '/',
    element: <StorefrontLayout />,
    errorElement: <RouteErrorPage />,
    children: [
      {
        errorElement: <RouteErrorPage />,
        element: (
          <Suspense fallback={null}>
            <OutletBoundary />
          </Suspense>
        ),
        children: [
          { index: true, element: <HomePage /> },
          { path: 'new-arrivals', element: <NewArrivalsPage /> },
          { path: 'sale', element: <SalePage /> },
          { path: 'under-100', element: <UnderHundredPage /> },
          { path: 'releases', element: <ReleasesPage /> },
          { path: 'search', element: <SearchPage /> },
          { path: 'brands', element: <BrandsPage /> },
          { path: 'brands/:slug', element: <BrandListPage /> },
          { path: 'products/:slug', element: <ProductPage /> },
          { path: 'size-guide', element: <SizeGuidePage /> },
          ...devRoutes,
          // Category pages: /men, /women/running. Unknown paths get the 404 page from the API's 404.
          { path: ':department', element: <CategoryListPage /> },
          { path: ':department/:sub', element: <CategoryListPage /> },
          { path: '*', element: <NotFoundPage /> },
        ],
      },
    ],
  },
];

function OutletBoundary() {
  return <Outlet />;
}

export function createAppRouter() {
  return createBrowserRouter(routes);
}
