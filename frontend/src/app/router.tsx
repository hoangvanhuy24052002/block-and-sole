import { lazy, Suspense } from 'react';
import { createBrowserRouter, Outlet, type RouteObject } from 'react-router';
import { StorefrontLayout } from '@/layouts/StorefrontLayout';
import { HomePage } from '@/pages/HomePage';
import { BrandListPage, CategoryListPage } from '@/pages/ProductListPage';
import { NewArrivalsPage, SalePage, SearchPage, UnderHundredPage } from '@/pages/CataloguePages';
import { NotFoundPage, RouteErrorPage } from '@/pages/ErrorPages';
// Pages people open first stay in the first download (D121): no extra round trip on a slow phone.
import { ProductPage } from '@/pages/ProductPage';
import { BagPage } from '@/pages/BagPage';
import { lang, routerBasename } from '@/lib/locale';

// Loaded on first visit to keep the first download small.
const ReleasesPage = lazy(() => import('@/pages/ReleasesPage').then((m) => ({ default: m.ReleasesPage })));
const BrandsPage = lazy(() => import('@/pages/BrandsPage').then((m) => ({ default: m.BrandsPage })));
const CheckoutPage = lazy(() => import('@/pages/CheckoutPage').then((m) => ({ default: m.CheckoutPage })));
const OrderConfirmationPage = lazy(() =>
  import('@/pages/OrderConfirmationPage').then((m) => ({ default: m.OrderConfirmationPage })));
const SizeGuidePage = lazy(() => import('@/pages/SizeGuidePage').then((m) => ({ default: m.SizeGuidePage })));
const auth = () => import('@/pages/AuthPages');
const SignInPage = lazy(() => auth().then((m) => ({ default: m.SignInPage })));
const RegisterPage = lazy(() => auth().then((m) => ({ default: m.RegisterPage })));
const ForgotPasswordPage = lazy(() => auth().then((m) => ({ default: m.ForgotPasswordPage })));
const ResetPasswordPage = lazy(() => auth().then((m) => ({ default: m.ResetPasswordPage })));
const AcceptInvitationPage = lazy(() => auth().then((m) => ({ default: m.AcceptInvitationPage })));
const VerifyEmailPage = lazy(() => auth().then((m) => ({ default: m.VerifyEmailPage })));
const TwoStepPage = lazy(() => auth().then((m) => ({ default: m.TwoStepPage })));
const ConfirmEmailPage = lazy(() => auth().then((m) => ({ default: m.ConfirmEmailPage })));
const account = () => import('@/pages/account/AccountPages');
const AccountLayout = lazy(() => account().then((m) => ({ default: m.AccountLayout })));
const ProfilePage = lazy(() => account().then((m) => ({ default: m.ProfilePage })));
const AddressesPage = lazy(() => account().then((m) => ({ default: m.AddressesPage })));
const SecurityPage = lazy(() => account().then((m) => ({ default: m.SecurityPage })));
const WishlistPage = lazy(() => account().then((m) => ({ default: m.WishlistPage })));
const RemindersPage = lazy(() => account().then((m) => ({ default: m.RemindersPage })));
const PrivacyPage = lazy(() => import('@/pages/account/PrivacyPage').then((m) => ({ default: m.PrivacyPage })));
const orders = () => import('@/pages/account/OrderPages');
const OrdersPage = lazy(() => orders().then((m) => ({ default: m.OrdersPage })));
const OrderPage = lazy(() => orders().then((m) => ({ default: m.OrderPage })));
const MyReviewsPage = lazy(() => orders().then((m) => ({ default: m.MyReviewsPage })));
const returns = () => import('@/pages/account/ReturnPages');
const ReturnsPage = lazy(() => returns().then((m) => ({ default: m.ReturnsPage })));
const AccountReturnPage = lazy(() => returns().then((m) => ({ default: m.AccountReturnPage })));
const RequestReturnPage = lazy(() => returns().then((m) => ({ default: m.RequestReturnPage })));
const rewardsPages = () => import('@/pages/RewardsPages');
const RewardsPage = lazy(() => rewardsPages().then((m) => ({ default: m.RewardsPage })));
const AccountRewardsPage = lazy(() => rewardsPages().then((m) => ({ default: m.AccountRewardsPage })));
// Admin (Phase 7): its own layout and chunks, never part of the storefront bundle.
const admin = () => import('@/pages/admin/AdminLayout');
const AdminLayout = lazy(() => admin().then((m) => ({ default: m.AdminLayout })));
const AdminHome = lazy(() => admin().then((m) => ({ default: m.AdminHome })));
const RequirePermission = lazy(() => admin().then((m) => ({ default: m.RequirePermission })));
const AdminBrandsPage = lazy(() => import('@/pages/admin/BrandsPage').then((m) => ({ default: m.BrandsPage })));
const AdminCategoriesPage = lazy(() => import('@/pages/admin/CategoriesPage').then((m) => ({ default: m.CategoriesPage })));
const AdminReviewsPage = lazy(() =>
  import('@/pages/admin/ReviewsModerationPage').then((m) => ({ default: m.ReviewsModerationPage })));
const AdminReleasesPage = lazy(() => import('@/pages/admin/ReleasesAdminPage').then((m) => ({ default: m.ReleasesAdminPage })));
const AdminProductsPage = lazy(() => import('@/pages/admin/ProductsPage').then((m) => ({ default: m.ProductsPage })));
const AdminProductEditor = lazy(() => import('@/pages/admin/ProductEditorPage').then((m) => ({ default: m.ProductEditorPage })));
const AdminImageIssuesPage = lazy(() => import('@/pages/admin/ImageIssuesPage').then((m) => ({ default: m.ImageIssuesPage })));
const AdminStockPage = lazy(() => import('@/pages/admin/StockPage').then((m) => ({ default: m.StockPage })));
const AdminTransfersPage = lazy(() => import('@/pages/admin/TransfersPage').then((m) => ({ default: m.TransfersPage })));
const AdminTransferEditor = lazy(() => import('@/pages/admin/TransferEditorPage').then((m) => ({ default: m.TransferEditorPage })));
const AdminSuppliersPage = lazy(() => import('@/pages/admin/SuppliersPage').then((m) => ({ default: m.SuppliersPage })));
const AdminPurchaseOrdersPage = lazy(() => import('@/pages/admin/PurchaseOrdersPage').then((m) => ({ default: m.PurchaseOrdersPage })));
const AdminPurchaseOrderEditor = lazy(() => import('@/pages/admin/PurchaseOrderEditorPage').then((m) => ({ default: m.PurchaseOrderEditorPage })));
const AdminLocationsPage = lazy(() => import('@/pages/admin/LocationsPage').then((m) => ({ default: m.LocationsPage })));
const AdminOrdersPage = lazy(() => import('@/pages/admin/OrdersPage').then((m) => ({ default: m.OrdersPage })));
const AdminOrderDetail = lazy(() => import('@/pages/admin/OrderDetailPage').then((m) => ({ default: m.OrderDetailPage })));
const AdminPickupsPage = lazy(() => import('@/pages/admin/PickupQueuePage').then((m) => ({ default: m.PickupQueuePage })));
const AdminCustomersPage = lazy(() => import('@/pages/admin/CustomersPage').then((m) => ({ default: m.CustomersPage })));
const AdminCustomerDetail = lazy(() => import('@/pages/admin/CustomersPage').then((m) => ({ default: m.CustomerDetailPage })));
const AdminStaffPage = lazy(() => import('@/pages/admin/StaffPage').then((m) => ({ default: m.StaffPage })));
const AdminStaffMember = lazy(() => import('@/pages/admin/StaffPage').then((m) => ({ default: m.StaffMemberPage })));
const AdminAuditPage = lazy(() => import('@/pages/admin/AuditLogPage').then((m) => ({ default: m.AuditLogPage })));
const offers = () => import('@/pages/admin/OffersPage');
const AdminCouponsPage = lazy(() => offers().then((m) => ({ default: m.CouponsPage })));
const AdminPromotionsPage = lazy(() => offers().then((m) => ({ default: m.PromotionsPage })));
const AdminCouponEditor = lazy(() => offers().then((m) => ({ default: m.CouponEditorPage })));
const AdminPromotionEditor = lazy(() => offers().then((m) => ({ default: m.PromotionEditorPage })));
const adminReturns = () => import('@/pages/admin/ReturnsPage');
const AdminReturnsPage = lazy(() => adminReturns().then((m) => ({ default: m.ReturnsPage })));
const AdminReturnDetail = lazy(() => adminReturns().then((m) => ({ default: m.ReturnDetailPage })));
const AdminDashboardPage = lazy(() => import('@/pages/admin/DashboardPage').then((m) => ({ default: m.DashboardPage })));
const AdminAnalyticsPage = lazy(() => import('@/pages/admin/AnalyticsPage').then((m) => ({ default: m.AnalyticsPage })));
const AdminGiftCardsPage = lazy(() => import('@/pages/admin/GiftCardsPage').then((m) => ({ default: m.GiftCardsPage })));
const AdminGiftCardDetail = lazy(() => import('@/pages/admin/GiftCardsPage').then((m) => ({ default: m.GiftCardDetailPage })));
const AdminHomepagePage = lazy(() => import('@/pages/admin/HomepagePage').then((m) => ({ default: m.HomepagePage })));
const AdminHelpContentPage = lazy(() => import('@/pages/admin/HelpContentPage').then((m) => ({ default: m.HelpContentPage })));
const AdminStoresPage = lazy(() => import('@/pages/admin/StoresAdminPage').then((m) => ({ default: m.StoresAdminPage })));
const AdminStoreEditor = lazy(() => import('@/pages/admin/StoresAdminPage').then((m) => ({ default: m.StoreEditorPage })));
const campaignPages = () => import('@/pages/admin/CampaignsPage');
const AdminCampaignsPage = lazy(() => campaignPages().then((m) => ({ default: m.CampaignsPage })));
const AdminCampaignPage = lazy(() => campaignPages().then((m) => ({ default: m.CampaignPage })));
const AdminSubscribersPage = lazy(() => import('@/pages/admin/SubscribersPage').then((m) => ({ default: m.SubscribersPage })));
const marketingPages = () => import('@/pages/MarketingPages');
const ConfirmSubscriptionPage = lazy(() => marketingPages().then((m) => ({ default: m.ConfirmSubscriptionPage })));
const UnsubscribePage = lazy(() => marketingPages().then((m) => ({ default: m.UnsubscribePage })));
const AdminSupportPage = lazy(() => import('@/pages/admin/SupportInboxPage').then((m) => ({ default: m.SupportInboxPage })));
const AdminSupportTicket = lazy(() => import('@/pages/admin/SupportInboxPage').then((m) => ({ default: m.SupportTicketAdminPage })));
const AdminSettingsPage = lazy(() => import('@/pages/admin/SettingsPage').then((m) => ({ default: m.SettingsPage })));
const giftCards = () => import('@/pages/GiftCardPages');
const GiftCardsPage = lazy(() => giftCards().then((m) => ({ default: m.GiftCardsPage })));
const GiftCardPurchasePage = lazy(() => giftCards().then((m) => ({ default: m.GiftCardPurchasePage })));
const GiftCardBalancePage = lazy(() => giftCards().then((m) => ({ default: m.GiftCardBalancePage })));
const FaqPage = lazy(() => import('@/pages/HelpPages').then((m) => ({ default: m.FaqPage })));
const PolicyPage = lazy(() => import('@/pages/HelpPages').then((m) => ({ default: m.PolicyPage })));
const stores = () => import('@/pages/StorePages');
const StoresPage = lazy(() => stores().then((m) => ({ default: m.StoresPage })));
const StorePage = lazy(() => stores().then((m) => ({ default: m.StorePage })));
const support = () => import('@/pages/SupportPages');
const ContactPage = lazy(() => support().then((m) => ({ default: m.ContactPage })));
const GuestTicketPage = lazy(() => support().then((m) => ({ default: m.GuestTicketPage })));
const SupportTicketsPage = lazy(() => support().then((m) => ({ default: m.SupportTicketsPage })));
const NewTicketPage = lazy(() => support().then((m) => ({ default: m.NewTicketPage })));
const SupportTicketPage = lazy(() => support().then((m) => ({ default: m.SupportTicketPage })));
const notificationPages = () => import('@/pages/account/NotificationPages');
const NotificationsPage = lazy(() => notificationPages().then((m) => ({ default: m.NotificationsPage })));
const NotificationSettingsPage = lazy(() => notificationPages().then((m) => ({ default: m.NotificationSettingsPage })));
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

/** Returns: managers see all; store staff see drop-off returns for their store (the server checks which). */
const RETURNS_PAGE = ['returns.manage', 'returns.receive'] as const;

/** Order managers open any order; store staff open their store's pickup orders (the server checks which). */
const ORDER_PAGE = ['order.view', 'pickup.manage'] as const;

export const routes: RouteObject[] = [
  {
    path: '/admin',
    errorElement: <RouteErrorPage />,
    element: (
      <Suspense fallback={null}>
        <AdminLayout />
      </Suspense>
    ),
    children: [
      {
        errorElement: <RouteErrorPage />,
        element: (
          <Suspense fallback={null}>
            <OutletBoundary />
          </Suspense>
        ),
        children: [
          { index: true, element: <AdminHome /> },
          { path: 'dashboard', element: <RequirePermission permission="analytics.view"><AdminDashboardPage /></RequirePermission> },
          { path: 'analytics', element: <RequirePermission permission="analytics.view"><AdminAnalyticsPage /></RequirePermission> },
          { path: 'orders', element: <RequirePermission permission="order.view"><AdminOrdersPage /></RequirePermission> },
          { path: 'orders/:number', element: <RequirePermission permission={ORDER_PAGE}><AdminOrderDetail /></RequirePermission> },
          { path: 'returns', element: <RequirePermission permission={RETURNS_PAGE}><AdminReturnsPage /></RequirePermission> },
          { path: 'returns/:number', element: <RequirePermission permission={RETURNS_PAGE}><AdminReturnDetail /></RequirePermission> },
          { path: 'support', element: <RequirePermission permission="support.manage"><AdminSupportPage /></RequirePermission> },
          { path: 'support/:number', element: <RequirePermission permission="support.manage"><AdminSupportTicket /></RequirePermission> },
          { path: 'pickups', element: <RequirePermission permission="pickup.manage"><AdminPickupsPage /></RequirePermission> },
          { path: 'customers', element: <RequirePermission permission="customer.manage"><AdminCustomersPage /></RequirePermission> },
          { path: 'customers/:id', element: <RequirePermission permission="customer.manage"><AdminCustomerDetail /></RequirePermission> },
          { path: 'staff', element: <RequirePermission permission="staff.manage"><AdminStaffPage /></RequirePermission> },
          { path: 'staff/:id', element: <RequirePermission permission="staff.manage"><AdminStaffMember /></RequirePermission> },
          { path: 'products', element: <RequirePermission permission="product.manage"><AdminProductsPage /></RequirePermission> },
          { path: 'releases', element: <RequirePermission permission="product.manage"><AdminReleasesPage /></RequirePermission> },
          { path: 'products/new', element: <RequirePermission permission="product.manage"><AdminProductEditor /></RequirePermission> },
          { path: 'products/:id', element: <RequirePermission permission="product.manage"><AdminProductEditor /></RequirePermission> },
          { path: 'image-issues', element: <RequirePermission permission="product.manage"><AdminImageIssuesPage /></RequirePermission> },
          { path: 'brands', element: <RequirePermission permission="product.manage"><AdminBrandsPage /></RequirePermission> },
          { path: 'categories', element: <RequirePermission permission="product.manage"><AdminCategoriesPage /></RequirePermission> },
          { path: 'reviews', element: <RequirePermission permission="review.moderate"><AdminReviewsPage /></RequirePermission> },
          { path: 'stock', element: <RequirePermission permission="stock.view"><AdminStockPage /></RequirePermission> },
          { path: 'transfers', element: <RequirePermission permission="transfer.manage"><AdminTransfersPage /></RequirePermission> },
          { path: 'transfers/new', element: <RequirePermission permission="transfer.manage"><AdminTransferEditor /></RequirePermission> },
          { path: 'transfers/:id', element: <RequirePermission permission="transfer.manage"><AdminTransferEditor /></RequirePermission> },
          { path: 'purchase-orders', element: <RequirePermission permission="supplier.manage"><AdminPurchaseOrdersPage /></RequirePermission> },
          { path: 'purchase-orders/new', element: <RequirePermission permission="supplier.manage"><AdminPurchaseOrderEditor /></RequirePermission> },
          { path: 'purchase-orders/:id', element: <RequirePermission permission="supplier.manage"><AdminPurchaseOrderEditor /></RequirePermission> },
          { path: 'suppliers', element: <RequirePermission permission="supplier.manage"><AdminSuppliersPage /></RequirePermission> },
          { path: 'stores', element: <RequirePermission permission="warehouse.manage"><AdminStoresPage /></RequirePermission> },
          { path: 'stores/:id', element: <RequirePermission permission="warehouse.manage"><AdminStoreEditor /></RequirePermission> },
          { path: 'locations', element: <RequirePermission permission="warehouse.manage"><AdminLocationsPage /></RequirePermission> },
          { path: 'coupons', element: <RequirePermission permission="pricing.manage"><AdminCouponsPage /></RequirePermission> },
          { path: 'coupons/new', element: <RequirePermission permission="pricing.manage"><AdminCouponEditor /></RequirePermission> },
          { path: 'coupons/:id', element: <RequirePermission permission="pricing.manage"><AdminCouponEditor /></RequirePermission> },
          { path: 'promotions', element: <RequirePermission permission="pricing.manage"><AdminPromotionsPage /></RequirePermission> },
          { path: 'promotions/new', element: <RequirePermission permission="pricing.manage"><AdminPromotionEditor /></RequirePermission> },
          { path: 'promotions/:id', element: <RequirePermission permission="pricing.manage"><AdminPromotionEditor /></RequirePermission> },
          { path: 'gift-cards', element: <RequirePermission permission="pricing.manage"><AdminGiftCardsPage /></RequirePermission> },
          { path: 'gift-cards/:id', element: <RequirePermission permission="pricing.manage"><AdminGiftCardDetail /></RequirePermission> },
          { path: 'homepage', element: <RequirePermission permission="content.manage"><AdminHomepagePage /></RequirePermission> },
          { path: 'help-content', element: <RequirePermission permission="content.manage"><AdminHelpContentPage /></RequirePermission> },
          { path: 'campaigns', element: <RequirePermission permission="campaign.manage"><AdminCampaignsPage /></RequirePermission> },
          { path: 'campaigns/:id', element: <RequirePermission permission="campaign.manage"><AdminCampaignPage /></RequirePermission> },
          { path: 'subscribers', element: <RequirePermission permission="campaign.manage"><AdminSubscribersPage /></RequirePermission> },
          { path: 'settings', element: <RequirePermission permission="settings.manage"><AdminSettingsPage /></RequirePermission> },
          { path: 'audit', element: <RequirePermission permission="audit.view"><AdminAuditPage /></RequirePermission> },
          { path: '*', element: <NotFoundPage /> },
        ],
      },
    ],
  },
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
          { path: 'newsletter/confirm', element: <ConfirmSubscriptionPage /> },
          { path: 'unsubscribe', element: <UnsubscribePage /> },
          { path: 'rewards', element: <RewardsPage /> },
          { path: 'gift-cards', element: <GiftCardsPage /> },
          { path: 'gift-cards/balance', element: <GiftCardBalancePage /> },
          { path: 'gift-cards/purchase/:number', element: <GiftCardPurchasePage /> },
          { path: 'stores', element: <StoresPage /> },
          { path: 'stores/:slug', element: <StorePage /> },
          { path: 'help/faq', element: <FaqPage /> },
          { path: 'help/contact', element: <ContactPage /> },
          { path: 'help/contact/ticket', element: <GuestTicketPage /> },
          { path: 'help/:slug', element: <PolicyPage /> },
          { path: 'sign-in', element: <SignInPage /> },
          { path: 'sign-in/two-step', element: <TwoStepPage /> },
          { path: 'register', element: <RegisterPage /> },
          { path: 'forgot-password', element: <ForgotPasswordPage /> },
          { path: 'reset-password', element: <ResetPasswordPage /> },
          { path: 'accept-invitation', element: <AcceptInvitationPage /> },
          { path: 'verify-email', element: <VerifyEmailPage /> },
          { path: 'confirm-email', element: <ConfirmEmailPage /> },
          {
            path: 'account',
            element: <AccountLayout />,
            children: [
              { index: true, element: <ProfilePage /> },
              { path: 'addresses', element: <AddressesPage /> },
              { path: 'security', element: <SecurityPage /> },
              { path: 'privacy', element: <PrivacyPage /> },
              { path: 'wishlist', element: <WishlistPage /> },
              { path: 'reminders', element: <RemindersPage /> },
              { path: 'orders', element: <OrdersPage /> },
              { path: 'orders/:orderNumber', element: <OrderPage /> },
              { path: 'orders/:orderNumber/return', element: <RequestReturnPage /> },
              { path: 'returns', element: <ReturnsPage /> },
              { path: 'returns/:returnNumber', element: <AccountReturnPage /> },
              { path: 'reviews', element: <MyReviewsPage /> },
              { path: 'rewards', element: <AccountRewardsPage /> },
              { path: 'support', element: <SupportTicketsPage /> },
              { path: 'support/new', element: <NewTicketPage /> },
              { path: 'support/:number', element: <SupportTicketPage /> },
              { path: 'notifications', element: <NotificationsPage /> },
              { path: 'notifications/settings', element: <NotificationSettingsPage /> },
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
  // The admin is English only (D110): /fr/admin… opens the English admin.
  if (lang() === 'fr' && /^\/fr\/admin(\/|$)/.test(window.location.pathname)) {
    window.location.replace(window.location.pathname.slice(3) + window.location.search);
  }
  // French pages are the same routes under /fr (D110); every link and navigate() gets the prefix from the basename.
  const router = createBrowserRouter(routes, { basename: routerBasename() });
  // The server fills in this address's description, canonical and product data (D115). Once the visitor moves to
  // another page they would describe the wrong one, so they go.
  const firstPath = window.location.pathname;
  const stop = router.subscribe(() => {
    if (window.location.pathname === firstPath) return;
    document.querySelectorAll('[data-seo]').forEach((el) => el.remove());
    stop();
  });
  return router;
}
