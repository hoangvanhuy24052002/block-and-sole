import { lazy, Suspense } from 'react';
import { createBrowserRouter, Outlet, type RouteObject } from 'react-router';
import { StorefrontLayout } from '@/layouts/StorefrontLayout';
import { HomePage } from '@/pages/HomePage';
import { NotFoundPage, RouteErrorPage } from '@/pages/ErrorPages';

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
        children: [{ index: true, element: <HomePage /> }, ...devRoutes, { path: '*', element: <NotFoundPage /> }],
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
