import { PageHeader } from '../components/ui'
import { SupplierSearchPanel } from '../components/SupplierSearchPanel'

/**
 * "Who supplies this?" product-to-supplier comparison and price trend screen.
 */
export default function SupplierSearchPage() {
  return (
    <div className="space-y-6">
      <PageHeader
        breadcrumbs={[{ label: 'Suppliers', to: '/suppliers' }, { label: 'Who supplies this?' }]}
        title="Who supplies this?"
        description="Search by product code, name, variant SKU, or scan a barcode to compare suppliers, purchase prices, and trends."
      />
      <SupplierSearchPanel />
    </div>
  )
}
