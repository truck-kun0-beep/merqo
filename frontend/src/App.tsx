import { lazy, Suspense } from 'react'
import { Navigate, Route, Routes } from 'react-router-dom'
import AppShell from './components/AppShell'
import HomePage from './pages/HomePage'
import LoginPage from './pages/LoginPage'
import LocationsPage from './pages/LocationsPage'
import UsersPage from './pages/UsersPage'
import UserDetailPage from './pages/UserDetailPage'
import PermissionTemplatesPage from './pages/PermissionTemplatesPage'
import AuditPage from './pages/AuditPage'
import SettingsPage from './pages/SettingsPage'
import ChangePasswordPage from './pages/ChangePasswordPage'
import ProductsPage from './pages/ProductsPage'
import ProductDetailPage from './pages/ProductDetailPage'
import CategoriesPage from './pages/CategoriesPage'
import BrandsPage from './pages/BrandsPage'
import CatalogImportPage from './pages/CatalogImportPage'
import PromotionsPage from './pages/PromotionsPage'
import InventoryPage from './pages/InventoryPage'
import StockCountsPage from './pages/StockCountsPage'
import InspectionsPage from './pages/InspectionsPage'
import ApprovalPinPage from './pages/ApprovalPinPage'
import TransfersPage from './pages/TransfersPage'
import TransferDetailPage from './pages/TransferDetailPage'
import PosPage from './pages/PosPage'
import SalesHistoryPage from './pages/SalesHistoryPage'
import OrdersPage from './pages/OrdersPage'
import OrderDetailPage from './pages/OrderDetailPage'
import ManualOrderPage from './pages/ManualOrderPage'
import ShippingPage from './pages/ShippingPage'
import WarehouseAvailabilityPage from './pages/WarehouseAvailabilityPage'
import IntegrationClientsPage from './pages/IntegrationClientsPage'
import DemoConsolePage from './pages/DemoConsolePage'
import PaymentsPage from './pages/PaymentsPage'
import SuppliersPage from './pages/SuppliersPage'
import SupplierDetailPage from './pages/SupplierDetailPage'
import SupplierSearchPage from './pages/SupplierSearchPage'
import PayablesPage from './pages/PayablesPage'
import PurchaseOrdersPage from './pages/PurchaseOrdersPage'
import PurchaseOrderEditorPage from './pages/PurchaseOrderEditorPage'
import PurchaseOrderDetailPage from './pages/PurchaseOrderDetailPage'
import PurchaseOrderReceivePage from './pages/PurchaseOrderReceivePage'
import RestockSuggestionsPage from './pages/RestockSuggestionsPage'
import QuickPurchasePage from './pages/QuickPurchasePage'
import DevReceiptPreviewPage from './pages/DevReceiptPreviewPage'
import CostsPage from './pages/CostsPage'
import AllocationPage from './pages/AllocationPage'
import CapitalPage from './pages/CapitalPage'
import ReportsPage from './pages/ReportsPage'
import ActionCenterPage from './pages/ActionCenterPage'
import NotFoundPage from './pages/NotFoundPage'
import RequireSession, { RequireSignedOut } from './session/RequireSession'

const HelpRoutes = lazy(() => import('./pages/help/HelpRoutes'))

/**
 * The route table of the Merqo web client.
 */
export default function App() {
  return (
    <Routes>
      <Route
        path="/login"
        element={
          <RequireSignedOut>
            <LoginPage />
          </RequireSignedOut>
        }
      />
      <Route
        path="/about/*"
        element={
          <Suspense
            fallback={
              <div className="mx-auto max-w-4xl px-4 py-12 text-center text-sm text-slate-600">
                Loading Help center...
              </div>
            }
          >
            <HelpRoutes />
          </Suspense>
        }
      />
      <Route element={<AppShell />}>
        <Route
          index
          element={
            <RequireSession>
              <HomePage />
            </RequireSession>
          }
        />
        <Route path="definitions" element={<Navigate to="/about/reports-numbers" replace />} />
        <Route path="reports/definitions" element={<Navigate to="/about/reports-numbers" replace />} />
        <Route
          path="reports"
          element={
            <RequireSession permission="FINANCE_REPORT_VIEW">
              <ReportsPage />
            </RequireSession>
          }
        />
        <Route
          path="costs"
          element={
            <RequireSession permission="COST_VIEW">
              <CostsPage />
            </RequireSession>
          }
        />
        <Route
          path="costs/allocation"
          element={
            <RequireSession anyPermission={['DASHBOARD_COMPANY_VIEW', 'COST_EDIT_FIXED']}>
              <AllocationPage />
            </RequireSession>
          }
        />
        <Route
          path="capital"
          element={
            <RequireSession>
              <CapitalPage />
            </RequireSession>
          }
        />
        <Route
          path="action-center"
          element={
            <RequireSession
              anyPermission={[
                'ACTION_CENTER_VIEW',
                'INVENTORY_VIEW',
                'ORDER_VIEW',
                'PAYMENT_VERIFY',
                'SHIPMENT_VIEW',
                'SUPPLIER_VIEW',
                'PO_APPROVE',
              ]}
            >
              <ActionCenterPage />
            </RequireSession>
          }
        />
        <Route
          path="pos"
          element={
            <RequireSession permission="POS_SELL">
              <PosPage />
            </RequireSession>
          }
        />
        <Route
          path="pos/sales"
          element={
            <RequireSession anyPermission={['POS_SELL', 'POS_REFUND', 'POS_REPRINT']}>
              <SalesHistoryPage />
            </RequireSession>
          }
        />
        <Route
          path="catalog/products"
          element={
            <RequireSession permission="PRODUCT_VIEW">
              <ProductsPage />
            </RequireSession>
          }
        />
        <Route
          path="catalog/products/:id"
          element={
            <RequireSession permission="PRODUCT_VIEW">
              <ProductDetailPage />
            </RequireSession>
          }
        />
        <Route
          path="catalog/categories"
          element={
            <RequireSession permission="PRODUCT_VIEW">
              <CategoriesPage />
            </RequireSession>
          }
        />
        <Route
          path="catalog/brands"
          element={
            <RequireSession permission="PRODUCT_VIEW">
              <BrandsPage />
            </RequireSession>
          }
        />
        <Route
          path="catalog/import"
          element={
            <RequireSession anyPermission={['PRODUCT_CREATE', 'PRODUCT_EDIT']}>
              <CatalogImportPage />
            </RequireSession>
          }
        />
        <Route
          path="promotions"
          element={
            <RequireSession permission="DISCOUNT_MANAGE">
              <PromotionsPage />
            </RequireSession>
          }
        />
        <Route
          path="inventory"
          element={
            <RequireSession permission="INVENTORY_VIEW">
              <InventoryPage />
            </RequireSession>
          }
        />
        <Route
          path="inventory/counts"
          element={
            <RequireSession anyPermission={['INVENTORY_VIEW', 'STOCK_COUNT']}>
              <StockCountsPage />
            </RequireSession>
          }
        />
        <Route
          path="inventory/inspections"
          element={
            <RequireSession permission="INVENTORY_ADJUST">
              <InspectionsPage />
            </RequireSession>
          }
        />
        <Route
          path="transfers"
          element={
            <RequireSession permission="TRANSFER_VIEW">
              <TransfersPage />
            </RequireSession>
          }
        />
        <Route
          path="transfers/:id"
          element={
            <RequireSession permission="TRANSFER_VIEW">
              <TransferDetailPage />
            </RequireSession>
          }
        />
        <Route
          path="suppliers"
          element={
            <RequireSession permission="SUPPLIER_VIEW">
              <SuppliersPage />
            </RequireSession>
          }
        />
        <Route
          path="suppliers/search"
          element={
            <RequireSession permission="SUPPLIER_VIEW">
              <SupplierSearchPage />
            </RequireSession>
          }
        />
        <Route
          path="suppliers/payables"
          element={
            <RequireSession permission="SUPPLIER_PAYMENT_RECORD">
              <PayablesPage />
            </RequireSession>
          }
        />
        <Route
          path="suppliers/:id"
          element={
            <RequireSession permission="SUPPLIER_VIEW">
              <SupplierDetailPage />
            </RequireSession>
          }
        />
        <Route
          path="purchase-orders"
          element={
            <RequireSession anyPermission={['SUPPLIER_VIEW', 'PO_RECEIVE']}>
              <PurchaseOrdersPage />
            </RequireSession>
          }
        />
        <Route
          path="purchase-orders/new"
          element={
            <RequireSession permission="PO_CREATE">
              <PurchaseOrderEditorPage />
            </RequireSession>
          }
        />
        <Route
          path="purchase-orders/quick"
          element={
            <RequireSession allPermissions={['PO_CREATE', 'PO_APPROVE', 'PO_RECEIVE']}>
              <QuickPurchasePage />
            </RequireSession>
          }
        />
        <Route
          path="purchase-orders/:id"
          element={
            <RequireSession
              anyPermission={['SUPPLIER_VIEW', 'PO_CREATE', 'PO_APPROVE', 'PO_RECEIVE']}
            >
              <PurchaseOrderDetailPage />
            </RequireSession>
          }
        />
        <Route
          path="purchase-orders/:id/edit"
          element={
            <RequireSession permission="PO_CREATE">
              <PurchaseOrderEditorPage />
            </RequireSession>
          }
        />
        <Route
          path="purchase-orders/:id/receive"
          element={
            <RequireSession permission="PO_RECEIVE">
              <PurchaseOrderReceivePage />
            </RequireSession>
          }
        />
        <Route
          path="procurement/restock-suggestions"
          element={
            <RequireSession permission="PO_CREATE">
              <RestockSuggestionsPage />
            </RequireSession>
          }
        />
        <Route
          path="locations"
          element={
            <RequireSession>
              <LocationsPage />
            </RequireSession>
          }
        />
        <Route
          path="users"
          element={
            <RequireSession permission="USER_VIEW">
              <UsersPage />
            </RequireSession>
          }
        />
        <Route
          path="users/:id"
          element={
            <RequireSession permission="USER_VIEW">
              <UserDetailPage />
            </RequireSession>
          }
        />
        <Route
          path="permission-templates"
          element={
            <RequireSession permission="TEMPLATE_MANAGE">
              <PermissionTemplatesPage />
            </RequireSession>
          }
        />
        <Route
          path="audit"
          element={
            <RequireSession permission="AUDIT_VIEW">
              <AuditPage />
            </RequireSession>
          }
        />
        <Route
          path="settings"
          element={
            <RequireSession permission="SETTINGS_VIEW">
              <SettingsPage />
            </RequireSession>
          }
        />
        <Route
          path="settings/integrations"
          element={
            <RequireSession permission="SETTINGS_MANAGE">
              <IntegrationClientsPage />
            </RequireSession>
          }
        />
        <Route
          path="orders"
          element={
            <RequireSession permission="ORDER_VIEW">
              <OrdersPage />
            </RequireSession>
          }
        />
        <Route
          path="orders/manual"
          element={
            <RequireSession permission="ORDER_CREATE_MANUAL">
              <ManualOrderPage />
            </RequireSession>
          }
        />
        <Route
          path="orders/availability"
          element={
            <RequireSession permission="ORDER_VIEW">
              <WarehouseAvailabilityPage />
            </RequireSession>
          }
        />
        <Route
          path="orders/:id"
          element={
            <RequireSession permission="ORDER_VIEW">
              <OrderDetailPage />
            </RequireSession>
          }
        />
        <Route
          path="shipping"
          element={
            <RequireSession permission="SHIPMENT_VIEW">
              <ShippingPage />
            </RequireSession>
          }
        />
        <Route
          path="payments"
          element={
            <RequireSession
              anyPermission={[
                'PAYMENT_VIEW',
                'PAYMENT_VERIFY',
                'REFUND_REQUEST',
                'REFUND_APPROVE',
                'REFUND_PAY',
                'COD_SETTLEMENT_MANAGE',
              ]}
            >
              <PaymentsPage />
            </RequireSession>
          }
        />
        <Route
          path="demo/console"
          element={
            <RequireSession permission="SETTINGS_MANAGE">
              <DemoConsolePage />
            </RequireSession>
          }
        />
        <Route
          path="change-password"
          element={
            <RequireSession>
              <ChangePasswordPage />
            </RequireSession>
          }
        />
        <Route
          path="approval-pin"
          element={
            <RequireSession>
              <ApprovalPinPage />
            </RequireSession>
          }
        />
        {import.meta.env.DEV ? (
          <Route path="dev/receipt-preview" element={<DevReceiptPreviewPage />} />
        ) : null}
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  )
}
