import { Link } from 'react-router-dom'
import { formatMoney, STATUS_LABELS } from '../commercial/moneyFormat'
import { useInvoices } from './useBilling'

/** On a client's page: that client's invoices, linking to each. */
export function ClientInvoices({ orgId, clientId }: { orgId: string; clientId: string }) {
  const invoices = useInvoices(orgId, { clientId })
  if (!invoices.data || invoices.data.length === 0) return null
  return (
    <section aria-label="Invoices" className="mt-6">
      <h3 className="mb-2 font-semibold text-text-primary">Invoices</h3>
      <ul className="divide-y divide-border border-y border-border text-sm">
        {invoices.data.map((i) => (
          <li key={i.id} className="flex justify-between py-2">
            <Link to={`/orgs/${orgId}/billing/invoices/${i.id}`}>{i.number ?? 'Draft'}</Link>
            <span className="text-text-meta">{formatMoney(i.total, i.currency)}, {STATUS_LABELS[i.status]}</span>
          </li>
        ))}
      </ul>
    </section>
  )
}
