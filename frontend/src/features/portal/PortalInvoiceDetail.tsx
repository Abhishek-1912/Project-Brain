import { Link, useParams } from 'react-router-dom'
import { InlineAlert } from '../../components/InlineAlert'
import { LoadingState } from '../../components/LoadingState'
import { InvoicePaper } from '../billing/InvoicePaper'
import { PrintButton } from '../commercial/CommercialPrint'
import { formatMoney } from '../commercial/moneyFormat'
import { formatDate } from '../crm/crmFormat'
import { PayButton } from './PayButton'
import { usePortalInvoice } from './usePortalBilling'

/** One invoice in the portal, laid out for printing, with Pay while money is still due. */
export function PortalInvoiceDetailPage() {
  const { clientId = '', invoiceId = '' } = useParams()
  const invoice = usePortalInvoice(clientId, invoiceId)
  if (invoice.isPending) return <LoadingState label="Loading invoice" />
  if (!invoice.data) return <InlineAlert title="This invoice didn’t load" description="You may not have access to it any more." />
  const i = invoice.data
  return (
    <article className="max-w-3xl">
      <Link to={`/portal/clients/${clientId}/invoices`} className="no-print text-sm">Back to invoices</Link>
      <div className="mt-2"><PrintButton /></div>
      <InvoicePaper invoice={i} formatMoney={formatMoney} formatDate={formatDate} />
      {(i.status === 'SENT' || i.status === 'PARTLY_PAID') && <PayButton clientId={clientId} invoiceId={i.id} />}
      {i.payments.length > 0 && (
        <section className="mt-4 text-sm">
          <h2 className="font-semibold">Payments received</h2>
          <ul>
            {i.payments.map((p, n) => <li key={n}>{formatMoney(p.amount, i.currency)} on {formatDate(p.receivedOn)}</li>)}
          </ul>
        </section>
      )}
    </article>
  )
}
