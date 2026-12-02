import { useParams } from 'react-router-dom'
import { LoadingState } from '../../components/LoadingState'
import { PrintButton } from '../commercial/CommercialPrint'
import { formatMoney } from '../commercial/moneyFormat'
import { formatDate } from '../crm/crmFormat'
import { useCurrentOrg } from '../organizations/useOrganizations'
import { useInvoice } from './useBilling'
import { InvoicePaper } from './InvoicePaper'

export function InvoicePrint() {
  const { org } = useCurrentOrg()
  const { id = '' } = useParams()
  const invoice = useInvoice(org.id, id)
  if (!invoice.data) return <LoadingState label="Loading invoice" />
  return (
    <article className="max-w-3xl">
      <PrintButton />
      <InvoicePaper invoice={invoice.data} formatMoney={formatMoney} formatDate={formatDate} />
    </article>
  )
}
