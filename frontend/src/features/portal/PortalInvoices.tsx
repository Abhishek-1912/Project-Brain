import { Link, useParams } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { formatMoney, STATUS_LABELS } from '../commercial/moneyFormat'
import { formatDate } from '../crm/crmFormat'
import { usePortalInvoices } from './usePortalBilling'

/** Invoices in the portal: for one project, or across all the client's projects. */
export function PortalInvoiceList({ clientId, projectId }: { clientId: string; projectId?: string }) {
  const invoices = usePortalInvoices(clientId, projectId)
  if (invoices.isPending) return <LoadingState label="Loading invoices" />
  if (!invoices.data || invoices.data.length === 0) {
    return projectId ? null : <p className="mt-4 text-text-meta">No invoices yet.</p>
  }
  return (
    <section aria-label="Invoices" className="mt-8">
      <h2 className="text-lg font-semibold text-text-primary">Invoices</h2>
      <ul className="mt-2 divide-y divide-border border-y border-border">
        {invoices.data.map((i) => (
          <li key={i.id} className="flex flex-wrap items-center justify-between gap-2 py-2">
            <span>
              <Link to={`/portal/clients/${clientId}/invoices/${i.id}`} className="font-medium">{i.number}</Link>
              <span className="ml-2 rounded bg-surface px-1.5 text-xs">{STATUS_LABELS[i.status]}</span>
              {i.overdue && <span className="ml-2 rounded bg-warning-tint px-1.5 text-xs">Overdue</span>}
            </span>
            <span className="text-text-meta">
              {i.status === 'CANCELLED'
                ? 'Cancelled'
                : `${formatMoney(i.amountDue, i.currency)} due${i.dueDate ? ` by ${formatDate(i.dueDate)}` : ''}`}
            </span>
          </li>
        ))}
      </ul>
    </section>
  )
}

export function PortalInvoicesPage() {
  const { clientId = '' } = useParams()
  return (
    <section className="text-sm">
      <Link to={`/portal/clients/${clientId}`}>Back to projects</Link>
      <h1 className="mt-3 text-2xl font-semibold text-text-primary">Invoices</h1>
      <PortalInvoiceList clientId={clientId} />
    </section>
  )
}
