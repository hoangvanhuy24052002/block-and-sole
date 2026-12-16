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
const BagPage = lazy(() => import('@/pages/BagPage').then((m) => ({ default: m.BagPage })));
const CheckoutPage = lazy(() => import('@/pages/CheckoutPage').then((m) => ({ default: m.CheckoutPage })));
const OrderConfirmationPage = lazy(() =>
  import('@/pages/OrderConfirmationPage').then((m) => ({ default: m.OrderConfirmationPage })));
const SizeGuidePage = lazy(() => import('@/pages/SizeGuidePage').then((m) => ({ default: m.SizeGuidePage })));
const auth = () => import('@/pages/AuthPages');
const SignInPage = lazy(() => auth().then((m) => ({ default: m.SignInPage })));
const RegisterPage = lazy(() => auth().then((m) => ({ default: m.RegisterPage })));
const ForgotPasswordPage = lazy(() => auth().then((m) => ({ default: m.ForgotPasswordPage })));
const ResetPasswordPage = lazy(() => auth().then((m) => ({ default: m.ResetPasswordPage })));
const VerifyEmailPage = lazy(() => auth().then((m) => ({ default: m.VerifyEmailPage })));
const TwoStepPage = lazy(() => auth().then((m) => ({ default: m.TwoStepPage })));
const ConfirmEmailPage = lazy(() => auth().then((m) => ({ default: m.ConfirmEmailPage })));
const account = () => import('@/pages/account/AccountPages');
const AccountLayout = lazy(() => account().then((m) => ({ default: m.AccountLayout })));
const ProfilePage = lazy(() => account().then((m) => ({ default: m.ProfilePage })));
const AddressesPage = lazy(() => account().then((m) => ({ default: m.AddressesPage })));
const SecurityPage = lazy(() => account().then((m) => ({ default: m.SecurityPage })));
const WishlistPage = lazy(() => account().then((m) => ({ default: m.WishlistPage })));
const orders = () => import('@/pages/account/OrderPages');
const OrdersPage = lazy(() => orders().then((m) => ({ default: m.OrdersPage })));
const OrderPage = lazy(() => orders().then((m) => ({ default: m.OrderPage })));
const MyReviewsPage = lazy(() => orders().then((m) => ({ default: m.MyReviewsPage })));
const TrackOrderPage = lazy(() => import('@/pages/TrackOrderPage').then((m) => ({ default: m.TrackOrderPage })));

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
          { path: 'bag', element: <BagPage /> },
          { path: 'checkout', element: <CheckoutPage /> },
          { path: 'checkout/confirmation/:orderNumber', element: <OrderConfirmationPage /> },
          { path: 'track-order', element: <TrackOrderPage /> },
          { path: 'sign-in', element: <SignInPage /> },
          { path: 'sign-in/two-step', element: <TwoStepPage /> },
          { path: 'register', element: <RegisterPage /> },
          { path: 'forgot-password', element: <ForgotPasswordPage /> },
          { path: 'reset-password', element: <ResetPasswordPage /> },
          { path: 'verify-email', element: <VerifyEmailPage /> },
          { path: 'confirm-email', element: <ConfirmEmailPage /> },
          {
            path: 'account',
            element: <AccountLayout />,
            children: [
              { index: true, element: <ProfilePage /> },
              { path: 'addresses', element: <AddressesPage /> },
              { path: 'security', element: <SecurityPage /> },
              { path: 'wishlist', element: <WishlistPage /> },
              { path: 'orders', element: <OrdersPage /> },
              { path: 'orders/:orderNumber', element: <OrderPage /> },
              { path: 'reviews', element: <MyReviewsPage /> },
            ],
          },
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
