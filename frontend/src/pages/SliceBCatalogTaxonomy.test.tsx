import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import AppShell from '../components/AppShell'
import { ToastProvider } from '../components/ui'
import type { BrandSummary, CategorySummary, CurrentUser } from '../api/models'
import { SessionProvider } from '../session/SessionProvider'
import CategoriesPage from './CategoriesPage'
import BrandsPage from './BrandsPage'
import ProductsPage from './ProductsPage'

function makeUser(codes: string[]): CurrentUser {
  return {
    id: 'u-test',
    username: 'staff.cat',
    fullName: 'Catalog User',
    email: null,
    accountType: 'STAFF',
    mustChangePassword: false,
    isDemo: false,
    employeeCode: null,
    maxDiscountPercent: '0.00',
    locations: [{ id: 'loc-1' }],
    permissions: codes.map((code) => ({
      code,
      module: 'CATALOG',
      description: code,
      scope: 'ALL',
      locationIds: [],
    })),
  }
}

function renderApp(ui: React.ReactNode, initialPath = '/') {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0, staleTime: 0 } },
  })
  return render(
    <QueryClientProvider client={client}>
      <ToastProvider>
        <SessionProvider>
          <MemoryRouter initialEntries={[initialPath]}>{ui}</MemoryRouter>
        </SessionProvider>
      </ToastProvider>
    </QueryClientProvider>,
  )
}

function stubFetch(handler: (url: string, init?: RequestInit) => { status?: number; body: unknown }) {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input)
    const res = handler(url, init)
    const status = res.status ?? 200
    return {
      ok: status >= 200 && status < 300,
      status,
      statusText: status >= 200 && status < 300 ? 'OK' : 'Error',
      headers: new Headers(),
      url,
      text: async () => JSON.stringify(res.body),
      json: async () => res.body,
    } as unknown as Response
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

describe('Phase 7B Slice B: Brands, Categories & inline product taxonomy creation', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
  })

  it('shows Catalog > Categories and Brands sidebar links only when PRODUCT_VIEW is held', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/me')) return { body: makeUser(['LOCATION_VIEW']) }
      if (url.includes('/auth/status')) return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      return { body: {} }
    })
    const hiddenRender = renderApp(
      <Routes>
        <Route element={<AppShell />}>
          <Route index element={<p>Home</p>} />
        </Route>
      </Routes>,
    )
    await screen.findByText('Catalog User')
    expect(screen.queryByRole('link', { name: 'Categories' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Brands' })).not.toBeInTheDocument()
    hiddenRender.unmount()

    stubFetch((url) => {
      if (url.includes('/auth/me')) return { body: makeUser(['PRODUCT_VIEW']) }
      if (url.includes('/auth/status')) return { body: { setupRequired: false, demoMode: false, businessName: 'Merqo' } }
      return { body: {} }
    })
    renderApp(
      <Routes>
        <Route element={<AppShell />}>
          <Route index element={<p>Home</p>} />
        </Route>
      </Routes>,
    )
    expect(await screen.findByRole('link', { name: 'Categories' })).toHaveAttribute(
      'href',
      '/catalog/categories',
    )
    expect(screen.getByRole('link', { name: 'Brands' })).toHaveAttribute('href', '/catalog/brands')
  })

  it('renders Categories tree (depth 2), product counts, create, rename/move, and CATEGORY_IN_USE error on deactivate', async () => {
    let categories: CategorySummary[] = [
      { id: 'cat-root', name: 'Apparel', parentId: null, isActive: true, productCount: 2 },
      { id: 'cat-child', name: 'Shirts', parentId: 'cat-root', isActive: true, productCount: 1 },
    ]
    const calls: Array<{ url: string; method: string; body?: unknown }> = []

    stubFetch((url, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.includes('/auth/me')) return { body: makeUser(['PRODUCT_VIEW', 'PRODUCT_CREATE']) }
      if (url.includes('/catalog/categories/cat-child/deactivate') && method === 'POST') {
        calls.push({ url, method })
        return {
          status: 409,
          body: {
            type: 'about:blank',
            title: 'Conflict',
            status: 409,
            detail: 'The category still has 1 active product(s). Deactivate them first.',
            errorCode: 'CATEGORY_IN_USE',
            correlationId: 'corr-cat',
          },
        }
      }
      if (url.includes('/catalog/categories/cat-child') && method === 'PUT') {
        const body = JSON.parse(String(init?.body))
        calls.push({ url, method, body })
        const updated: CategorySummary = {
          ...categories[1],
          name: body.name,
          parentId: body.clearParent ? null : body.parentId,
        }
        categories = categories.map((c) => (c.id === 'cat-child' ? updated : c))
        return { body: updated }
      }
      if (url.includes('/catalog/categories') && method === 'POST') {
        const body = JSON.parse(String(init?.body))
        calls.push({ url, method, body })
        const created: CategorySummary = {
          id: 'cat-new',
          name: body.name,
          parentId: body.parentId ?? null,
          isActive: true,
          productCount: 0,
        }
        categories = [...categories, created]
        return { status: 201, body: created }
      }
      if (url.includes('/catalog/categories')) return { body: categories }
      return { body: [] }
    })

    renderApp(<CategoriesPage />)

    // Shows tree & product counts
    expect(await screen.findByText('Apparel')).toBeInTheDocument()
    expect(screen.getByText('Shirts')).toBeInTheDocument()
    expect(screen.getByText('2 products')).toBeInTheDocument()
    expect(screen.getByText('1 product')).toBeInTheDocument()

    // Parent picker only lists top-level categories (depth 2 rule)
    const createParent = screen.getByLabelText('Parent category')
    expect(within(createParent).getByRole('option', { name: 'Apparel' })).toBeInTheDocument()
    expect(within(createParent).queryByRole('option', { name: 'Shirts' })).not.toBeInTheDocument()

    // Create sub-category under Apparel
    await userEvent.type(screen.getByLabelText('New category name'), 'Jackets')
    await userEvent.selectOptions(createParent, 'cat-root')
    await userEvent.click(screen.getByRole('button', { name: 'Add category' }))
    expect(await screen.findByText('Jackets')).toBeInTheDocument()

    // Rename & promote Shirts to top level (clearParent: true)
    const shirtsRow = screen.getByText('Shirts').closest('div')!.parentElement!
    await userEvent.click(within(shirtsRow).getByRole('button', { name: 'Rename / Move' }))
    const dialog = await screen.findByRole('dialog')
    const nameInput = within(dialog).getByLabelText('Category name')
    await userEvent.clear(nameInput)
    await userEvent.type(nameInput, 'Dress Shirts')
    await userEvent.selectOptions(within(dialog).getByLabelText('Move under parent'), '')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save changes' }))

    await waitFor(() =>
      expect(
        calls.some(
          (c) =>
            c.url.includes('/catalog/categories/cat-child') &&
            c.method === 'PUT' &&
            (c.body as { clearParent?: boolean; name: string }).clearParent === true &&
            (c.body as { name: string }).name === 'Dress Shirts',
        ),
      ).toBe(true),
    )

    // Deactivate blocked while active products exist -> CATEGORY_IN_USE message shown clearly
    const labelEl = await screen.findByText('Dress Shirts', { selector: 'span' })
    const updatedRow = labelEl.closest('div')!.parentElement!
    await userEvent.click(within(updatedRow).getByRole('button', { name: 'Deactivate' }))
    expect(
      await screen.findByText(/The category still has 1 active product\(s\)\. Deactivate them first\./i),
    ).toBeInTheDocument()
  })

  it('hides edit controls on Categories, Brands, and inline product creation for PRODUCT_VIEW-only user', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/me')) return { body: makeUser(['PRODUCT_VIEW']) }
      if (url.includes('/catalog/categories')) {
        return { body: [{ id: 'cat-1', name: 'Apparel', parentId: null, isActive: true, productCount: 1 }] }
      }
      if (url.includes('/catalog/brands')) {
        return { body: [{ id: 'br-1', name: 'Merqo Classic', isActive: true, productCount: 1 }] }
      }
      return { body: [] }
    })

    const catView = renderApp(<CategoriesPage />)
    expect(await screen.findByText('Apparel')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add category' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Rename / Move' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Deactivate' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument()
    catView.unmount()

    renderApp(<BrandsPage />)
    expect(await screen.findByText('Merqo Classic')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add brand' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Rename' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Deactivate' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument()
  })

  it('supports Brands create, rename, and inline + New category / + New brand creation inside ProductFormModal', async () => {
    let brands: BrandSummary[] = [{ id: 'br-1', name: 'Legacy Brand', isActive: true, productCount: 0 }]
    let categories: CategorySummary[] = [
      { id: 'cat-1', name: 'Footwear', parentId: null, isActive: true, productCount: 0 },
    ]
    const createdProducts: Array<Record<string, unknown>> = []

    stubFetch((url, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.includes('/auth/me')) return { body: makeUser(['PRODUCT_VIEW', 'PRODUCT_CREATE']) }
      if (url.includes('/catalog/brands/br-1') && method === 'PUT') {
        const body = JSON.parse(String(init?.body))
        brands = [{ ...brands[0], name: body.name }]
        return { body: brands[0] }
      }
      if (url.includes('/catalog/brands') && method === 'POST') {
        const body = JSON.parse(String(init?.body))
        const created: BrandSummary = { id: 'br-inline', name: body.name, isActive: true, productCount: 0 }
        brands = [...brands, created]
        return { status: 201, body: created }
      }
      if (url.includes('/catalog/brands')) return { body: brands }
      if (url.includes('/catalog/categories') && method === 'POST') {
        const body = JSON.parse(String(init?.body))
        const created: CategorySummary = {
          id: 'cat-inline',
          name: body.name,
          parentId: null,
          isActive: true,
          productCount: 0,
        }
        categories = [...categories, created]
        return { status: 201, body: created }
      }
      if (url.includes('/catalog/categories')) return { body: categories }
      if (url.includes('/catalog/products') && method === 'POST') {
        const payload = JSON.parse(String(init?.body))
        createdProducts.push(payload)
        return { status: 201, body: { id: 'prod-new', ...payload, variants: [] } }
      }
      if (url.includes('/catalog/products')) {
        return { body: { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 } }
      }
      return { body: [] }
    })

    const brandRender = renderApp(<BrandsPage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Rename' }))
    const renameInput = screen.getByLabelText('Rename Legacy Brand')
    await userEvent.clear(renameInput)
    await userEvent.type(renameInput, 'Updated Brand')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    expect(await screen.findByText('Updated Brand')).toBeInTheDocument()
    brandRender.unmount()

    // Inline + New category and + New brand in ProductFormModal auto-select created items without leaving modal
    renderApp(<ProductsPage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Add product' }))
    const dialog = await screen.findByRole('dialog')

    await userEvent.type(within(dialog).getByLabelText(/Product code/i), 'PRD-900')
    await userEvent.type(within(dialog).getByLabelText(/^Name/i), 'Linen Shirt')

    // Inline + New category
    await userEvent.selectOptions(within(dialog).getByLabelText('Product category'), '__NEW__')
    await userEvent.type(within(dialog).getByLabelText('Inline new category name'), 'Linen Wear')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add category' }))
    await waitFor(() =>
      expect(within(dialog).getByLabelText('Product category')).toHaveValue('cat-inline'),
    )

    // Inline + New brand
    await userEvent.selectOptions(within(dialog).getByLabelText('Product brand'), '__NEW__')
    await userEvent.type(within(dialog).getByLabelText('Inline new brand name'), 'Merqo Linen')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Add brand' }))
    await waitFor(() =>
      expect(within(dialog).getByLabelText('Product brand')).toHaveValue('br-inline'),
    )

    // Product form retained typed code & name and submits newly created categoryId + brandId
    expect(within(dialog).getByLabelText(/Product code/i)).toHaveValue('PRD-900')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create product' }))
    await waitFor(() => expect(createdProducts).toHaveLength(1))
    expect(createdProducts[0]).toMatchObject({
      productCode: 'PRD-900',
      name: 'Linen Shirt',
      categoryId: 'cat-inline',
      brandId: 'br-inline',
    })
  })

  it('supports searching, active filtering, confirm delete, and 409 Deactivate instead flow on Categories & Brands', async () => {
    const categories = [
      { id: 'cat-root', name: 'Apparel', parentId: null, isActive: true, productCount: 2 },
      { id: 'cat-child', name: 'Sneakers', parentId: 'cat-root', isActive: true, productCount: 0 },
      { id: 'cat-unused', name: 'Draft Category', parentId: null, isActive: true, productCount: 0 },
      { id: 'cat-old', name: 'Archived Cat', parentId: null, isActive: false, productCount: 0 },
    ]
    const brands = [
      { id: 'br-unused', name: 'Unused Brand', isActive: true, productCount: 0 },
      { id: 'br-used', name: 'Legacy Brand', isActive: true, productCount: 0 },
    ]
    let currentCats = [...categories]
    let currentBrands = [...brands]

    const calls: Array<{ url: string; method: string }> = []
    stubFetch((url, init) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      calls.push({ url, method })
      if (url.includes('/auth/me')) return { body: makeUser(['PRODUCT_VIEW', 'PRODUCT_EDIT']) }
      if (url.includes('/catalog/categories/cat-unused') && method === 'DELETE') {
        currentCats = currentCats.filter((c) => c.id !== 'cat-unused')
        return { status: 204, body: null }
      }
      if (url.includes('/catalog/categories/cat-root') && method === 'DELETE') {
        return {
          status: 409,
          body: {
            errorCode: 'CATEGORY_IN_USE',
            detail: 'This category still has products or sub-categories. Deactivate it instead.',
          },
        }
      }
      if (url.includes('/catalog/categories/cat-root/deactivate') && method === 'POST') {
        currentCats = currentCats.map((c) => (c.id === 'cat-root' ? { ...c, isActive: false } : c))
        return { body: currentCats.find((c) => c.id === 'cat-root') }
      }
      if (url.includes('/catalog/categories')) {
        const u = new URL(url, 'http://localhost')
        const q = (u.searchParams.get('q') ?? '').trim().toLowerCase()
        const activeParam = u.searchParams.get('active')
        const activeFilter = activeParam === null ? null : activeParam === 'true'
        let filtered = currentCats.filter((c) => activeFilter === null || c.isActive === activeFilter)
        if (q) {
          const matchedIds = new Set(
            filtered.filter((c) => c.name.toLowerCase().includes(q)).map((c) => c.id),
          )
          for (const c of filtered) {
            if (matchedIds.has(c.id) && c.parentId) matchedIds.add(c.parentId)
          }
          filtered = filtered.filter((c) => matchedIds.has(c.id))
        }
        return {
          body: { items: filtered, page: 0, size: 50, totalItems: filtered.length, totalPages: 1, hasNext: false },
        }
      }
      if (url.includes('/catalog/brands/br-unused') && method === 'DELETE') {
        currentBrands = currentBrands.filter((b) => b.id !== 'br-unused')
        return { status: 204, body: null }
      }
      if (url.includes('/catalog/brands/br-used') && method === 'DELETE') {
        return {
          status: 409,
          body: {
            errorCode: 'BRAND_IN_USE',
            detail: 'This brand still has inactive products. Deactivate it instead.',
          },
        }
      }
      if (url.includes('/catalog/brands/br-used/deactivate') && method === 'POST') {
        currentBrands = currentBrands.map((b) => (b.id === 'br-used' ? { ...b, isActive: false } : b))
        return { body: currentBrands.find((b) => b.id === 'br-used') }
      }
      if (url.includes('/catalog/brands')) {
        const u = new URL(url, 'http://localhost')
        const q = (u.searchParams.get('q') ?? '').trim().toLowerCase()
        const activeParam = u.searchParams.get('active')
        const activeFilter = activeParam === null ? null : activeParam === 'true'
        const filtered = currentBrands.filter(
          (b) => (activeFilter === null || b.isActive === activeFilter) && (!q || b.name.toLowerCase().includes(q)),
        )
        return {
          body: { items: filtered, page: 0, size: 50, totalItems: filtered.length, totalPages: 1, hasNext: false },
        }
      }
      return { body: [] }
    })

    // Categories: search matching child keeps parent, delete unused with confirmation
    const catView = renderApp(<CategoriesPage />)
    expect(await screen.findByText('Draft Category', { selector: 'span' })).toBeInTheDocument()

    await userEvent.type(screen.getByLabelText('Search categories'), 'Sneakers')
    await waitFor(() =>
      expect(screen.queryByText('Draft Category', { selector: 'span' })).not.toBeInTheDocument(),
    )
    expect(screen.getByText('Apparel', { selector: 'span' })).toBeInTheDocument()
    expect(screen.getByText('Sneakers', { selector: 'span' })).toBeInTheDocument()

    await userEvent.clear(screen.getByLabelText('Search categories'))
    expect(await screen.findByText('Draft Category', { selector: 'span' })).toBeInTheDocument()

    await userEvent.selectOptions(screen.getByLabelText('Status filter'), 'false')
    expect(await screen.findByText('Archived Cat', { selector: 'span' })).toBeInTheDocument()
    expect(screen.queryByText('Draft Category', { selector: 'span' })).not.toBeInTheDocument()

    await userEvent.selectOptions(screen.getByLabelText('Status filter'), 'all')
    expect(await screen.findByText('Draft Category', { selector: 'span' })).toBeInTheDocument()

    const draftRow = screen.getByText('Draft Category', { selector: 'span' }).closest('div')!.parentElement!
    await userEvent.click(within(draftRow).getByRole('button', { name: 'Delete' }))
    const catDialog = await screen.findByRole('dialog')
    await userEvent.click(within(catDialog).getByRole('button', { name: 'Delete category' }))
    await waitFor(() =>
      expect(screen.queryByText('Draft Category', { selector: 'span' })).not.toBeInTheDocument(),
    )
    catView.unmount()

    // Brands: delete unused + blocked delete shows server message and "Deactivate instead"
    renderApp(<BrandsPage />)
    expect(await screen.findByText('Unused Brand')).toBeInTheDocument()

    const unusedBrandRow = screen.getByText('Unused Brand').closest('li')!
    await userEvent.click(within(unusedBrandRow).getByRole('button', { name: 'Delete' }))
    const deleteDialog = await screen.findByRole('dialog')
    await userEvent.click(within(deleteDialog).getByRole('button', { name: 'Delete brand' }))
    await waitFor(() => expect(screen.queryByText('Unused Brand')).not.toBeInTheDocument())

    const usedBrandRow = screen.getByText('Legacy Brand').closest('li')!
    await userEvent.click(within(usedBrandRow).getByRole('button', { name: 'Delete' }))
    const blockedDialog = await screen.findByRole('dialog')
    await userEvent.click(within(blockedDialog).getByRole('button', { name: 'Delete brand' }))
    expect(
      await within(blockedDialog).findByText(/This brand still has inactive products\. Deactivate it instead\./i),
    ).toBeInTheDocument()
    await userEvent.click(within(blockedDialog).getByRole('button', { name: 'Deactivate instead' }))
    await waitFor(() =>
      expect(
        calls.some((c) => c.url.includes('/catalog/brands/br-used/deactivate') && c.method === 'POST'),
      ).toBe(true),
    )
  })

  it('filters category and brand choices inside ProductFormModal while keeping inline + New creation working', async () => {
    stubFetch((url) => {
      if (url.includes('/auth/me')) return { body: makeUser(['PRODUCT_VIEW', 'PRODUCT_CREATE']) }
      if (url.includes('/catalog/categories')) {
        return {
          body: [
            { id: 'cat-1', name: 'Footwear', parentId: null, isActive: true, productCount: 0 },
            { id: 'cat-2', name: 'Running Shoes', parentId: 'cat-1', isActive: true, productCount: 0 },
            { id: 'cat-3', name: 'Electronics', parentId: null, isActive: true, productCount: 0 },
          ],
        }
      }
      if (url.includes('/catalog/brands')) {
        return {
          body: [
            { id: 'br-1', name: 'Apex Sport', isActive: true, productCount: 0 },
            { id: 'br-2', name: 'DeskCo', isActive: true, productCount: 0 },
          ],
        }
      }
      if (url.includes('/catalog/products')) {
        return { body: { items: [], page: 0, size: 25, totalItems: 0, totalPages: 0, hasNext: false } }
      }
      return { body: [] }
    })

    renderApp(<ProductsPage />)
    await userEvent.click(await screen.findByRole('button', { name: 'Add product' }))
    const dialog = await screen.findByRole('dialog')

    await userEvent.type(within(dialog).getByLabelText('Search category options'), 'Running')
    const catSelect = within(dialog).getByLabelText('Product category')
    expect(within(catSelect).getByRole('option', { name: /Running Shoes/i })).toBeInTheDocument()
    expect(within(catSelect).getByRole('option', { name: 'Footwear' })).toBeInTheDocument()
    expect(within(catSelect).queryByRole('option', { name: 'Electronics' })).not.toBeInTheDocument()
    expect(within(catSelect).getByRole('option', { name: '+ New category...' })).toBeInTheDocument()

    await userEvent.type(within(dialog).getByLabelText('Search brand options'), 'Apex')
    const brandSelect = within(dialog).getByLabelText('Product brand')
    expect(within(brandSelect).getByRole('option', { name: 'Apex Sport' })).toBeInTheDocument()
    expect(within(brandSelect).queryByRole('option', { name: 'DeskCo' })).not.toBeInTheDocument()
    expect(within(brandSelect).getByRole('option', { name: '+ New brand...' })).toBeInTheDocument()
  })
})
