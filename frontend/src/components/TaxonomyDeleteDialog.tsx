import { useMutation } from '@tanstack/react-query'
import { ApiError } from '../api/types'
import { readErrorDetails } from '../lib/format'
import { Button } from './ui/Button'
import { Modal } from './ui/Modal'

export interface TaxonomyDeleteTarget {
  id: string
  name: string
  isActive: boolean
}

export interface TaxonomyDeleteDialogProps {
  entityLabel: 'category' | 'brand'
  target: TaxonomyDeleteTarget | null
  onClose: () => void
  onDelete: (id: string) => Promise<void>
  onDeactivate: (id: string) => Promise<unknown>
  onDeleted?: (target: TaxonomyDeleteTarget) => void
  onDeactivated?: (target: TaxonomyDeleteTarget) => void
}

/**
 * Confirmation modal for deleting an unreferenced category or brand.
 * When deletion returns 409 conflict (still referenced), renders the server
 * reason alongside a "Deactivate instead" action when the record is active.
 */
export function TaxonomyDeleteDialog({
  entityLabel,
  target,
  onClose,
  onDelete,
  onDeactivate,
  onDeleted,
  onDeactivated,
}: TaxonomyDeleteDialogProps) {
  const deleteMutation = useMutation({
    mutationFn: (id: string) => onDelete(id),
    onSuccess: () => {
      if (target) onDeleted?.(target)
      onClose()
    },
  })

  const deactivateMutation = useMutation({
    mutationFn: (id: string) => onDeactivate(id),
    onSuccess: () => {
      if (target) onDeactivated?.(target)
      onClose()
    },
  })

  const activeError = deactivateMutation.error ?? deleteMutation.error
  const isBlockedConflict =
    deleteMutation.error instanceof ApiError &&
    (deleteMutation.error.status === 409 ||
      deleteMutation.error.errorCode === 'CATEGORY_IN_USE' ||
      deleteMutation.error.errorCode === 'BRAND_IN_USE')
  const errorDetails = activeError ? readErrorDetails(activeError) : null
  const isBusy = deleteMutation.isPending || deactivateMutation.isPending

  const handleClose = () => {
    if (isBusy) return
    deleteMutation.reset()
    deactivateMutation.reset()
    onClose()
  }

  return (
    <Modal
      open={Boolean(target)}
      onClose={handleClose}
      title={`Delete ${entityLabel}`}
      description={
        target
          ? `Permanently delete "${target.name}"? This cannot be undone.`
          : undefined
      }
      size="sm"
      footer={
        target ? (
          <>
            <Button variant="outline" onClick={handleClose} disabled={isBusy}>
              Cancel
            </Button>
            {isBlockedConflict && target.isActive ? (
              <Button
                variant="secondary"
                isLoading={deactivateMutation.isPending}
                loadingText="Deactivating..."
                onClick={() => deactivateMutation.mutate(target.id)}
              >
                Deactivate instead
              </Button>
            ) : (
              <Button
                variant="danger"
                isLoading={deleteMutation.isPending}
                loadingText="Deleting..."
                onClick={() => deleteMutation.mutate(target.id)}
              >
                {`Delete ${entityLabel}`}
              </Button>
            )}
          </>
        ) : null
      }
    >
      {errorDetails ? (
        <div
          role="alert"
          className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-800"
        >
          {errorDetails.message}
        </div>
      ) : (
        <p className="text-sm text-slate-600">
          {`Only unreferenced ${entityLabel === 'category' ? 'categories without products or sub-categories' : 'brands without products'} can be deleted.`}
        </p>
      )}
    </Modal>
  )
}
