import { useMemo } from 'react'
import { useQuery } from '@tanstack/react-query'
import { fetchSupplierOrderableVariants } from '../api/procurement'

export function useSuppliedVariantIds(supplierId: string): {
  suppliedIds: Set<string>
  hasSupplierHistoryData: boolean
} {
  const query = useQuery({
    queryKey: ['procurement', 'orderable-variants', supplierId, ''],
    queryFn: () => fetchSupplierOrderableVariants(supplierId, { includeAll: false, size: 200 }),
    enabled: Boolean(supplierId),
  })
  const hasSupplierHistoryData = Array.isArray(query.data?.items)
  const suppliedIds = useMemo(() => {
    const ids = new Set<string>()
    if (Array.isArray(query.data?.items)) {
      for (const item of query.data.items) {
        ids.add(item.id)
      }
    }
    return ids
  }, [query.data])
  return { suppliedIds, hasSupplierHistoryData }
}
